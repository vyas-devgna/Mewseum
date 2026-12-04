package app.mewseum

import app.mewseum.core.design.Whim
import android.util.Log
import android.Manifest.permission
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.util.Size
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.mewseum.core.design.DotLoader
import app.mewseum.core.design.MuseumSpring
import app.mewseum.core.design.SelectionMark
import app.mewseum.core.design.pawPattern
import app.mewseum.core.design.pressScale
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Whole-library access, never the partial "select photos" grant. Google Photos items that are backed up and still
 * on the phone live in the same MediaStore, so this one scan covers them too.
 */
internal fun deviceGalleryPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 33 -> arrayOf(permission.READ_MEDIA_IMAGES, permission.READ_MEDIA_VIDEO)
    else -> arrayOf(permission.READ_EXTERNAL_STORAGE)
}

internal fun canScanDeviceGallery(context: Context): Boolean =
    deviceGalleryPermissions().all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

private data class DeviceMemory(val uri: Uri, val title: String, val bytes: Long, val date: Long, val video: Boolean)

private fun deviceMedia(context: Context, video: Boolean): List<DeviceMemory> {
    val collection = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_TAKEN, MediaStore.MediaColumns.DATE_ADDED)
    val limit = if (video) VIDEO_BYTES else PHOTO_BYTES
    return context.contentResolver.query(
        collection, columns, "${MediaStore.MediaColumns.SIZE} BETWEEN 1 AND ?", arrayOf(limit.toString()),
        "${MediaStore.MediaColumns.DATE_ADDED} DESC",
    )?.use { cursor ->
        buildList {
            while (cursor.moveToNext()) {
                val date = cursor.getLong(3).takeIf { it > 0 } ?: cursor.getLong(4) * 1000L
                val uri = ContentUris.withAppendedId(collection, cursor.getLong(0))
                add(DeviceMemory(uri, cursor.getString(1) ?: if (video) "Video" else "Photo", cursor.getLong(2), date, video))
            }
        }
    }.orEmpty()
}

private fun devicePreview(context: Context, media: DeviceMemory, side: Int = 360): Bitmap? {
    if (Build.VERSION.SDK_INT >= 29) {
        try {
            return context.contentResolver.loadThumbnail(media.uri, Size(side, side), null).let { image ->
                if (image.config != Bitmap.Config.HARDWARE) image
                else image.copy(Bitmap.Config.ARGB_8888, false).also { image.recycle() }
            }
        } catch (_: java.io.IOException) {
            // A few providers only implement opening the original.
        }
    }
    if (media.video) {
        val decoder = MediaMetadataRetriever()
        return try {
            decoder.setDataSource(context, media.uri)
            decoder.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, side, side)
        } finally { decoder.release() }
    }
    return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, media.uri)) { decoder, info, _ ->
        val scale = minOf(1f, side.toFloat() / maxOf(info.size.width, info.size.height))
        decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1),
            (info.size.height * scale).toInt().coerceAtLeast(1))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
}

private data class CatScan(val matches: List<DeviceMemory>, val unavailable: Int)

/** Live numbers for the scanning screen: how far along we are and which cats have turned up so far. */
private data class ScanProgress(val done: Int = 0, val total: Int = 0, val found: List<DeviceMemory> = emptyList())

/**
 * Camera shots rarely look like a catalogue portrait: the cat is small and the room is busy. So look at the whole
 * frame with a lenient bar first, then at two square crops, which gives a small cat a bigger share of the detector's
 * 300 pixel view.
 */
private fun PetDetector.seesCat(frame: Bitmap): Boolean {
    if (boxes(frame, .32f).isNotEmpty()) return true
    val side = minOf(frame.width, frame.height)
    if (side < 96 || frame.width == frame.height) return false
    val wide = frame.width > frame.height
    val far = (if (wide) frame.width else frame.height) - side
    return listOf(0, far).any { offset ->
        val crop = if (wide) Bitmap.createBitmap(frame, offset, 0, side, side)
            else Bitmap.createBitmap(frame, 0, offset, side, side)
        try { boxes(crop, .4f).isNotEmpty() } finally { if (crop !== frame) crop.recycle() }
    }
}

/** Picture looks this much more like a cat than like anything else. Tuned on the log lines below. */
private const val CAT_MARGIN = .015f

/**
 * The quick detector decides when it is sure. Everything it rejects gets a second look from CLIP, which reads the whole
 * scene and so catches dark, small or half-hidden cats the detector walks past.
 */
