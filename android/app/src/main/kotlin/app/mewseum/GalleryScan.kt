package app.mewseum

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
import app.mewseum.core.design.dotGrid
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

private fun devicePreview(context: Context, media: DeviceMemory): Bitmap? {
    if (Build.VERSION.SDK_INT >= 29) {
        try {
            return context.contentResolver.loadThumbnail(media.uri, Size(360, 360), null).let { image ->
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
            decoder.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 360, 360)
        } finally { decoder.release() }
    }
    return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, media.uri)) { decoder, info, _ ->
        val scale = minOf(1f, 360f / maxOf(info.size.width, info.size.height))
        decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1),
            (info.size.height * scale).toInt().coerceAtLeast(1))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
}

private data class CatScan(val matches: List<DeviceMemory>, val unavailable: Int)

private suspend fun findCats(context: Context): CatScan = withContext(Dispatchers.IO) {
    var unavailable = 0
    val candidates = buildList {
        for (video in listOf(false, true)) {
            try { addAll(deviceMedia(context, video)) } catch (_: SecurityException) { continue }
        }
    }
    if (candidates.isEmpty()) return@withContext CatScan(emptyList(), unavailable)
    val matches = PetDetector(context).use { detector ->
        candidates.filter { media ->
            currentCoroutineContext().ensureActive()
            val preview = try {
                devicePreview(context, media)
            } catch (_: java.io.IOException) {
                null
            } catch (_: RuntimeException) {
                null
            }
            if (preview == null) {
                unavailable++
                false
            } else try {
                detector.boxes(preview).isNotEmpty()
            } finally { preview.recycle() }
        }.sortedByDescending(DeviceMemory::date)
    }
    CatScan(matches, unavailable)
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
    val results by produceState<Result<CatScan>?>(null, scanVersion, canScan, foreground) {
        value = null
        if (!foreground || !canScan) return@produceState
        try {
            value = Result.success(findCats(context))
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
        IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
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
                ) { Icon(Icons.Default.Lock, "Allow all photos", Modifier.size(30.dp)) }
            }
            results == null -> ScanStage(Modifier.weight(1f)) {
                DotLoader(size = 132.dp)
                Spacer(Modifier.height(22.dp))
                Image(painterResource(R.drawable.mimi_sunbeam), null, Modifier.size(64.dp))
            }
            results?.isFailure == true -> ScanStage(Modifier.weight(1f)) {
                Image(painterResource(R.drawable.mimi_still), null, Modifier.size(88.dp))
                Spacer(Modifier.height(20.dp))
                FilledIconButton({ scanVersion++ }, Modifier.size(64.dp)) {
                    Icon(Icons.Default.Add, "Try again", Modifier.graphicsLayer { rotationZ = 45f })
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
                    Icon(Icons.Default.Add, null, Modifier.padding(end = 8.dp))
                    Text("${importing.size}")
                }
            }
        }
    }
}

@Composable
private fun ScanStage(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().dotGrid(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center, content = content)
}
