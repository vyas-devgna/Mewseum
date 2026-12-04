package app.mewseum

import app.mewseum.core.design.Whim
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

import app.mewseum.core.design.GroupAction
import app.mewseum.core.design.MuseumSearchField
import app.mewseum.core.design.ScreenHeading
import app.mewseum.core.design.SelectionMark
import app.mewseum.core.design.MuseumSpring
import app.mewseum.core.design.SmoothCornerShape
import androidx.compose.animation.core.animateFloatAsState
import app.mewseum.core.design.develop
import app.mewseum.core.design.pressScale
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import app.mewseum.core.design.wordmark

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.mewseum.core.design.dotGrid
import app.mewseum.core.design.pawPattern
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.draw.shadow
import app.mewseum.core.design.DotLoader
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import java.io.File
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs

internal enum class GalleryTab(val label: String, val artwork: Int? = null) {
    Home("For You"),
    Photos("Library", R.drawable.ic_gallery),
    Cats("Cats", R.drawable.ic_cat),
    Albums("Collections", R.drawable.ic_album),
    Search("Search")
}

private enum class MediaFilter(val label: String, val type: String? = null) {
    All("All"), Favorites("Favorites"), Images("Photos", "image"), Videos("Videos", "video")
}

private enum class TimelineScale(val label: String, val columns: Int, private val dateLength: Int) {
    Days("Days", 3, 10), Months("Months", 4, 7), Years("Years", 7, 4);

    fun bucket(photo: Memory): String = (photo.capturedAt ?: photo.importedAt).take(dateLength)

