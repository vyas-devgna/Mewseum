package app.mewseum

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.core.view.WindowCompat
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.viewModels
import androidx.core.content.IntentCompat
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.mewseum.core.design.MewseumTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal val android.content.Context.preferences by preferencesDataStore("preferences")
internal val setupKey = booleanPreferencesKey("setup_complete")
private val showMimiKey = booleanPreferencesKey("show_mimi")
internal val reducedMotionKey = booleanPreferencesKey("quiet_motion")
private val appearanceKey = stringPreferencesKey("appearance")
private val autoplayKey = booleanPreferencesKey("autoplay_videos")
internal val aiEnabledKey = booleanPreferencesKey("intelligence_enabled")

class MainActivity : ComponentActivity() {
    private val model by viewModels<MewseumModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) receive(intent)
        setContent {
            val appearance by model.appearance.collectAsStateWithLifecycle()
            val dark = when (appearance) {
                MuseumAppearance.Light -> false
                MuseumAppearance.Dark -> true
                MuseumAppearance.System -> isSystemInDarkTheme()
            }
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            MewseumTheme(dark) { MewseumApp(model) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }

    private fun receive(intent: Intent?) {
        if (intent?.action == "app.mewseum.ADD") model.shortcut.value = Shortcut.Add
        if (intent?.action == "app.mewseum.FAVORITES") model.shortcut.value = Shortcut.Favorites
        if (intent?.action == WIDGET_MEMORY) model.widgetMemory.value = intent.getStringExtra(MEMORY_ID)
        if (intent?.action !in setOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) return
        val type = intent?.type.orEmpty()
        if (!type.startsWith("image/") && !type.startsWith("video/")) return
        val clip = intent?.clipData
        val uris = buildList {
            if (clip != null) repeat(minOf(clip.itemCount, IMPORT_LIMIT + 1)) { i -> clip.getItemAt(i).uri?.let(::add) }
            if (intent?.action == Intent.ACTION_SEND) {
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(::add)
            } else if (intent != null) {
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(::addAll)
            }
        }.distinct()
        if (uris.isNotEmpty()) model.import(uris)
    }
}

enum class MuseumAppearance { Light, Dark, System }

enum class Shortcut { Add, Favorites }

data class WorkStatus(val label: String, val complete: Int = 0, val total: Int = 0, val importing: Boolean = false)

class MewseumModel(application: Application) : AndroidViewModel(application) {
    val store = LibraryStore.get(application)
    private val backups = Backups(store)

