package app.mewseum

import android.animation.ValueAnimator
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.toSize
import androidx.compose.foundation.background
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.roundToInt

/** Where Mimi rests off the tab bar: on top of a registered component, or at a free stage position. */
internal data class MimiPark(val perch: Any?, val along: Float, val free: Offset)

internal class MimiPlacement {
    val motion = MimiMotion(0, 3)
    var rail by mutableStateOf<Rect?>(null)
    var parked by mutableStateOf<MimiPark?>(null)
    /** Root-space bounds of every on-screen component Mimi can sit on. */
    val perches = mutableStateMapOf<Any, Rect>()
    internal var lastSeen: Offset? = null

    fun chase(slot: Float) {
        parked = null
        motion.chase(slot)
    }
}

internal val LocalMimiPlacement = staticCompositionLocalOf<MimiPlacement?> { null }

/** Lets Mimi be dropped onto this component; she rides along with it while it scrolls. */
@Composable
internal fun Modifier.mimiPerch(key: Any): Modifier {
    val placement = LocalMimiPlacement.current ?: return this
    DisposableEffect(placement, key) { onDispose { placement.perches.remove(key) } }
    return onGloballyPositioned { layout ->
        // Unclipped bounds keep her on the same spot of a card that is sliding off screen.
        val bounds = Rect(layout.positionInRoot(), layout.size.toSize())
        if (layout.isAttached && bounds.width > 1f && bounds.height > 1f) {
            if (placement.perches[key] != bounds) placement.perches[key] = bounds
        } else placement.perches.remove(key)
    }
}

