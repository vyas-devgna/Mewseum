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

internal data class DeviceMemory(val uri: Uri, val title: String, val bytes: Long, val date: Long, val video: Boolean)

internal fun deviceMedia(context: Context, video: Boolean): List<DeviceMemory> {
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

internal fun devicePreview(context: Context, media: DeviceMemory, side: Int = 360): Bitmap? {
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
private const val CAT_MARGIN = 0f

/** CLIP finds it this much more dog than cat: not a cat, whatever the detector said. */
private const val DOG_VETO = .01f

/** A dog box counts as a cat only if CLIP finds it clearly more cat than dog. */
private const val DOG_TO_CAT = .04f

/**
 * The quick detector decides when it is sure. Everything it rejects gets a second look from CLIP, which reads the whole
 * scene and so catches dark, small or half-hidden cats the detector walks past.
 */
internal fun catSeen(detector: PetDetector, sense: CatSense?, frame: Bitmap, name: String): Boolean {
    val ssd = detector.boxes(frame, .05f).maxOfOrNull { it.first } ?: 0f
    val cat = ssd >= .32f || detector.seesCat(frame)
    // CLIP settles cat against dog both ways: the detector mixes them up, so a clear dog is never let in as a cat.
    val reading = sense?.read(frame)
    if (cat && (reading == null || reading.overDog >= -DOG_VETO)) {
        Log.i("MewseumScan", "cat  detector=$ssd overDog=${reading?.overDog} $name")
        return true
    }
    if (reading != null && reading.overDog < -DOG_VETO) {
        Log.i("MewseumScan", "none detector=$ssd overDog=${reading.overDog} (dog) $name")
        return false
    }
    // The detector often calls a cat a dog; a confident dog box is a cat if CLIP finds it more cat than dog.
    val dog = detector.boxes(frame, .5f, 18f).isNotEmpty()
    if (reading == null) return false
    val yes = reading.margin >= CAT_MARGIN || (dog && reading.overDog >= DOG_TO_CAT)
    Log.i("MewseumScan", "${if (yes) "cat " else "none"} detector=$ssd dog=$dog clip=${reading.margin} overDog=${reading.overDog} $name")
    return yes
}

/**
 * Shows the background search while it works. Every cat it finds is already in the museum, so leaving this screen
 * does not stop it and nothing needs confirming.
 */
@Composable
internal fun GalleryScan(modifier: Modifier, back: () -> Unit, requestAccess: () -> Unit) {
    val context = LocalContext.current
    var canScan by remember { mutableStateOf(canScanDeviceGallery(context)) }
    var asked by rememberSaveable { mutableStateOf(false) }
    var attempts by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        canScan = canScanDeviceGallery(context)
        attempts++
        if (canScan) CatDiscovery.start(context)
        onPauseOrDispose { }
    }
    // Ask for the whole library the moment this screen opens instead of waiting for a button press.
    LaunchedEffect(canScan) {
        if (!canScan && !asked) {
            asked = true
            requestAccess()
        }
    }
    val progress by CatDiscovery.state.collectAsState()
    Column(modifier) {
        IconButton(onClick = back) { Icon(Whim.Back, "Back") }
        if (!canScan) ScanStage(Modifier.weight(1f)) {
            Image(painterResource(R.drawable.mimi_still), null, Modifier.size(88.dp))
            Spacer(Modifier.height(20.dp))
            val touch = remember { MutableInteractionSource() }
            FilledIconButton(
                onClick = {
                    // After two refusals Android stops asking, so fall through to the app's settings page.
                    if (asked && attempts > 1) {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)))
                    } else requestAccess()
                },
                Modifier.size(72.dp).pressScale(touch, .9f), interactionSource = touch,
            ) { Icon(Whim.Lock, "Allow all photos", Modifier.size(30.dp)) }
        } else ScanStage(Modifier.weight(1f)) {
            if (progress.running) YarnLoader(width = 176.dp)
            else Image(painterResource(R.drawable.mimi_celebrate), null, Modifier.size(120.dp))
            Spacer(Modifier.height(20.dp))
            val count by animateFloatAsState(progress.count.toFloat(), MuseumSpring.Gentle.spec(), label = "Added")
            Text("${count.toInt()}", style = MaterialTheme.typography.displayMedium)
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(
                progress = { if (progress.total == 0) (if (progress.running) 0f else 1f) else progress.done / progress.total.toFloat() },
                Modifier.width(190.dp).height(6.dp).clip(androidx.compose.foundation.shape.CircleShape),
                color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceVariant)
            Spacer(Modifier.height(22.dp))
            // The latest finds drop onto the table like a hand of polaroids as they join the museum.
            Row(Modifier.height(64.dp), horizontalArrangement = Arrangement.spacedBy((-12).dp)) {
                progress.added.takeLast(5).forEachIndexed { index, media ->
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
            Spacer(Modifier.height(28.dp))
            FilledIconButton(back, Modifier.size(64.dp)) { Icon(Whim.Check, "Keep searching in the background") }
        }
    }
}

@Composable
private fun ScanStage(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().pawPattern(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center, content = content)
}