private fun catSeen(detector: PetDetector, sense: CatSense?, frame: Bitmap, name: String): Boolean {
    val ssd = detector.boxes(frame, .05f).maxOfOrNull { it.first } ?: 0f
    if (ssd >= .32f || detector.seesCat(frame)) {
        Log.i("MewseumScan", "cat  detector=$ssd $name")
        return true
    }
    val margin = sense?.margin(frame) ?: return false
    Log.i("MewseumScan", "${if (margin >= CAT_MARGIN) "cat " else "none"} detector=$ssd clip=$margin $name")
    return margin >= CAT_MARGIN
}

private suspend fun findCats(context: Context, progress: (ScanProgress) -> Unit): CatScan = withContext(Dispatchers.IO) {
    var unavailable = 0
    val candidates = buildList {
        for (video in listOf(false, true)) {
            try { addAll(deviceMedia(context, video)) } catch (_: SecurityException) { continue }
        }
    }
    if (candidates.isEmpty()) return@withContext CatScan(emptyList(), unavailable)
    val found = mutableListOf<DeviceMemory>()
    val sense = try { CatSense(context) } catch (failure: Exception) { null }
    PetDetector(context).use { detector ->
        candidates.forEachIndexed { index, media ->
            currentCoroutineContext().ensureActive()
            val preview = try {
                devicePreview(context, media, 640)
            } catch (_: java.io.IOException) {
                null
            } catch (_: RuntimeException) {
                null
            }
            if (preview == null) unavailable++
            else try {
                if (catSeen(detector, sense, preview, media.title)) found += media
            } finally { preview.recycle() }
            progress(ScanProgress(index + 1, candidates.size, found.toList()))
        }
    }
    sense?.close()
    CatScan(found.sortedByDescending(DeviceMemory::date), unavailable)
}

