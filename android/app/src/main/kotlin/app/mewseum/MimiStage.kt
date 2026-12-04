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
import kotlinx.coroutines.launch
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

/** The ledge a dropped Mimi falls onto: a card, or the tab bar, plus the top-left y where her box comes to rest. */
private class Landing(val perch: Pair<Any, Rect>?, val rail: Rect?, val y: Float)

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
        // Where she comes to rest if let go at this spot: the nearest ledge beneath her feet, whether that is a card
        // she hovers over or the tab bar. Nothing below her means the bottom of the screen.
        fun landingFor(at: Offset): Landing {
            val center = at.x + windowOrigin.x + petWidth / 2
            val feet = at.y + windowOrigin.y + petHeight
            val reach = feet - petHeight * .45f
            val ledge = placement.perches.entries.filter { (_, rect) -> center in rect.left..rect.right && rect.top >= reach }
                .minByOrNull { (_, rect) -> rect.top }?.toPair()
            val bar = placement.rail?.takeIf { onRail && center in it.left..it.right && it.top >= reach }
            val onBar = bar != null && (ledge == null || bar.top <= ledge.second.top)
            val surface = when {
                onBar -> bar!!.top
                ledge != null -> ledge.second.top + paws
                else -> windowOrigin.y + height
            }
            return Landing(if (onBar) null else ledge, if (onBar) bar else null,
                (surface - windowOrigin.y - petHeight).coerceIn(0f, yMax))
        }
        val scope = rememberCoroutineScope()
        var falling by remember { mutableStateOf(false) }
        val gravity = with(density) { 3400.dp.toPx() }
        val terminal = with(density) { 2200.dp.toPx() }
        var hover by remember { mutableStateOf<Any?>(null) }
        val ready = placement.parked != null || onRail && placement.rail != null
        if (ready && width > 0 && height > 0) {
            val focusRing = if (focused) Modifier.border(2.dp, MaterialTheme.colorScheme.primary,
                RoundedCornerShape(22.dp)) else Modifier
            val drag = Modifier.pointerInput(rtl, width, height, onRail, animate) {
                fun finish() {
                    val at = held ?: return
                    if (falling) return
                    val landing = landingFor(at)
                    val center = at.x + windowOrigin.x + petWidth / 2
                    val fell = animate && landing.y - at.y >= 6f
                    fun settle() {
                        val rail = landing.rail
                        if (animate && rail != null) {
                            val ratio = ((center - rail.left) / rail.width).let { if (rtl) 1f - it else it }
                            placement.parked = null
                            motion.dropAt(ratio * tabs.size - .5f, fell)
                        } else {
                            val perch = landing.perch
                            val along = perch?.second?.let { ((center - it.left) / it.width).coerceIn(.08f, .92f) } ?: .5f
                            placement.lastSeen = null
                            placement.parked = MimiPark(perch?.first, along, Offset(at.x / xMax, landing.y / yMax))
                            motion.drop(fell)
                            if (perch != null) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                        }
                        held = null
                        hover = null
                    }
                    // Let go high above a ledge and she drops under gravity, then lands on it. With motion off she just appears.
                    if (!fell) settle()
                    else scope.launch {
                        falling = true
                        try {
                            var y = at.y
                            var speed = 0f
                            var last = withFrameNanos { it }
                            while (y < landing.y) {
                                val now = withFrameNanos { it }
                                val step = ((now - last) / 1e9f).coerceAtMost(.032f)
                                last = now
                                speed = (speed + gravity * step).coerceAtMost(terminal)
                                y = minOf(landing.y, y + speed * step)
                                held = Offset(at.x, y)
                            }
                            settle()
                        } finally { falling = false }
                    }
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
                        val over = held?.let(::landingFor)?.perch?.first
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
            }.size(56.dp, 52.dp).zIndex(1f).then(if (falling) Modifier else drag).then(focusRing).onFocusChanged { focused = it.isFocused }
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
