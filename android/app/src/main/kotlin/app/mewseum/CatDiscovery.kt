package app.mewseum

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File

/** How far the background search has got, for the screen that shows it. */
internal data class CatProgress(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val added: List<DeviceMemory> = emptyList(),
    val count: Int = 0,
)

/**
 * Looks through the phone's gallery for cats without anyone waiting on it. Every cat it finds is added to the museum
 * straight away, so the library fills in while the person uses the app. What it has already looked at is remembered, so
 * each later run only sees new pictures.
 */
internal object CatDiscovery {
    private const val WORK = "cat-discovery"
    val state = MutableStateFlow(CatProgress())

    fun start(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<DiscoverCatsWorker>()
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build())
    }
}

/** Screenshots and screen recordings are never the owner's own cat photos, even when a cat is on the screen. */
private fun isScreenCapture(name: String) = listOf("screenshot", "screenrecorder", "screen_recording", "screen recording")
    .any { name.startsWith(it, ignoreCase = true) }

/** A run stops after this long and asks to be run again, so no single run hogs the phone. */
private const val RUN_BUDGET_MS = 8 * 60_000L

/** Written after the pictures are safely in the museum, so an interrupted run never loses a find. */
private const val FLUSH_EVERY = 4

class DiscoverCatsWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val context = applicationContext
        if (!canScanDeviceGallery(context)) return@withContext Result.success()
        val seenFile = File(context.noBackupFilesDir, "discovery-seen.txt")
        val seen = if (seenFile.exists()) seenFile.readLines().toHashSet() else hashSetOf()
        val candidates = buildList {
            for (video in listOf(false, true)) {
                try { addAll(deviceMedia(context, video)) } catch (_: SecurityException) { /* access was withdrawn */ }
            }
        }.filter { it.uri.toString() !in seen && !isScreenCapture(it.title) }
        if (candidates.isEmpty()) return@withContext Result.success()

        val store = LibraryStore.get(context)
        val sense = try { CatSense(context) } catch (_: Exception) { null }
        val pending = mutableListOf<DeviceMemory>()
        val looked = mutableListOf<String>()
        val added = mutableListOf<DeviceMemory>()
        var done = 0
        var again = false

        suspend fun flush() {
            if (pending.isNotEmpty()) store.import(pending.map(DeviceMemory::uri)) { _, _ -> }
            if (looked.isNotEmpty()) seenFile.appendText(looked.joinToString("\n", postfix = "\n"))
            added += pending
            pending.clear()
            looked.clear()
            CatDiscovery.state.value = CatProgress(true, done, candidates.size, added.takeLast(8), added.size)
        }

        try {
            CatDiscovery.state.value = CatProgress(true, 0, candidates.size)
            val started = SystemClock.elapsedRealtime()
            PetDetector(context).use { detector ->
                for (media in candidates) {
                    ensureActive()
                    if (SystemClock.elapsedRealtime() - started > RUN_BUDGET_MS) { again = true; break }
                    val preview = try {
                        devicePreview(context, media, 640)
                    } catch (_: java.io.IOException) {
                        null
                    } catch (_: RuntimeException) {
                        null
                    }
                    if (preview != null) {
                        try { if (catSeen(detector, sense, preview, media.title)) pending += media } finally { preview.recycle() }
                    }
                    looked += media.uri.toString()
                    done++
                    if (pending.size >= FLUSH_EVERY || looked.size >= 25) flush()
                }
            }
            flush()
            if (added.isNotEmpty() && context.preferences.data.first()[aiEnabledKey] == true) Intelligence(context).enqueue()
            if (again) Result.retry() else Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w("MewseumScan", "discovery stopped", failure)
            Result.retry()
        } finally {
            sense?.close()
            CatDiscovery.state.value = CatDiscovery.state.value.copy(running = false)
        }
    }
}
