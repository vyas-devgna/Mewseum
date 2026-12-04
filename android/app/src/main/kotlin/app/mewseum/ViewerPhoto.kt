package app.mewseum

import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.mewseum.core.design.MuseumSpring
import coil3.ImageLoader
import coil3.asImage
import coil3.gif.AnimatedImageDecoder
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.crossfade
import me.saket.telephoto.zoomable.DoubleClickToZoomListener
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import me.saket.telephoto.zoomable.rememberZoomableState
import kotlinx.coroutines.launch

@Composable
internal fun ViewerPhoto(
    store: LibraryStore,
    memory: Memory,
    modifier: Modifier,
    active: Boolean,
    description: String,
    toggleChrome: () -> Unit,
    openInfo: () -> Unit,
    close: () -> Unit,
    makeSticker: () -> Unit,
    onDismissProgress: (Float) -> Unit,
    actions: List<CustomAccessibilityAction>,
) {
    val context = LocalContext.current
    val window = LocalActivity.current?.window
    val cached = remember(memory.hash) { store.cachedThumbnail(memory) }
    val thumbnail by produceState<Bitmap?>(cached, memory.hash) {
        if (value == null) value = store.thumbnail(memory, detail = false)
    }
    val imageLoader = remember(context.applicationContext) { viewerImageLoader(context.applicationContext) }
    val request = remember(memory.id, memory.hash, context) {
        ImageRequest.Builder(context)
            .data(store.fileFor(memory))
            .placeholder(cached?.asImage())
            .crossfade(140)
            .build()
    }
    DisposableEffect(window, thumbnail, active) {
        val original = window?.colorMode
        if (active && Build.VERSION.SDK_INT >= 34 && thumbnail?.hasGainmap() == true) {
            window?.colorMode = ActivityInfo.COLOR_MODE_HDR
        }
        onDispose { if (active && original != null) window.colorMode = original }
    }
    BoxWithConstraints(modifier) {
        val fitScale = minOf(constraints.maxWidth.toFloat() / memory.width.coerceAtLeast(1),
            constraints.maxHeight.toFloat() / memory.height.coerceAtLeast(1))
        val state = rememberZoomableState(ZoomSpec(maxZoomFactor = maxOf(2f, 4f * fitScale)))
        val zoomed = (state.zoomFraction ?: 0f) > .01f
        val scope = rememberCoroutineScope()
        val threshold = with(LocalDensity.current) { 106.dp.toPx() }
        var offset by remember { mutableFloatStateOf(0f) }
        val settle = remember { Animatable(0f) }
        val height = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val progress = (offset / (height * .65f)).coerceIn(0f, 1f)
        SideEffect { if (active) onDismissProgress(progress) }
        DisposableEffect(active) {
            onDispose { if (active) onDismissProgress(0f) }
        }
        val dragState = rememberDraggableState { delta ->
            offset += if (offset < 0f) delta * .55f else delta
        }
        ZoomableAsyncImage(
            model = request,
            contentDescription = description,
            imageLoader = imageLoader,
            state = rememberZoomableImageState(state),
            onClick = { toggleChrome() },
            onLongClick = { makeSticker() },
            onDoubleClick = DoubleClickToZoomListener { zoom, centroid ->
                if ((zoom.zoomFraction ?: 0f) > .01f) zoom.resetZoom(MuseumSpring.Default.spec())
                else zoom.zoomBy(2.5f, centroid, MuseumSpring.Default.spec())
            },
            modifier = Modifier.fillMaxSize()
                .draggable(dragState, Orientation.Vertical, enabled = active && !zoomed,
                    onDragStarted = { settle.stop() },
                    onDragStopped = { velocity ->
                        val opens = offset < -threshold || offset < -threshold * .25f && velocity < -threshold * 7f
                        val dismisses = offset > threshold || offset > threshold * .25f && velocity > threshold * 7f
                        when {
                            dismisses -> close()
                            else -> {
                                if (opens) openInfo()
                                settle.snapTo(offset)
                                settle.animateTo(0f, MuseumSpring.Default.spec(), initialVelocity = velocity) {
                                    offset = value
                                }
                            }
                        }
                    })
                .graphicsLayer {
                    translationY = offset
                    scaleX = 1f - .4f * progress
                    scaleY = scaleX
                }
                .semantics {
                    if (active) customActions = actions + listOf(
                        CustomAccessibilityAction("Zoom in") {
                            scope.launch { state.zoomBy(1.6f) }
                            true
                        },
                        CustomAccessibilityAction("Zoom out") {
                            scope.launch { state.resetZoom() }
                            true
                        },
                    )
                },
        )
    }
}

private var photoLoader: ImageLoader? = null

private fun viewerImageLoader(context: android.content.Context): ImageLoader =
    photoLoader ?: ImageLoader.Builder(context)
        .components { add(AnimatedImageDecoder.Factory()) }
        .memoryCache { MemoryCache.Builder().maxSizeBytes(24L * 1024 * 1024).build() }
        .build().also { photoLoader = it }