    init {
        // Once the owner has let the app search the gallery, keep looking for new cats in the background.
        viewModelScope.launch {
            if (application.preferences.data.first()[setupKey] == true && canScanDeviceGallery(application)) {
                CatDiscovery.start(application)
            }
        }
    }
    private val preferences = application.preferences
    val library = store.snapshots.stateIn(viewModelScope, SharingStarted.Eagerly, LibrarySnapshot())
    val setup = preferences.data.map { it[setupKey] ?: false }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val showMimi = preferences.data.map { it[showMimiKey] ?: true }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val quietMotion = preferences.data.map { it[reducedMotionKey] ?: false }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val aiEnabled = preferences.data.map { it[aiEnabledKey] ?: false }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val appearance = preferences.data.map { saved ->
        MuseumAppearance.entries.firstOrNull { it.name == saved[appearanceKey] } ?: MuseumAppearance.Light
    }.stateIn(viewModelScope, SharingStarted.Eagerly, MuseumAppearance.Light)
    val autoplay = preferences.data.map { it[autoplayKey] ?: true }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val work = MutableStateFlow<WorkStatus?>(null)
    val notice = MutableStateFlow<String?>(null)
    val issues = MutableStateFlow<List<String>>(emptyList())
    val shortcut = MutableStateFlow<Shortcut?>(null)
    val widgetMemory = MutableStateFlow<String?>(null)
    val ai = Intelligence(application)
    internal val petGroups = store.observePetGroups().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    /** Photos where a cat has been spotted, so a new profile can be started from one of them. */
    internal val petPhotoIds = store.dao.observePetSightings()
        .map { rows -> rows.mapTo(HashSet()) { it.memoryId } as Set<String> }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())
    val trash = store.dao.observeTrash().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private var active: Job? = null

    init {
        edit { ai.prepare() }
        viewModelScope.launch {
            library.map { snapshot -> snapshot.photos.filter(Memory::favorite) + snapshot.stickers }.distinctUntilChanged().collect {
                runCatching { refreshPhotoWidgets(application, it) }
            }
        }
    }

    fun completeSetup() = edit {
        preferences.edit {
            it[setupKey] = true
            if (it[aiEnabledKey] == null) it[aiEnabledKey] = true
        }
        if (preferences.data.first()[aiEnabledKey] == true) ai.enqueue()
    }

    fun showMimi(visible: Boolean) = edit { preferences.edit { it[showMimiKey] = visible } }

    fun preferStill(still: Boolean) = edit { preferences.edit { it[reducedMotionKey] = still } }

    fun setAppearance(appearance: MuseumAppearance) = edit {
        preferences.edit { it[appearanceKey] = appearance.name }
    }

    fun setAutoplay(enabled: Boolean) = edit { preferences.edit { it[autoplayKey] = enabled } }

    fun setAi(enabled: Boolean) = edit {
        preferences.edit { it[aiEnabledKey] = enabled }
        if (enabled) ai.enqueue() else ai.pause()
    }

    fun import(uris: List<Uri>, finished: () -> Unit = {}) = runWork("Adding memories", finished, importing = true) {
        report(store.import(uris) { complete, total ->
            work.value = WorkStatus("Adding memories", complete, total, importing = true)
        })
        if (aiEnabled.value) ai.enqueue()
    }

    fun importGalleryMatches(uris: List<Uri>) = runWork("Adding your cats’ photos", importing = true) {
        var added = 0
        var duplicates = 0
        val failures = mutableListOf<String>()
        for ((batchIndex, batch) in uris.chunked(IMPORT_LIMIT).withIndex()) {
            val result = store.import(batch) { complete, _ ->
                work.value = WorkStatus("Adding your cats’ photos", batchIndex * IMPORT_LIMIT + complete, uris.size, importing = true)
            }
            added += result.imported
            duplicates += result.duplicates
            failures += result.errors
        }
        report(Report(added, duplicates, failures))
        if (preferences.data.first()[aiEnabledKey] == true) ai.enqueue()
    }

    fun restore(uri: Uri) = runWork("Checking this backup") {
        report(backups.restore(uri) { complete, total ->
            work.value = WorkStatus("Checking this backup", complete, total)
        })
        if (aiEnabled.value) ai.enqueue()
    }

    fun export(uri: Uri, selection: Set<String>?) = runWork("Writing your backup") {
        backups.export(uri, selection)
        notice.value = "Backup saved."
    }

    internal fun createStudioCopy(memory: Memory, tool: StudioTool, point: PhotoPoint?, saved: (Memory) -> Unit) =
        runWork(tool.working) {
            val copy = store.createStudioCopy(memory, tool, point) { complete, total ->
                work.value = WorkStatus(tool.working, complete, total)
            }
            saved(copy)
            if (aiEnabled.value) ai.enqueue()
            notice.value = if (tool == StudioTool.Sticker) "Sticker saved. Share it from the viewer." else "Saved as a new photo"
        }

    fun cancelWork() { active?.cancel() }

    fun edit(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                notice.value = failure.message ?: "Mewseum couldn’t finish that action."
            }
        }
    }

    private fun runWork(label: String, finished: () -> Unit = {}, importing: Boolean = false, block: suspend () -> Unit) {
        if (active?.isActive == true) {
            notice.value = "Finish the current library task first."
            finished()
            return
        }
        active = viewModelScope.launch {
            work.value = WorkStatus(label, importing = importing)
            try {
                block()
            } catch (cancelled: CancellationException) {
                notice.value = "Stopped. Previously saved memories are still here."
                throw cancelled
            } catch (failure: Exception) {
                notice.value = failure.message ?: "Mewseum couldn’t finish that action."
            } finally {
                finished()
                work.value = null
            }
        }
    }

    private fun report(report: Report) {
        issues.value = report.errors
        notice.value = report.summary()
    }
}
