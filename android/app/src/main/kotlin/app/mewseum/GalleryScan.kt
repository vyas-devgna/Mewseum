package app.mewseum

import android.Manifest.permission
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.format.Formatter
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.mewseum.core.design.ScreenHeading
import app.mewseum.core.design.SelectionMark
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal fun deviceGalleryPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(permission.READ_MEDIA_IMAGES, permission.READ_MEDIA_VIDEO,
        permission.READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> arrayOf(permission.READ_MEDIA_IMAGES, permission.READ_MEDIA_VIDEO)
    else -> arrayOf(permission.READ_EXTERNAL_STORAGE)
}

internal fun canScanDeviceGallery(context: Context): Boolean =
    deviceGalleryPermissions().any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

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
    if (Build.VERSION.SDK_INT >= 29 && media.uri.pathSegments.firstOrNull() != "picker") {
        try {
            return context.contentResolver.loadThumbnail(media.uri, Size(360, 360), null).let { image ->
                if (image.config != Bitmap.Config.HARDWARE) image
                else image.copy(Bitmap.Config.ARGB_8888, false).also { image.recycle() }
            }
        } catch (_: java.io.IOException) {
            // Some picker providers only implement opening the original.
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

private fun pickedMedia(context: Context, uri: Uri): DeviceMemory {
    val resolver = context.contentResolver
    val video = resolver.getType(uri)?.startsWith("video/") == true
    val fallback = DeviceMemory(uri, if (video) "Video" else "Photo", 0, 0, video)
    return resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
        ?.use { cursor ->
            if (cursor.moveToFirst()) {
                val name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val size = cursor.getColumnIndex(OpenableColumns.SIZE)
                fallback.copy(title = if (name >= 0) cursor.getString(name) ?: fallback.title else fallback.title,
                    bytes = if (size >= 0) cursor.getLong(size).coerceAtLeast(0) else 0)
            } else fallback
        } ?: fallback
}

private data class CatScan(val matches: List<DeviceMemory>, val unavailable: Int)

private suspend fun findCats(context: Context, picked: List<Uri>): CatScan = withContext(Dispatchers.IO) {
    var unavailable = 0
    val candidates = if (picked.isNotEmpty()) picked.distinct().mapNotNull { uri ->
        currentCoroutineContext().ensureActive()
        try {
            pickedMedia(context, uri).takeIf { it.bytes <= if (it.video) VIDEO_BYTES else PHOTO_BYTES }
                .also { if (it == null) unavailable++ }
        } catch (_: RuntimeException) {
            unavailable++
            null
        }
    } else buildList {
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
internal fun GalleryScan(
    modifier: Modifier, cloudSelection: List<Uri>, back: () -> Unit, requestAccess: () -> Unit,
    choosePhotos: () -> Unit, add: (List<Uri>) -> Unit,
) {
    val context = LocalContext.current
    var scanVersion by remember { mutableIntStateOf(0) }
    var foreground by remember { mutableStateOf(false) }
    var canScan by remember { mutableStateOf(canScanDeviceGallery(context)) }
    val pickedSource = cloudSelection.isNotEmpty()
    var selected by remember(cloudSelection) { mutableStateOf(setOf<Uri>()) }
    LifecycleResumeEffect(Unit) {
        canScan = canScanDeviceGallery(context)
        foreground = true
        scanVersion++
        onPauseOrDispose { foreground = false }
    }
    val results by produceState<Result<CatScan>?>(null, scanVersion, canScan, foreground, cloudSelection) {
        value = null
        if (!foreground || (!canScan && !pickedSource)) return@produceState
        try {
            value = Result.success(findCats(context, cloudSelection))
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
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        ScreenHeading(if (pickedSource) "Cats in your selection" else "Find cats in your gallery",
            Modifier.padding(horizontal = 16.dp))
        when {
            !canScan && !pickedSource -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Choose which photos Mewseum can look through.")
                Button(requestAccess) { Text("Choose phone gallery access") }
                TextButton(choosePhotos) { Text("Choose from Google Photos") }
            }
            results == null -> Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Mimi’s looking for your cats")
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            results?.isFailure == true -> EmptyLibrary("Couldn’t look through these photos",
                "Try again, or choose the photos yourself.") { Button({ scanVersion++ }) { Text("Try again") } }
            photos.isEmpty() -> EmptyLibrary(
                if (scan != null && scan.unavailable > 0) "No matches in the photos Mimi could open" else "No cats spotted yet",
                if (pickedSource) "If a photo is backed up, check your connection and try again."
                else "Choose more photos or change which ones Mimi can look through.",
            ) {
                if (pickedSource) OutlinedButton({ scanVersion++ }) { Text("Try again") }
                else OutlinedButton(requestAccess) { Text("Change photo access") }
                TextButton(choosePhotos) { Text("Choose more photos") }
            }
            else -> {
                Text("Mewseum copies what you choose into your museum.", Modifier.padding(horizontal = 16.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (scan != null && scan.unavailable > 0) {
                    Text("${scan.unavailable} items couldn’t be opened or were too large.",
                        Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
                }
                LazyVerticalGrid(GridCells.Adaptive(105.dp), Modifier.weight(1f),
                    contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    groups.forEach { (month, memories) ->
                        if (month != null) item(key = month.toString(), span = { GridItemSpan(maxLineSpan) }) {
                            Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy")), Modifier.padding(vertical = 8.dp),
                                style = MaterialTheme.typography.titleMedium)
                        }
                        items(memories, key = { it.uri.toString() }) { media ->
                            val checked = media.uri in selected
                            val preview by produceState<ImageBitmap?>(null, media.uri) {
                                value = withContext(Dispatchers.IO) {
                                    try { devicePreview(context, media)?.asImageBitmap() } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) { null }
                                }
                            }
                            Box(Modifier.aspectRatio(1f).clip(MaterialTheme.shapes.small)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .semantics { contentDescription = media.title }
                                .toggleable(checked, role = Role.Checkbox, onValueChange = {
                                    selected = if (it) selected + media.uri else selected - media.uri
                                })) {
                                preview?.let { Image(it, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
                                if (checked) SelectionMark(Modifier.align(Alignment.TopEnd).padding(6.dp))
                            }
                        }
                    }
                }
                val importing = if (picked.isEmpty()) photos else picked
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val storage = Formatter.formatShortFileSize(context, importing.sumOf(DeviceMemory::bytes))
                    if (importing.all { it.bytes > 0 }) {
                        Text("About $storage of space on this phone.", style = MaterialTheme.typography.bodySmall)
                    }
                    Button({ add(importing.map(DeviceMemory::uri)) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(if (picked.isEmpty()) "Add all" else "Add selected")
                    }
                    TextButton(if (pickedSource) choosePhotos else requestAccess, Modifier.align(Alignment.CenterHorizontally)) {
                        Text(if (pickedSource) "Choose more photos" else "Change photo access")
                    }
                }
            }
        }
    }
}