@Composable
internal fun MimiStage(
    placement: MimiPlacement,
    active: GalleryTab,
    onRail: Boolean,
    quiet: Boolean,
    searching: Boolean,
    carrying: Boolean,
    cue: MimiClip?,
    cuePlayed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tabs = remember { listOf(GalleryTab.Photos, GalleryTab.Home, GalleryTab.Cats, GalleryTab.Albums) }
    val index = tabs.indexOf(active).takeIf { it >= 0 } ?: tabs.lastIndex
    val motion = placement.motion
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val haptics = LocalHapticFeedback.current
    var animate by remember { mutableStateOf(false) }
    var windowOrigin by remember { mutableStateOf(Offset.Zero) }
    var held by remember { mutableStateOf<Offset?>(null) }
    var focused by remember { mutableStateOf(false) }
    LifecycleResumeEffect(quiet) {
        animate = !quiet && ValueAnimator.areAnimatorsEnabled()
        onPauseOrDispose { animate = false }
    }
    SideEffect {
        if (animate) {
            motion.select(index)
            motion.lookForSearch(searching)
            motion.carry(carrying)
        } else motion.still(index)
    }
    LaunchedEffect(cue, animate) {
        if (cue != null) {
            if (animate) motion.play(cue)
            cuePlayed()
        }
    }
    LaunchedEffect(animate) {
        if (!animate) return@LaunchedEffect
        motion.resume()
        val hour = LocalTime.now().hour
        val night = hour >= 23 || hour < 6
        while (true) {
            val millis = withFrameNanos { it / 1_000_000 }
            val delay = motion.tick(millis, night)
            if (delay > 0) withTimeoutOrNull(delay) { motion.wake.receive() }
        }
    }
    BoxWithConstraints(modifier.onGloballyPositioned { windowOrigin = it.positionInRoot() }) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val density = androidx.compose.ui.platform.LocalDensity.current
        val petWidth = with(density) { 56.dp.toPx() }
        val petHeight = with(density) { 52.dp.toPx() }
        val xMax = (width - petWidth).coerceAtLeast(1f)
        val yMax = (height - petHeight).coerceAtLeast(1f)
        fun anchored(): Offset? {
            val rail = placement.rail?.takeIf { onRail } ?: return null
            val slot = motion.frame.position
            val ratio = ((slot + .5f) / tabs.size).let { if (rtl) 1f - it else it }
            return Offset(rail.left - windowOrigin.x + rail.width * ratio - petWidth / 2,
                (rail.top - windowOrigin.y - petHeight).coerceIn(0f, yMax))
        }
        // Her paws overlap the perch edge slightly so she reads as sitting on it, not hovering.
        val paws = with(density) { 5.dp.toPx() }
        fun perched(park: MimiPark): Offset? {
            val rect = park.perch?.let(placement.perches::get) ?: return null
            return Offset(rect.left - windowOrigin.x + rect.width * park.along - petWidth / 2,
                rect.top - windowOrigin.y - petHeight + paws)
        }
        fun position(): Offset? {
            held?.let { return it }
            val park = placement.parked ?: return anchored()
            // A perch that scrolled away or closed leaves her where she was last seen.
            val at = perched(park) ?: placement.lastSeen ?: Offset(park.free.x * xMax, park.free.y * yMax)
            placement.lastSeen = at
            return at
        }
        fun perchUnder(at: Offset): Pair<Any, Rect>? {
            val center = at.x + windowOrigin.x + petWidth / 2
            val feet = at.y + windowOrigin.y + petHeight
            return placement.perches.entries.filter { (_, rect) ->
                center in rect.left..rect.right && feet in rect.top - petHeight * .45f..rect.top + petHeight * .75f
            }.minByOrNull { (_, rect) -> abs(feet - rect.top) }?.toPair()
        }
        var hover by remember { mutableStateOf<Any?>(null) }
        val ready = placement.parked != null || onRail && placement.rail != null
        if (ready && width > 0 && height > 0) {
            val focusRing = if (focused) Modifier.border(2.dp, MaterialTheme.colorScheme.primary,
                RoundedCornerShape(22.dp)) else Modifier
            val drag = Modifier.pointerInput(rtl, width, height, onRail, animate) {
                fun finish() {
                    val at = held ?: return
                    val rail = placement.rail?.takeIf { onRail }
                    val center = at.x + windowOrigin.x + petWidth / 2
                    val feet = at.y + windowOrigin.y + petHeight
                    val perch = perchUnder(at)
                    if (animate && rail != null && center in rail.left..rail.right && abs(feet - rail.top) <= petHeight * .7f) {
                        val ratio = ((center - rail.left) / rail.width).let { if (rtl) 1f - it else it }
                        placement.parked = null
                        motion.dropAt(ratio * tabs.size - .5f)
                    } else {
                        val along = perch?.second?.let { ((center - it.left) / it.width).coerceIn(.08f, .92f) } ?: .5f
                        placement.lastSeen = null
                        placement.parked = MimiPark(perch?.first, along, Offset(at.x / xMax, at.y / yMax))
                        motion.drop()
                        if (perch != null) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    }
                    held = null
                    hover = null
                }
                detectDragGesturesAfterLongPress(
                    onDragStart = {
                        held = position()
                        if (animate) motion.pickUp()
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                    onDragEnd = { finish() },
                    onDragCancel = { finish() },
                    onDrag = { change, delta ->
                        change.consume()
                        held = held?.let { at ->
                            Offset((at.x + delta.x).coerceIn(0f, xMax), (at.y + delta.y).coerceIn(0f, yMax))
                        }
                        val over = held?.let(::perchUnder)?.first
                        if (over != hover) {
                            hover = over
                            if (over != null) haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                        }
                    },
                )
            }
            // A soft ledge glows on the component she will land on.
            hover?.let(placement.perches::get)?.let { rect ->
                Box(Modifier.absoluteOffset {
                    IntOffset((rect.left - windowOrigin.x).roundToInt(), (rect.top - windowOrigin.y).roundToInt() - 2.dp.roundToPx())
                }.size(with(density) { rect.width.toDp() }, 4.dp)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = .55f), RoundedCornerShape(2.dp)))
            }
            Box(Modifier.absoluteOffset {
                val at = position() ?: Offset.Zero
                val lift = if (held != null) 0 else motion.frame.lift.dp.roundToPx()
                IntOffset(at.x.roundToInt(), at.y.roundToInt() - lift)
            }.size(56.dp, 52.dp).zIndex(1f).then(drag).then(focusRing).onFocusChanged { focused = it.isFocused }
                .semantics { contentDescription = "Mimi" }
                .combinedClickable(interactionSource = null, indication = null, role = Role.Button, onClickLabel = "Pet Mimi",
                    onClick = {
                        if (animate) motion.play(MimiClip.Purr)
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                    },
                    onDoubleClick = { if (animate) motion.play(MimiClip.Pounce) })) {
                MimiAtlas({ motion.frame }, rtl, Modifier.fillMaxSize())
            }
        }
    }
}