    fun label(key: String): String = runCatching {
        when (this) {
            Days -> java.time.LocalDate.parse(key).format(java.time.format.DateTimeFormatter.ofLocalizedDate(
                java.time.format.FormatStyle.MEDIUM))
            Months -> java.time.YearMonth.parse(key).format(java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy"))
            Years -> key
        }
    }.getOrDefault(key)
}

@Composable
fun MewseumApp(model: MewseumModel) {
    val library by model.library.collectAsStateWithLifecycle()
    val setup by model.setup.collectAsStateWithLifecycle()
    val quiet by model.quietMotion.collectAsStateWithLifecycle()
    val showMimi by model.showMimi.collectAsStateWithLifecycle()
    val autoplay by model.autoplay.collectAsStateWithLifecycle()
    val enabled by model.aiEnabled.collectAsStateWithLifecycle()
    val proposedGroups by model.petGroups.collectAsStateWithLifecycle()
    val trashed by model.trash.collectAsStateWithLifecycle()
    val index by model.ai.indexing.collectAsStateWithLifecycle(initialValue = emptyList())
    val indexing = index.any { it.state == androidx.work.WorkInfo.State.RUNNING }
    val work by model.work.collectAsStateWithLifecycle()
    val notice by model.notice.collectAsStateWithLifecycle()
    val issues by model.issues.collectAsStateWithLifecycle()
    val shortcut by model.shortcut.collectAsStateWithLifecycle()
    val memoryLink by model.widgetMemory.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableStateOf(GalleryTab.Photos) }
    val libraryScroll = rememberLazyGridState()
    var filter by rememberSaveable { mutableStateOf(MediaFilter.All) }
    var query by rememberSaveable { mutableStateOf("") }
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    var currentAlbum by rememberSaveable { mutableStateOf<String?>(null) }
    var currentCat by rememberSaveable { mutableStateOf<String?>(null) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var addMenu by rememberSaveable { mutableStateOf(false) }
    var mimiCue by remember { mutableStateOf<MimiClip?>(null) }
    val mimiPlacement = remember { MimiPlacement() }
    var scanningDevice by rememberSaveable { mutableStateOf(false) }
    val closeScan = { scanningDevice = false }
    var permissionResult by remember { mutableIntStateOf(0) }
    val galleryPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionResult++
    }
    val requestGalleryAccess = { galleryPermission.launch(deviceGalleryPermissions()) }
    val findCats = { scanningDevice = true }
    var trashOpen by rememberSaveable { mutableStateOf(false) }
    var groupToReview by remember { mutableStateOf<PetGroup?>(null) }
    var similarTo by rememberSaveable { mutableStateOf<String?>(null) }
    var memoriesView by rememberSaveable { mutableStateOf(false) }
    var stickersView by rememberSaveable { mutableStateOf(false) }
    var timelineScale by rememberSaveable { mutableStateOf(TimelineScale.Months) }
    var undoTrash by remember { mutableStateOf<Memory?>(null) }
    var confirmation by remember { mutableStateOf<String?>(null) }
    var editCat by remember { mutableStateOf<Cat?>(null) }
    var editAlbum by remember { mutableStateOf<Album?>(null) }
    var pickAlbum by remember { mutableStateOf<Set<String>?>(null) }
    var problems by remember { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var visualIds by remember { mutableStateOf<List<String>?>(null) }
    var visualLoading by remember { mutableStateOf(false) }
    var exportSelection by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(IMPORT_LIMIT)) {
        if (it.isNotEmpty()) {
            tab = GalleryTab.Photos
            model.import(it)
        }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        it?.let(model::restore)
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
        if (it != null) model.export(it, exportSelection?.toSet())
        exportSelection = null
    }
    var savingSticker by rememberSaveable { mutableStateOf<String?>(null) }
    var showStickerPack by rememberSaveable { mutableStateOf(false) }
    val saveSticker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val sticker = library.stickers.firstOrNull { it.id == savingSticker }
        savingSticker = null
        if (uri != null && sticker != null) model.edit {
            try {
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri) ?: throw java.io.IOException()
                    output.use { target -> model.store.fileFor(sticker).inputStream().use { it.copyTo(target) } }
                }
                model.notice.value = "Sticker saved"
            } catch (_: java.io.IOException) {
                model.notice.value = "Couldn’t save the sticker"
            } catch (_: SecurityException) {
                model.notice.value = "This folder won’t let Mewseum save the sticker"
            }
        }
    }
    val stickers = remember(library.stickers) { library.stickers.take(30) }
    var activeCapture by rememberSaveable { mutableStateOf<String?>(null) }
    val capture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = activeCapture?.let { File(context.cacheDir, "capture/$it") }
        activeCapture = null
        if (file != null && success) {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.originals", file)
            tab = GalleryTab.Photos
            model.import(listOf(uri)) { file.delete() }
        } else file?.delete()
    }
    val takePhoto = {
        try {
            val folder = File(context.cacheDir, "capture").apply { mkdirs() }
            val image = File.createTempFile("camera-", ".jpg", folder)
            activeCapture = image.name
            capture.launch(FileProvider.getUriForFile(context, "${context.packageName}.originals", image))
        } catch (_: Exception) {
            activeCapture?.let { File(context.cacheDir, "capture/$it").delete() }
            activeCapture = null
            model.notice.value = "Android couldn’t open a camera."
        }
    }
    val add = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
    val restoreAction = { restore.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) }
    val exportAll = {
        exportSelection = null
        export.launch("Mewseum-${java.time.LocalDate.now()}.zip")
    }
    LaunchedEffect(undoTrash) {
        val memory = undoTrash ?: return@LaunchedEffect
        val result = snackbar.showSnackbar("Moved to Recently deleted", actionLabel = "Undo",
            withDismissAction = true, duration = SnackbarDuration.Short)
        if (undoTrash === memory) undoTrash = null
        if (result == SnackbarResult.ActionPerformed) model.edit { model.store.restoreTrash(memory) }
    }
    LaunchedEffect(notice) {
        val message = notice ?: return@LaunchedEffect
        if (issues.isNotEmpty()) {
            if (snackbar.showSnackbar(message, actionLabel = "Details", withDismissAction = true,
                duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) problems = true
        } else {
            confirmation = message
            try { delay(2100) } finally { confirmation = null }
        }
        model.notice.compareAndSet(message, null)
    }
    LaunchedEffect(setup, shortcut) {
        if (setup == true && shortcut != null) {
            when (shortcut) {
                Shortcut.Add -> add()
                Shortcut.Favorites -> {
                    tab = GalleryTab.Photos; filter = MediaFilter.Favorites; query = ""; similarTo = null
                }
                null -> Unit
            }
            model.shortcut.value = null
        }
    }
    LaunchedEffect(setup, memoryLink, library.photos) {
        val photoId = memoryLink
        if (setup == true && photoId != null && library.photos.any { it.id == photoId }) {
            tab = GalleryTab.Photos
            detail = photoId
            model.widgetMemory.value = null
        }
    }
    val searchQuery = remember(query, library.cats, filter) {
        parseMuseumQuery(library.cats, query, LibraryFilter(filter == MediaFilter.Favorites, filter.type))
    }
    val photosIndexed = index.count { it.state == androidx.work.WorkInfo.State.SUCCEEDED }
    LaunchedEffect(searchQuery, similarTo, enabled, photosIndexed, tab) {
        visualIds = null
        val prompt = searchQuery.visualText
        if (!enabled || similarTo == null && (tab != GalleryTab.Search || prompt == null || prompt.length < 3)) return@LaunchedEffect
        if (similarTo == null) delay(240)
        visualLoading = true
        try {
            val source = similarTo
            visualIds = if (source == null) model.ai.search(requireNotNull(prompt)) else model.ai.similar(source)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            visualIds = emptyList()
        } finally {
            visualLoading = false
        }
    }
    BackHandler(setup == true && (detail != null || settings || scanningDevice || selected.isNotEmpty() || currentAlbum != null ||
        currentCat != null || similarTo != null || memoriesView || stickersView || tab != GalleryTab.Photos)) {
        when {
            scanningDevice -> closeScan()
            settings -> settings = false
            detail != null -> detail = null
            selected.isNotEmpty() -> selected = arrayListOf()
            currentAlbum != null -> currentAlbum = null
            currentCat != null -> currentCat = null
            similarTo != null -> similarTo = null
            memoriesView -> memoriesView = false
            stickersView -> stickersView = false
            else -> tab = GalleryTab.Photos
        }
    }
    val shareMemory: (Memory) -> Unit = { memory ->
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.originals", model.store.fileFor(memory))
        val send = Intent(Intent.ACTION_SEND).setType(memory.mimeType)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newUri(context.contentResolver, memory.fileName, uri)
        context.startActivity(Intent.createChooser(send, if (memory.isSticker) "Share sticker" else "Share memory"))
    }
    val openMemory = library.photos.firstOrNull { it.id == detail } ?: library.stickers.firstOrNull { it.id == detail }
    val activeAlbum = library.albums.firstOrNull { it.id == currentAlbum }
    val activeCat = library.cats.firstOrNull { it.id == currentCat }
    val viewingSubgallery = activeAlbum != null || activeCat != null || similarTo != null || memoriesView || stickersView
    val memoryStory = remember(library.photos) { library.photos.filter(Memory::favorite).take(25)
        .ifEmpty { library.photos.take(15) } }
    val gallery by produceState(emptyList<Memory>(), library, filter, query, visualIds, activeAlbum,
        activeCat, similarTo, memoriesView, stickersView, tab) {
        value = withContext(Dispatchers.Default) {
            val byId = library.photos.associateBy(Memory::id)
            val filterMedia: (Memory) -> Boolean = {
                (filter != MediaFilter.Favorites || it.favorite) && (filter.type == null || it.mediaType == filter.type)
            }
            when {
                activeAlbum != null -> library.photos.filter { matchesAlbum(activeAlbum, it) }
                activeCat != null -> library.photos.filter { activeCat.id in it.catIds }
                memoriesView -> memoryStory
                stickersView -> library.stickers
                similarTo != null -> visualIds.orEmpty().mapNotNull(byId::get)
                tab != GalleryTab.Search || query.isBlank() -> library.photos.filter(filterMedia)
                else -> fuseMuseumSearch(searchMemories(library, searchQuery),
                    visualIds.orEmpty().mapNotNull(byId::get).filter(searchQuery::accepts))
            }
        }
    }

    val showTabBar = setup == true && openMemory == null && selected.isEmpty() && !settings && !scanningDevice
    val haze = rememberHazeState()
    LaunchedEffect(showTabBar, tab, showMimi, quiet) {
        if (!showTabBar || tab != GalleryTab.Photos || !showMimi || quiet) return@LaunchedEffect
        var previous = libraryScroll.firstVisibleItemIndex to libraryScroll.firstVisibleItemScrollOffset
        var last = android.os.SystemClock.uptimeMillis()
        var lastCue = 0L
        snapshotFlow { libraryScroll.firstVisibleItemIndex to libraryScroll.firstVisibleItemScrollOffset }.collect { next ->
            val now = android.os.SystemClock.uptimeMillis()
            val fast = abs(next.first - previous.first) > 2 ||
                next.first == previous.first && abs(next.second - previous.second) >= 92
            if (libraryScroll.isScrollInProgress && fast && now - last < 65 && now - lastCue > 900 && mimiCue == null) {
                mimiCue = MimiClip.Scroll
                lastCue = now
            }
            last = now
            previous = next
        }
    }
    val navigationClearance = when {
        !showTabBar -> 0.dp
        showMimi -> 124.dp
        else -> 72.dp
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalMimiPlacement provides mimiPlacement) {
    Scaffold(
        containerColor = if (openMemory == null) MaterialTheme.colorScheme.background else Color(0xff0d0e0d),
        contentWindowInsets = if (openMemory == null) ScaffoldDefaults.contentWindowInsets else WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar, Modifier.padding(bottom = navigationClearance)) },
    ) { insets ->
        Box(Modifier.fillMaxSize().then(if (openMemory == null) Modifier.pawPattern() else Modifier)) {
            val blossoms = remember { BlossomState() }
            // The thicket grows behind the screen, so it can never sit on a control.
            BlossomLayer(blossoms, mimiPlacement, front = false, visible = showTabBar && openMemory == null, free = false,
                quiet = quiet, modifier = Modifier.matchParentSize())
            val surface = Modifier.fillMaxSize().padding(insets)
                .then(if (showTabBar) Modifier.hazeSource(haze) else Modifier)
            when {
                setup == null -> Box(surface, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                setup == false -> Welcome(surface, quiet || !showMimi, model::completeSetup,
                    choose = { model.completeSetup(); add() },
                    findCats = { model.completeSetup(); findCats() },
                    restore = { model.completeSetup(); restoreAction() })
                scanningDevice -> key(permissionResult) {
                    GalleryScan(surface, back = closeScan, requestAccess = requestGalleryAccess) { uris ->
                        closeScan()
                        tab = GalleryTab.Photos
                        filter = MediaFilter.All
                        model.importGalleryMatches(uris)
                    }
                }
                settings -> Settings(surface, model, quiet, enabled, autoplay, exportAll, restoreAction) { settings = false }
                openMemory != null -> MemoryDetail(
                    surface, openMemory, library.cats, model.store,
                    gallery.takeIf { found -> found.any { it.id == openMemory.id } }
                        ?: if (openMemory.isSticker) library.stickers else library.photos,
                    autoplay = autoplay,
                    back = { detail = null }, navigate = { detail = it.id },
                    onShare = { shareMemory(openMemory) },
                    onSaveSticker = {
                        savingSticker = openMemory.id
                        saveSticker.launch("Mewseum sticker.png")
                    },
                    onStickerPack = { showStickerPack = true },
                    onAlbum = { pickAlbum = setOf(openMemory.id) },
                    onChange = { action -> model.edit { model.store.edit(openMemory.id, action) } },
                    onSimilar = if (enabled) ({ similarTo = openMemory.id; query = ""; detail = null }) else null,
                    onEditPhoto = { turns, square, light -> model.edit {
                        val copy = model.store.createEditedCopy(openMemory, turns, square, light)
                        detail = copy.id
                        if (enabled) model.ai.enqueue()
                        model.notice.value = "Edited copy saved"
                    } },
                    onStudio = { tool, point -> model.createStudioCopy(openMemory, tool, point) { detail = it.id } },
                    onDelete = { model.edit {
                        model.store.trash(openMemory); detail = null
                        undoTrash = openMemory
                        if (showMimi && !quiet) mimiCue = MimiClip.Nudge
                    } },
                )
                else -> Column(surface) {
                    Header(
                        title = activeAlbum?.name ?: activeCat?.name ?: when {
                            similarTo != null -> "Similar photos"
                            memoriesView -> "Little moments"
                            stickersView -> "Stickers"
                            tab == GalleryTab.Photos && library.photos.isEmpty() -> "Mewseum"
                            else -> tab.label
                        },
                        back = if (viewingSubgallery) ({
                            currentAlbum = null; currentCat = null; similarTo = null; memoriesView = false; stickersView = false
                            selected = arrayListOf()
                        }) else null,
                        settings = { settings = true },
                        action = when {
                            activeAlbum != null -> ({ editAlbum = activeAlbum })
                            activeCat != null -> ({ editCat = activeCat })
                            tab == GalleryTab.Cats -> ({ editCat = Cat(name = "") })
                            tab == GalleryTab.Albums -> ({ editAlbum = Album(name = "") })
                            else -> ({ addMenu = true })
                        },
                        actionLabel = when {
                            viewingSubgallery -> "Edit"
                            tab == GalleryTab.Cats -> "New cat"
                            tab == GalleryTab.Albums -> "New album"
                            else -> "Add photos and videos"
                        },
                    )
                    if (selected.isNotEmpty()) {
                        SelectionBar(selected.size,
                            clear = { selected = arrayListOf() },
                            album = { pickAlbum = selected.toSet() },
                            favorite = {
                                val snapshot = selected.toSet()
                                model.edit {
                                    model.store.setFavorites(snapshot, true)
                                    selected = arrayListOf()
                                    if (showMimi && !quiet) mimiCue = MimiClip.Purr
                                }
                            },
                            remove = activeAlbum?.let { group -> {
                                val snapshot = selected.toSet()
                                model.edit { model.store.setMembership(group.id, snapshot, false); selected = arrayListOf() }
                            } },
                            collage = library.photos.filter { it.id in selected }.takeIf { photos ->
                                photos.size in 2..4 && photos.none(Memory::isVideo)
                            }?.let { pictures -> {
                                model.edit {
                                    val collage = model.store.createCollage(pictures)
                                    selected = arrayListOf()
                                    detail = collage.id
                                    if (enabled) model.ai.enqueue()
                                }
                            } },
                            export = {
                                exportSelection = ArrayList(selected)
                                export.launch("Mewseum-selection.zip")
                            },
                        )
                    }
                    when {
                        tab == GalleryTab.Home && !viewingSubgallery ||
                            tab == GalleryTab.Photos && library.photos.isEmpty() && !viewingSubgallery -> Home(
                            library, model.store, add, takePhoto, findCats, restoreAction, enabled, indexing,
                            bottom = navigationClearance,
                            reviewCount = proposedGroups.size,
                            enableOrganizing = { model.setAi(true) },
                            reviewPets = { tab = GalleryTab.Cats },
                            openMemories = { memoriesView = true },
                            favorites = { tab = GalleryTab.Photos; filter = MediaFilter.Favorites; query = ""; similarTo = null },
                            photos = { tab = GalleryTab.Photos; filter = MediaFilter.All; query = ""; similarTo = null },
                            open = { detail = it.id },
                        )
                        tab == GalleryTab.Photos || tab == GalleryTab.Search || viewingSubgallery -> {
                            if (!viewingSubgallery && selected.isEmpty()) {
                                if (tab == GalleryTab.Search) {
                                    SearchTools(query, { query = it }, visualLoading)
                                } else {
                                    LibraryToolbar(filter, { filter = it }, timelineScale, { timelineScale = it })
                                }
                            }
                            if (tab == GalleryTab.Search && query.isBlank() && !viewingSubgallery && selected.isEmpty()) {
                                SearchStart(enabled, library.photos.isNotEmpty(), { model.setAi(true) }, { query = it })
                            } else {
                                Gallery(
                                    gallery, selected, model.store,
                                    timeline = timelineScale.takeIf { tab == GalleryTab.Photos && !viewingSubgallery },
                                    changeTimeline = { timelineScale = it },
                                    bottom = navigationClearance,
                                    scroll = if (tab == GalleryTab.Photos && !viewingSubgallery) libraryScroll else null,
                                    onClick = { memory ->
                                        if (selected.isEmpty()) detail = memory.id else selected = toggle(selected, memory.id)
                                    },
                                    onLongClick = { selected = toggle(selected, it.id) },
                                    empty = {
                                        EmptyLibrary(
                                            if (similarTo != null) "No close matches yet"
                                            else if (tab == GalleryTab.Search) "No matching memories" else "Nothing here yet",
                                            if (similarTo != null) "Try again after you’ve added more photos."
                                            else if (tab == GalleryTab.Search) "Try a shorter or more familiar search."
                                            else if (viewingSubgallery) "Add memories from Library or a memory’s details."
                                            else "Memories you add will appear here.",
                                        )
                                    },
                                )
                            }
                        }
                        tab == GalleryTab.Cats -> CatList(library, model.store, { currentCat = it.id },
                            if (enabled) proposedGroups else emptyList(), { groupToReview = it },
                            add = { editCat = Cat(name = "") }, bottom = navigationClearance)
                        tab == GalleryTab.Albums -> AlbumList(library, model.store, { currentAlbum = it.id },
                            openTrash = { trashOpen = true }, openStickers = { stickersView = true },
                            add = { editAlbum = Album(name = "") }, bottom = navigationClearance)
                    }
                }
            }
            if (showTabBar) {
                FloatingGalleryNavigation(
                    tab, quiet, Modifier.align(Alignment.BottomCenter), haze,
                    showMimi = showMimi, placement = mimiPlacement,
                ) { next ->
                    tab = next
                    currentAlbum = null
                    currentCat = null
                    similarTo = null
                    memoriesView = false
                    stickersView = false
                    if (next != GalleryTab.Photos) filter = MediaFilter.All
                }
            }
            // The corners stay alive on every tab; she only goes after petals while she is free on the bar.
            BlossomLayer(blossoms, mimiPlacement, front = true, visible = showTabBar && openMemory == null, quiet = quiet,
                free = showMimi && showTabBar && mimiPlacement.parked == null && !(tab == GalleryTab.Search && query.isNotBlank()) &&
                    work?.importing != true && mimiCue == null,
                modifier = Modifier.matchParentSize())
            if (showMimi && (showTabBar || mimiPlacement.parked != null)) {
                MimiStage(mimiPlacement, tab, showTabBar, quiet, tab == GalleryTab.Search && query.isNotBlank(),
                    work?.importing == true, mimiCue, { mimiCue = null }, Modifier.matchParentSize())
            }
        }
    }
    }
    if (showStickerPack) AlertDialog(
        onDismissRequest = { showStickerPack = false },
        title = { Text("Add stickers to WhatsApp") },
        text = { Text(if (stickers.size < 3) "Make at least 3 stickers to add a pack."
            else "Add your ${stickers.size} newest stickers as Mewseum Cats. This updates the pack if you’ve added it before.") },
        confirmButton = {
            if (stickers.size >= 3) TextButton({
                showStickerPack = false
                val intent = whatsappPackIntent(context)
                if (intent.resolveActivity(context.packageManager) == null) {
                    model.notice.value = "WhatsApp isn’t available on this phone"
                } else model.edit {
                    try {
                        withContext(Dispatchers.IO) {
                            publishStickerPack(context, stickers.map(model.store::fileFor))
                        }
                        context.startActivity(intent)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        model.notice.value = "Couldn’t open the sticker pack in WhatsApp"
                    }
                }
            }) { Text("Open WhatsApp") }
        },
        dismissButton = { TextButton({ showStickerPack = false }) { Text("Close") } },
    )
    if (addMenu) AddPhotosSheet(
        close = { addMenu = false },
        choose = { addMenu = false; add() },
        scan = { addMenu = false; findCats() },
        capture = { addMenu = false; takePhoto() },
        restore = { addMenu = false; restoreAction() },
    )
    confirmation?.let { message ->
        Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface, shadowElevation = 3.dp,
                modifier = Modifier.padding(horizontal = 24.dp)) {
                Text(message, Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
            }
        }
    }
    if (trashOpen) TrashSheet(trashed, model.store, close = { trashOpen = false })
    groupToReview?.let { group ->
        ReviewPets(group, library, model.store, close = { groupToReview = null }) { accepted, name ->
            model.edit {
                model.store.reviewGroup(group, accepted, name)
                groupToReview = null
                if (accepted.isNotEmpty()) model.notice.value = "Added to their little museum"
            }
        }
    }
    editCat?.let { cat ->
        val petPhotoIds by model.petPhotoIds.collectAsStateWithLifecycle()
        CatEditor(cat, library.photos.filter { cat.id in it.catIds },
            library.photos.filter { it.id in petPhotoIds && !it.isVideo && cat.id !in it.catIds }.take(60),
            model.store, { editCat = null }, { updated, reference ->
            model.edit {
                if (reference == null) model.store.saveCat(updated)
                else {
                    val found = model.store.createCatProfile(updated, reference)
                    model.notice.value = "${updated.name}: $found photo${if (found == 1) "" else "s"}, album made"
                }
                editCat = null
            }
        }, if (cat.name.isBlank()) null else ({
            model.edit { model.store.deleteCat(cat.id); editCat = null; currentCat = null }
        }))
    }
    editAlbum?.let { group ->
        AlbumEditor(group, library.cats, { editAlbum = null }, { updated ->
            model.edit { model.store.saveAlbum(updated); editAlbum = null }
        }, if (group.name.isBlank()) null else ({
            model.edit { model.store.deleteAlbum(group.id); editAlbum = null; currentAlbum = null }
        }))
    }
    pickAlbum?.let { ids ->
        PickAlbum(library.albums, { pickAlbum = null }, { group ->
            model.edit { model.store.setMembership(group.id, ids, true); pickAlbum = null; selected = arrayListOf() }
        }, { name ->
            model.edit { model.store.saveAlbum(Album(name = name, photoIds = ids.toList())); pickAlbum = null; selected = arrayListOf() }
        })
    }
    work?.let { status ->
        if (status.importing && showTabBar) {
            Box(Modifier.fillMaxSize().safeDrawingPadding().padding(bottom = navigationClearance + 16.dp),
                contentAlignment = Alignment.BottomCenter) {
                Surface(shape = MaterialTheme.shapes.large, shadowElevation = 4.dp) {
                    Row(Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.size(17.dp), strokeWidth = 2.dp)
                        Text("Adding photos and videos", Modifier.weight(1f, fill = false),
                            style = MaterialTheme.typography.bodyMedium)
                        TextButton(model::cancelWork) { Text("Stop") }
                    }
                }
            }
        } else AlertDialog(
            onDismissRequest = {}, title = { Text(status.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (status.total > 0) {
                        LinearProgressIndicator(progress = { status.complete.toFloat() / status.total }, Modifier.fillMaxWidth())
                        Text("${status.complete} of ${status.total}")
                    } else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton(onClick = model::cancelWork) { Text("Stop") } },
        )
    }
    if (problems) AlertDialog(
        onDismissRequest = { problems = false }, title = { Text("Import details") },
        text = { LazyColumn { items(issues) { Text(it, Modifier.padding(bottom = 8.dp)) } } },
        confirmButton = { TextButton(onClick = { problems = false; model.issues.value = emptyList() }) { Text("Done") } },
    )
}