@Composable
internal fun GalleryScan(modifier: Modifier, back: () -> Unit, requestAccess: () -> Unit, add: (List<Uri>) -> Unit) {
    val context = LocalContext.current
    var scanVersion by remember { mutableIntStateOf(0) }
    var foreground by remember { mutableStateOf(false) }
    var canScan by remember { mutableStateOf(canScanDeviceGallery(context)) }
    var asked by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<Uri>()) }
    LifecycleResumeEffect(Unit) {
        canScan = canScanDeviceGallery(context)
        foreground = true
        scanVersion++
        onPauseOrDispose { foreground = false }
    }
    // Ask for the whole library the moment this screen opens instead of waiting for a button press.
    LaunchedEffect(canScan) {
        if (!canScan && !asked) {
            asked = true
            requestAccess()
        }
    }
    var progress by remember { mutableStateOf(ScanProgress()) }
    val results by produceState<Result<CatScan>?>(null, scanVersion, canScan, foreground) {
        value = null
        progress = ScanProgress()
        if (!foreground || !canScan) return@produceState
        try {
            value = Result.success(findCats(context) { progress = it })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            value = Result.failure(failure)
        }
    }
    val scan = results?.getOrNull()
    val photos = scan?.matches.orEmpty()
    val groups = remember(photos) {
        photos.groupBy { media -> media.date.takeIf { it > 0 }?.let {
            YearMonth.from(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()))
        } }
    }
    val picked = remember(selected, photos) {
        if (selected.isEmpty()) emptyList() else photos.filter { it.uri in selected }
    }
    Column(modifier) {
        IconButton(onClick = back) { Icon(Whim.Back, "Back") }
        when {
            !canScan -> ScanStage(Modifier.weight(1f)) {
                Image(painterResource(R.drawable.mimi_still), null, Modifier.size(88.dp))
                Spacer(Modifier.height(20.dp))
                val touch = remember { MutableInteractionSource() }
                FilledIconButton(
                    onClick = {
                        // After two refusals Android stops asking, so fall through to the app's settings page.
                        if (asked && !canScan && scanVersion > 1) {
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", context.packageName, null)))
                        } else requestAccess()
                    },
                    Modifier.size(72.dp).pressScale(touch, .9f), interactionSource = touch,
                ) { Icon(Whim.Lock, "Allow all photos", Modifier.size(30.dp)) }
            }
            results == null -> ScanStage(Modifier.weight(1f)) {
                YarnLoader(width = 176.dp)
                Spacer(Modifier.height(20.dp))
                val found by animateFloatAsState(progress.found.size.toFloat(), MuseumSpring.Gentle.spec(), label = "Found")
                Text("${found.toInt()}", style = MaterialTheme.typography.displayMedium)
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(progress = { if (progress.total == 0) 0f else progress.done / progress.total.toFloat() },
                    Modifier.width(190.dp).height(6.dp).clip(androidx.compose.foundation.shape.CircleShape),
                    color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceVariant)
                Spacer(Modifier.height(22.dp))
                // The latest finds drop onto the table like a hand of polaroids.
                Row(Modifier.height(64.dp), horizontalArrangement = Arrangement.spacedBy((-12).dp)) {
                    progress.found.takeLast(5).forEachIndexed { index, media ->
                        key(media.uri) {
                            val preview by produceState<ImageBitmap?>(null, media.uri) {
                                value = withContext(Dispatchers.IO) { try { devicePreview(context, media)?.asImageBitmap() } catch (_: Exception) { null } }
                            }
                            val land = remember { androidx.compose.animation.core.Animatable(0f) }
                            LaunchedEffect(Unit) { land.animateTo(1f, MuseumSpring.Bouncy.spec()) }
                            preview?.let {
                                Image(it, null, Modifier.size(60.dp)
                                    .graphicsLayer { rotationZ = (index % 2 * 2 - 1) * 7f * land.value; scaleX = land.value; scaleY = land.value; alpha = land.value.coerceIn(0f, 1f) }
                                    .clip(MaterialTheme.shapes.small), contentScale = ContentScale.Crop)
                            }
                        }
                    }
                }
            }
            results?.isFailure == true -> ScanStage(Modifier.weight(1f)) {
                Image(painterResource(R.drawable.mimi_still), null, Modifier.size(88.dp))
                Spacer(Modifier.height(20.dp))
                FilledIconButton({ scanVersion++ }, Modifier.size(64.dp)) {
                    Icon(Whim.Add, "Try again", Modifier.graphicsLayer { rotationZ = 45f })
                }
            }
            photos.isEmpty() -> ScanStage(Modifier.weight(1f)) {
                Image(painterResource(R.drawable.mimi_purr), null, Modifier.size(120.dp))
            }
            else -> {
                Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val count by animateFloatAsState(photos.size.toFloat(), MuseumSpring.Gentle.spec(), label = "Cats found")
                    Text("${count.toInt()}", style = MaterialTheme.typography.displayMedium)
                    Image(painterResource(R.drawable.mimi_celebrate), null, Modifier.size(48.dp).padding(bottom = 6.dp))
                    if (scan != null && scan.unavailable > 0) {
                        Spacer(Modifier.weight(1f))
                        Text("−${scan.unavailable}", Modifier.padding(bottom = 10.dp),
                            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                LazyVerticalGrid(GridCells.Adaptive(105.dp), Modifier.weight(1f),
                    contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    groups.forEach { (month, memories) ->
                        if (month != null) item(key = month.toString(), span = { GridItemSpan(maxLineSpan) }) {
                            Text(month.format(DateTimeFormatter.ofPattern("MMM yyyy")), Modifier.padding(vertical = 8.dp),
                                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        items(memories, key = { it.uri.toString() }) { media ->
                            val checked = media.uri in selected
                            val touch = remember { MutableInteractionSource() }
                            val inset by animateFloatAsState(if (checked) .86f else 1f, MuseumSpring.Bouncy.spec(), label = "Pick")
                            val mark by animateFloatAsState(if (checked) 1f else 0f, MuseumSpring.Bouncy.spec(), label = "Mark")
                            val preview by produceState<ImageBitmap?>(null, media.uri) {
                                value = withContext(Dispatchers.IO) {
                                    try { devicePreview(context, media)?.asImageBitmap() } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) { null }
                                }
                            }
                            Box(Modifier.aspectRatio(1f).pressScale(touch, .94f).clip(MaterialTheme.shapes.small)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .semantics { contentDescription = media.title }
                                .toggleable(checked, touch, null, role = Role.Checkbox, onValueChange = {
                                    selected = if (it) selected + media.uri else selected - media.uri
                                })) {
                                preview?.let {
                                    Image(it, null, Modifier.matchParentSize().graphicsLayer { scaleX = inset; scaleY = inset }
                                        .clip(MaterialTheme.shapes.small), contentScale = ContentScale.Crop)
                                }
                                if (mark > .01f) SelectionMark(Modifier.align(Alignment.TopEnd).padding(6.dp)
                                    .graphicsLayer { scaleX = mark; scaleY = mark; alpha = mark.coerceIn(0f, 1f) })
                            }
                        }
                    }
                }
                val importing = if (picked.isEmpty()) photos else picked
                Button({ add(importing.map(DeviceMemory::uri)) },
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp).heightIn(min = 52.dp)) {
                    Icon(Whim.Add, null, Modifier.padding(end = 8.dp))
                    Text("${importing.size}")
                }
            }
        }
    }
}

@Composable
private fun ScanStage(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().pawPattern(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center, content = content)
}