private fun toggle(current: List<String>, id: String) =
    ArrayList(if (id in current) current - id else current + id)

@Composable
private fun Header(title: String, back: (() -> Unit)?, settings: () -> Unit, action: () -> Unit, actionLabel: String) {
    Row(Modifier.fillMaxWidth().padding(start = if (back == null) 20.dp else 6.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        back?.let { IconButton(onClick = it) { Icon(Whim.Back, "Back") } }
        Box(Modifier.weight(1f)) {
            ScreenHeading(title, Modifier.mimiPerch("heading-$title"), branded = title == "Mewseum")
        }
        IconButton(onClick = settings) { Icon(Whim.Settings, "Settings") }
        FilledTonalIconButton(onClick = action, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
            Icon(if (actionLabel == "Edit") Whim.Edit else Whim.Add, actionLabel)
        }
    }
}

@Composable
private fun Welcome(modifier: Modifier, quiet: Boolean, finish: () -> Unit, choose: () -> Unit,
    findCats: () -> Unit, restore: () -> Unit) {
    var importStep by rememberSaveable { mutableStateOf(false) }
    BackHandler(importStep) { importStep = false }
    LazyColumn(modifier, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Mewseum", Modifier.weight(1f), style = wordmark, color = MaterialTheme.colorScheme.primary)
                TextButton(finish) { Text("Skip") }
            }
        }
        if (importStep) {
            item { ScreenHeading("Bring in your cats", Modifier.fillMaxWidth()) }
            item { Button(choose, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Choose photos") } }
            item { OutlinedButton(findCats, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Find cats on this phone") } }
            item { OutlinedButton(restore, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Restore a backup") } }
        } else {
            item { WelcomeArtwork("A little museum") }
            item { Mimi(quiet) }
            item {
                Text("A home for all the little things they do.", style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.fillMaxWidth())
            }
            item {
                Text("Mewseum recognizes your cats and what’s in your photos, right on this phone.",
                    Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                Button(onClick = { importStep = true }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                    Text("Get started")
                }
            }
        }
    }
}

@Composable
private fun WelcomeArtwork(title: String) {
    Box(Modifier.fillMaxWidth().aspectRatio(1.5f).clip(MaterialTheme.shapes.extraLarge)
        .background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.surface)))
        .pawPattern(MaterialTheme.colorScheme.primary.copy(alpha = .13f), spacing = 46.dp, paw = 13.dp)) {
        Text(title, Modifier.align(Alignment.TopStart).fillMaxWidth(.5f).padding(20.dp),
            style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onTertiaryContainer)
        Image(painterResource(R.drawable.mimi_celebrate), null,
            Modifier.align(Alignment.BottomEnd).fillMaxHeight(.86f).padding(end = 10.dp, bottom = 6.dp))
    }
}

@Composable
private fun Home(library: LibrarySnapshot, store: LibraryStore, add: () -> Unit,
    takePhoto: () -> Unit, findCats: () -> Unit, restore: () -> Unit, organizing: Boolean, indexing: Boolean,
    bottom: androidx.compose.ui.unit.Dp, reviewCount: Int, enableOrganizing: () -> Unit, reviewPets: () -> Unit, openMemories: () -> Unit,
    favorites: () -> Unit, photos: () -> Unit, open: (Memory) -> Unit) {
    val featured = remember(library.photos) {
        library.photos.filter(Memory::favorite).take(6).ifEmpty { library.photos.take(6) }
    }
    LazyColumn(
        contentPadding = PaddingValues(bottom = 20.dp + bottom),
        verticalArrangement = Arrangement.spacedBy(19.dp),
    ) {
        if (featured.isEmpty()) item {
            Column(Modifier.padding(horizontal = 17.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                WelcomeArtwork("Make it theirs.")
                Button(add, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Icon(Whim.Add, "Add photos and videos", Modifier.size(28.dp))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    GlyphButton(R.drawable.ic_camera, "Take a photo", takePhoto)
                    GlyphButton(R.drawable.ic_cat, "Find cats on this phone", findCats)
                    GlyphButton(R.drawable.ic_backup, "Bring in a backup", restore)
                }
            }
        }
        if (featured.isNotEmpty()) {
            item {
                LazyRow(Modifier.mimiPerch("home-moments"),contentPadding = PaddingValues(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(featured, key = Memory::id) { memory ->
                        val touch = remember { MutableInteractionSource() }
                        Surface(onClick = { open(memory) }, shape = MaterialTheme.shapes.extraLarge,
                            interactionSource = touch,
                            modifier = Modifier.width(236.dp).aspectRatio(1.23f).mimiPerch("moment-${memory.id}")
                                .pressScale(touch, .95f)) {
                            Box(Modifier.fillMaxSize()) {
                                MemoryImage(store, memory, Modifier.matchParentSize())
                                Box(Modifier.fillMaxWidth().align(Alignment.BottomCenter)
                                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xb8000000))))
                                    .padding(start = 16.dp, end = 15.dp, top = 20.dp, bottom = 13.dp)) {
                                    val date = (memory.capturedAt ?: memory.importedAt).take(10)
                                    val day = runCatching { java.time.LocalDate.parse(date).format(
                                        java.time.format.DateTimeFormatter.ofPattern("MMM d")
                                    ) }.getOrDefault(date)
                                    Text(memory.caption.ifBlank { day },
                                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.titleMedium, color = Color.White)
                                }
                            }
                        }
                    }
                    item(key = "all") {
                        Box(Modifier.height(192.dp).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                            Orb(Whim.Next, "See all moments", openMemories)
                        }
                    }
                }
            }
        }
        if (library.photos.isNotEmpty() && (!organizing || indexing || reviewCount > 0)) item {
            Surface(Modifier.padding(horizontal = 17.dp).mimiPerch("home-organize"), shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
                Row(Modifier.fillMaxWidth().animateContentSize().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.mimi_purr), null, Modifier.size(64.dp))
                    Spacer(Modifier.weight(1f))
                    when {
                        !organizing -> Orb(Whim.Sparkle, "Turn on smart features", enableOrganizing, filled = true)
                        reviewCount > 0 -> {
                            Text("$reviewCount", style = MaterialTheme.typography.displaySmall)
                            Spacer(Modifier.width(14.dp))
                            Orb(Whim.Cat, "Meet your suggested groups", reviewPets, filled = true)
                        }
                        else -> YarnLoader(width = 96.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchTools(query: String, change: (String) -> Unit, loading: Boolean) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        MuseumSearchField(query, change)
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
private fun SearchStart(enabled: Boolean, hasMemories: Boolean, optIn: () -> Unit, search: (String) -> Unit) {
    LazyColumn(contentPadding = PaddingValues(19.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            if (!hasMemories) {
                EmptyLibrary("Find a little moment", "Photos appear in search after you add them to your library.")
            } else {
                Box(Modifier.fillMaxWidth().height(150.dp).clip(MaterialTheme.shapes.extraLarge)
                    .background(MaterialTheme.colorScheme.tertiaryContainer)
                    .pawPattern(MaterialTheme.colorScheme.primary.copy(alpha = .12f), spacing = 44.dp, paw = 12.dp),
                    contentAlignment = Alignment.Center) {
                    Image(painterResource(R.drawable.mimi_purr), null, Modifier.size(112.dp))
                }
                if (enabled) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("In a box", "By the window", "Sleeping", "Favorites").forEach { query ->
                            SuggestionChip(onClick = { search(query) }, label = { Text(query) },
                                shape = androidx.compose.foundation.shape.CircleShape)
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        Orb(Whim.Sparkle, "Turn on smart features", optIn, filled = true)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddPhotosSheet(
    close: () -> Unit, choose: () -> Unit, scan: () -> Unit,
    capture: () -> Unit, restore: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = close, containerColor = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ScreenHeading("Add to Mewseum")
            Button(choose, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Choose photos and videos") }
            GroupAction("Scan phone gallery for cats", scan)
            GroupAction("Take a photo", capture)
            GroupAction("Restore a backup", restore)
        }
    }
}

@Composable
private fun LibraryToolbar(filter: MediaFilter, setFilter: (MediaFilter) -> Unit, timeline: TimelineScale,
    changeTimeline: (TimelineScale) -> Unit) {
    var options by remember { mutableStateOf(false) }
    val visible = listOf(MediaFilter.All, MediaFilter.Favorites)
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FilterPill(filter == MediaFilter.Favorites) { setFilter(if (it) MediaFilter.Favorites else MediaFilter.All) }
        Spacer(Modifier.weight(1f))
        Box {
            FilledTonalIconButton({ options = true }, Modifier.size(48.dp)) {
                Icon(Whim.More, "Library options")
            }
            DropdownMenu(expanded = options, onDismissRequest = { options = false }) {
                for (type in listOf(MediaFilter.All, MediaFilter.Images, MediaFilter.Videos)) {
                    DropdownMenuItem(
                        text = { Text(if (type == MediaFilter.All) "Photos and videos" else type.label) },
                        onClick = { setFilter(type); options = false },
                        leadingIcon = if (filter == type) ({ Icon(Whim.Check, null) }) else null,
                    )
                }
                HorizontalDivider()
                for (scale in TimelineScale.entries) {
                    DropdownMenuItem(text = { Text(scale.label) }, onClick = { changeTimeline(scale); options = false },
                        leadingIcon = if (timeline == scale) ({ Icon(Whim.Check, null) }) else null)
                }
            }
        }
    }
}

@Composable
private fun Gallery(photos: List<Memory>, selected: List<String>, store: LibraryStore, timeline: TimelineScale?,
    changeTimeline: (TimelineScale) -> Unit, bottom: androidx.compose.ui.unit.Dp, scroll: LazyGridState?,
    onClick: (Memory) -> Unit, onLongClick: (Memory) -> Unit, empty: @Composable () -> Unit) {
    if (photos.isEmpty()) {
        LazyColumn { item { empty() } }
        return
    }
    val dates = timeline != null
    val ordered = remember(photos, dates) {
        if (dates) photos.sortedByDescending { it.capturedAt ?: it.importedAt } else photos
    }
    val groups = remember(ordered, timeline) {
        if (timeline == null) mapOf(null to ordered) else ordered.groupBy(timeline::bucket)
    }
    val selectedIds = remember(selected) { selected.toHashSet() }
    val gridState = scroll ?: rememberLazyGridState()
    var anchor by remember { mutableStateOf<Pair<String, Int>?>(null) }
    LaunchedEffect(timeline, groups) {
        val (key, offset) = anchor ?: return@LaunchedEffect
        var start = 0
        for ((date, memories) in groups) {
            if (date != null) start++
            val index = memories.indexOfFirst { it.id == key }
            if (index != -1) {
                gridState.requestScrollToItem(start + index, offset)
                break
            }
            start += memories.size
        }
        anchor = null
    }
    val currentChange by rememberUpdatedState(changeTimeline)
    val pinch = if (timeline == null) Modifier else Modifier.pointerInput(timeline) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var zoom = 1f
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.count { it.pressed } < 2) continue
                zoom *= event.calculateZoom()
                val direction = when {
                    zoom < .79f -> 1
                    zoom > 1.26f -> -1
                    else -> 0
                }
                event.changes.forEach { it.consume() }
                val next = TimelineScale.entries.getOrNull(timeline.ordinal + direction)
                if (next != null && next != timeline) {
                    val point = event.calculateCentroid()
                    val tile = gridState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
                        !item.key.toString().startsWith("date-") &&
                            point.x >= item.offset.x && point.x < item.offset.x + item.size.width &&
                            point.y >= item.offset.y && point.y < item.offset.y + item.size.height
                    }
                    anchor = tile?.let { it.key.toString() to -it.offset.y }
                    currentChange(next)
                    break
                }
            } while (event.changes.any { it.pressed })
        }
    }
    val gap = if (dates) 1.5.dp else 5.dp
    val outer = if (dates) 0.dp else 12.dp
    LazyVerticalGrid(timeline?.let { GridCells.Fixed(it.columns) } ?: GridCells.Adaptive(107.dp),
        modifier = pinch, state = gridState,
        contentPadding = PaddingValues(start = outer, top = 8.dp, end = outer, bottom = 12.dp + bottom),
        horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
        groups.forEach { (date, memories) ->
            if (date != null && timeline != null) item("date-$date", span = { GridItemSpan(maxLineSpan) }) {
                Text(timeline.label(date), Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.titleMedium)
            }
            items(memories, key = Memory::id) { memory ->
                val marked = memory.id in selectedIds
                val touch = remember { MutableInteractionSource() }
                val haptics = LocalHapticFeedback.current
                // Selected photos sink into a rounded mat, the way prints sit in a museum frame.
                val corner by animateDpAsState(if (marked) 14.dp else if (dates) 0.dp else 12.dp,
                    MuseumSpring.Snappy.spec(), label = "mat")
                val inset by animateFloatAsState(if (marked) .86f else 1f, MuseumSpring.Bouncy.spec(), label = "sink")
                Box(
                    Modifier.animateItem().aspectRatio(1f).mimiPerch(memory.id)
                        .background(if (marked) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .combinedClickable(touch, indication = null,
                            onClickLabel = if (selected.isEmpty()) "Open memory" else "Toggle selection",
                            onClick = {
                                if (selected.isNotEmpty()) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                onClick(memory)
                            }, onLongClickLabel = "Select memory", onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onLongClick(memory)
                            }),
                ) {
                    Box(Modifier.matchParentSize().pressScale(touch, .93f, inset)
                        .clip(SmoothCornerShape(corner)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                        MemoryImage(store, memory, Modifier.matchParentSize())
                        if (memory.isVideo) MediaBadge(Whim.Play, "Video",
                            Modifier.align(Alignment.BottomStart).padding(5.dp))
                        AnimatedVisibility(!marked && memory.favorite, Modifier.align(Alignment.TopEnd).padding(5.dp),
                            enter = scaleIn(MuseumSpring.Bouncy.spec()) + fadeIn(), exit = scaleOut() + fadeOut()) {
                            MediaBadge(Whim.HeartFilled, "Favorite", Modifier)
                        }
                    }
                    AnimatedVisibility(marked, Modifier.align(Alignment.TopEnd).padding(5.dp),
                        enter = scaleIn(MuseumSpring.Bouncy.spec(), initialScale = .3f) + fadeIn(),
                        exit = scaleOut(targetScale = .3f) + fadeOut()) {
                        SelectionMark()
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaBadge(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier) {
    Surface(modifier, color = Color(0xcc191a16), contentColor = Color.White, shape = CircleShape) {
        Icon(icon, label, Modifier.padding(5.dp).size(15.dp))
    }
}

@Composable
internal fun MemoryImage(store: LibraryStore, memory: Memory, modifier: Modifier, detail: Boolean = false,
    brightness: Float = 0f) {
    val preview by produceState<ImageBitmap?>(null, memory.hash, detail) {
        value = store.thumbnail(memory, detail)?.asImageBitmap()
    }
    val bitmap = preview
    if (bitmap != null) {
        Image(bitmap, memory.caption.ifBlank { memory.fileName }, modifier.develop(memory.hash),
            contentScale = if (detail) ContentScale.Fit else ContentScale.Crop,
            colorFilter = if (brightness == 0f) null else androidx.compose.ui.graphics.ColorFilter.colorMatrix(
                androidx.compose.ui.graphics.ColorMatrix(brightnessMatrix(brightness))))
    } else Box(modifier, contentAlignment = Alignment.Center) {
        Icon(if (memory.isVideo) Whim.Play else Whim.Cat, null)
    }
}

@Composable
private fun SelectionBar(count: Int, clear: () -> Unit, album: () -> Unit, favorite: () -> Unit,
    remove: (() -> Unit)?, collage: (() -> Unit)?, export: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.primaryContainer) {
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(clear) { Text("$count selected · Clear") }
            TextButton(album) { Text("Add to album") }
            TextButton(favorite) { Text("Favorite") }
            remove?.let { TextButton(it) { Text("Remove from album") } }
            collage?.let { TextButton(it) { Text("Make collage") } }
            TextButton(export) { Text("Export selected photos") }
        }
    }
}

@Composable
private fun CatList(library: LibrarySnapshot, store: LibraryStore, open: (Cat) -> Unit, groups: List<PetGroup>,
    review: (PetGroup) -> Unit, add: () -> Unit, bottom: androidx.compose.ui.unit.Dp) {
    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp + bottom), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (groups.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("Familiar faces", style = MaterialTheme.typography.headlineMedium)
                    Text("Pick a group and give them a name.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(groups, key = PetGroup::key) { group ->
                        val label = library.cats.firstOrNull { it.id == group.suggestedCatId }?.let { "Could this be ${it.name}?" }
                            ?: "Meet this cat"
                        val cover = library.photos.firstOrNull { it.id in group.memoryIds }
                        Surface(onClick = { review(group) }, shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.width(154.dp)) {
                            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (cover != null) MemoryImage(store, cover, Modifier.fillMaxWidth().aspectRatio(1f)
                                    .clip(MaterialTheme.shapes.medium))
                                Text(label, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.titleMedium,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("${group.memoryIds.size} photos", Modifier.padding(start = 4.dp, bottom = 4.dp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        if (library.cats.isEmpty() && groups.isEmpty()) item {
            EmptyLibrary("Meet your cats", "Give a cat their own little corner of the gallery.") {
                Button(add) { Text("Add a cat") }
            }
        }
        items(library.cats, key = Cat::id) { cat ->
            val memories = library.photos.filter { cat.id in it.catIds }
            GroupRow(cat.name, cat.nickname ?: "${memories.size} memories",
                library.photos.firstOrNull { it.id == cat.coverPhotoId } ?: memories.firstOrNull(), store) { open(cat) }
        }
    }
}

@Composable
private fun AlbumList(library: LibrarySnapshot, store: LibraryStore, open: (Album) -> Unit,
    openTrash: () -> Unit, openStickers: () -> Unit, add: () -> Unit, bottom: androidx.compose.ui.unit.Dp) {
    LazyVerticalGrid(GridCells.Fixed(2), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 16.dp + bottom),
        horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                UtilityTile("Stickers", Modifier.weight(1.6f), openStickers, MaterialTheme.colorScheme.tertiaryContainer) {
                    StickerFan(library.stickers, store)
                }
                UtilityTile("Recently deleted", Modifier.weight(1f), openTrash) {
                    Box(Modifier.fillMaxSize().pawPattern(MaterialTheme.colorScheme.primary.copy(alpha = .12f), 40.dp, 11.dp),
                        contentAlignment = Alignment.Center) {
                        Box(Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.errorContainer),
                            contentAlignment = Alignment.Center) {
                            Icon(Whim.Trash, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
        if (library.albums.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            EmptyLibrary("Room for a collection", "Make a little album for your favorite memories.",
                art = R.drawable.mimi_celebrate) { Button(add) { Text("New album") } }
        }
        items(library.albums, key = Album::id) { album ->
            val memories = remember(library.photos, album) { library.photos.filter { matchesAlbum(album, it) } }
            AlbumStack(album.name, memories.size, album.rule != null, memories.firstOrNull(), store) { open(album) }
        }
    }
}

/**
 * An album as a little pile of prints: two cards fanned out behind a white-bordered cover, with the count riding
 * on a corner and a star when the album fills itself.
 */
@Composable
private fun AlbumStack(name: String, count: Int, automatic: Boolean, cover: Memory?, store: LibraryStore, open: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val pressed by touch.collectIsPressedAsState()
    val fan by animateFloatAsState(if (pressed) 1.8f else 1f, MuseumSpring.Bouncy.spec(), label = "Fan")
    Column(Modifier.pressScale(touch, .95f).mimiPerch("album-$name")
        .clickable(touch, indication = null, onClick = open).semantics { contentDescription = name }) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            val back = Modifier.matchParentSize().padding(8.dp).shadow(2.dp, MaterialTheme.shapes.large)
            Box(back.graphicsLayer { rotationZ = -7f * fan }.clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.tertiaryContainer))
            Box(back.graphicsLayer { rotationZ = 5f * fan }.clip(MaterialTheme.shapes.large)
                .background(MaterialTheme.colorScheme.secondaryContainer))
            Surface(Modifier.matchParentSize().padding(6.dp), shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface, shadowElevation = 5.dp) {
                Box(Modifier.padding(7.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.tertiaryContainer)) {
                    if (cover != null) MemoryImage(store, cover, Modifier.matchParentSize())
                    else Image(painterResource(R.drawable.mimi_still), null, Modifier.matchParentSize().padding(18.dp))
                }
            }
            Row(Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 2.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary).padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (automatic) Icon(Whim.Sparkle, null, Modifier.size(12.dp), tint = MaterialTheme.colorScheme.tertiary)
                Text("$count", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary)
            }
        }
        Text(name, Modifier.fillMaxWidth().padding(top = 4.dp), style = MaterialTheme.typography.titleMedium,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A round glass-like button that carries a glyph and no words. */
@Composable
private fun Orb(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit,
    filled: Boolean = false) {
    val touch = remember { MutableInteractionSource() }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    Surface(onClick = { haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick); onClick() },
        modifier = Modifier.size(if (filled) 52.dp else 64.dp).pressScale(touch, .88f), shape = CircleShape,
        color = if (filled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        contentColor = if (filled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        shadowElevation = if (filled) 0.dp else 3.dp, interactionSource = touch) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, label, Modifier.size(26.dp)) }
    }
}

/** An emoji-faced secondary action: friendly, tappable and wordless. */
@Composable
private fun GlyphButton(icon: Int, label: String, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    Surface(onClick = onClick, modifier = Modifier.size(60.dp).pressScale(touch, .88f), shape = CircleShape,
        color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.primary,
        shadowElevation = 2.dp, interactionSource = touch) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), label, Modifier.size(26.dp))
        }
    }
}

/** All photos or just favorites: two glyphs and one selector that springs between them. */
@Composable
private fun FilterPill(favorites: Boolean, select: (Boolean) -> Unit) {
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val position by animateFloatAsState(if (favorites) 1f else 0f, MuseumSpring.Bouncy.spec(), label = "Filter")
    val width = 56.dp
    Box(Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surface).padding(4.dp)) {
        Box(Modifier.offset { androidx.compose.ui.unit.IntOffset((width.toPx() * position).toInt(), 0) }
            .size(width, 44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
        Row {
            listOf(false to "All photos", true to "Favorites").forEach { (heart, label) ->
                val active = favorites == heart
                Box(Modifier.size(width, 44.dp).clip(CircleShape).selectable(active, role = Role.Tab) {
                    if (!active) haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick)
                    select(heart)
                }, contentAlignment = Alignment.Center) {
                    val tint = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                    if (heart) Icon(Whim.HeartFilled, label, Modifier.size(22.dp),
                        tint = if (active) MaterialTheme.colorScheme.tertiary else tint)
                    else Icon(painterResource(R.drawable.ic_gallery), label, Modifier.size(22.dp), tint = tint)
                }
            }
        }
    }
}

/** A big square-ish door into a part of the museum, told with a picture rather than a label. */
@Composable
private fun UtilityTile(label: String, modifier: Modifier, open: () -> Unit,
    color: Color = MaterialTheme.colorScheme.surface, content: @Composable BoxScope.() -> Unit) {
    val touch = remember { MutableInteractionSource() }
    Surface(onClick = open, modifier = modifier.height(132.dp).pressScale(touch, .95f), shape = MaterialTheme.shapes.extraLarge,
        color = color, shadowElevation = 2.dp, interactionSource = touch) {
        Box(Modifier.fillMaxSize().semantics { contentDescription = label }, content = content)
    }
}

/** Cut-out stickers fan out over a transparency checkerboard and sway gently. */
@Composable
private fun StickerFan(stickers: List<Memory>, store: LibraryStore) {
    val checker = MaterialTheme.colorScheme.primary.copy(alpha = .10f)
    val sway by androidx.compose.animation.core.rememberInfiniteTransition(label = "Sticker sway").animateFloat(
        -3f, 3f, androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(2600, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            androidx.compose.animation.core.RepeatMode.Reverse), label = "Sway")
    Box(Modifier.fillMaxSize().drawBehind {
        val cell = 12.dp.toPx()
        var y = 0f
        var row = 0
        while (y < size.height) {
            var x = if (row % 2 == 0) 0f else cell
            while (x < size.width) {
                drawRect(checker, androidx.compose.ui.geometry.Offset(x, y), androidx.compose.ui.geometry.Size(cell, cell))
                x += 2 * cell
            }
            y += cell
            row++
        }
    }, contentAlignment = Alignment.Center) {
        if (stickers.isEmpty()) Image(painterResource(R.drawable.mimi_purr), null, Modifier.size(72.dp))
        else {
            val tilt = listOf(-12f, 10f, -2f)
            val shift = listOf(-38, 38, 0)
            stickers.take(3).forEachIndexed { index, sticker ->
                MemoryImage(store, sticker, Modifier.size(84.dp).offset(x = shift[index].dp)
                    .graphicsLayer { rotationZ = tilt[index] + sway * (index - 1) }, detail = true)
            }
        }
    }
}

@Composable
private fun GroupRow(title: String, subtitle: String, cover: Memory?, store: LibraryStore, open: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    Surface(onClick = open, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface,
        interactionSource = touch, modifier = Modifier.mimiPerch("group-$title").pressScale(touch, .97f)) {
        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            val square = Modifier.size(66.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.tertiaryContainer)
            if (cover != null) MemoryImage(store, cover, square)
            else Image(painterResource(R.drawable.mimi_still), null, square.padding(5.dp))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Whim.Next, null, Modifier.padding(6.dp))
        }
    }
}
