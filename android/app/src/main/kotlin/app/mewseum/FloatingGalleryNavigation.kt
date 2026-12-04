package app.mewseum

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import app.mewseum.core.design.MuseumSpring
import app.mewseum.core.design.pressScale
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.mewseum.core.design.SmoothCornerShape
import app.mewseum.core.design.frostedSurface
import dev.chrisbanes.haze.HazeState

@Composable
internal fun FloatingGalleryNavigation(
    active: GalleryTab,
    quiet: Boolean,
    modifier: Modifier = Modifier,
    background: HazeState? = null,
    showMimi: Boolean = true,
    placement: MimiPlacement = remember { MimiPlacement() },
    select: (GalleryTab) -> Unit,
) {
    val tabs = remember { listOf(GalleryTab.Photos, GalleryTab.Home, GalleryTab.Cats, GalleryTab.Albums) }
    val density = LocalDensity.current
    val normalText = density.fontScale < 1.5f
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val mimi = placement.motion
    val haptics = LocalHapticFeedback.current
    var motionEnabled by remember { mutableStateOf(false) }
    val animate = showMimi && motionEnabled && !quiet
    LifecycleResumeEffect(Unit) {
        motionEnabled = ValueAnimator.areAnimatorsEnabled()
        onPauseOrDispose { motionEnabled = false }
    }

    Box(modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        contentAlignment = Alignment.Center) {
        Row(Modifier.widthIn(max = 548.dp).fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            BoxWithConstraints(Modifier.weight(1f)) {
                val showTabLabels = normalText && maxWidth >= 252.dp * density.fontScale.coerceAtLeast(1f)
                val capsule = SmoothCornerShape(28.dp)
                val width = maxWidth / tabs.size
                val tabWidth = with(density) { width.toPx() }.coerceAtLeast(1f)
                val glassTop = if (showMimi) 52.dp else 0.dp
                val follow = if (!animate) Modifier else Modifier.pointerInput(rtl, tabWidth) {
                    fun slotAt(x: Float): Float = (if (rtl) size.width - x else x) / tabWidth - .5f
                    detectHorizontalDragGestures(
                        onDragStart = { placement.chase(slotAt(it.x)) },
                        onDragEnd = mimi::finishChase,
                        onDragCancel = mimi::finishChase,
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            placement.chase(slotAt(change.position.x))
                        },
                    )
                }
                Box(Modifier.fillMaxWidth().padding(top = glassTop).onGloballyPositioned {
                    placement.rail = it.boundsInRoot()
                }.frostedSurface(capsule, background).then(follow)) {
                    // One selection pill slides between tabs instead of each tab fading on its own.
                    val activeIndex = tabs.indexOf(active)
                    val pill by animateFloatAsState(activeIndex.coerceAtLeast(0).toFloat(),
                        MuseumSpring.Bouncy.spec(), label = "Tab pill")
                    val pillAlpha by animateFloatAsState(if (activeIndex >= 0) 1f else 0f, label = "Tab pill alpha")
                    val slot = width - 8.dp / tabs.size
                    Box(Modifier.matchParentSize().padding(4.dp)) {
                        Box(Modifier.offset { IntOffset((slot.toPx() * pill).roundToInt(), 0) }.width(slot).fillMaxHeight()
                            .graphicsLayer { alpha = pillAlpha }.clip(RoundedCornerShape(24.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer))
                    }
                    Row(Modifier.fillMaxWidth().padding(4.dp)) {
                        tabs.forEach { tab ->
                            val isActive = active == tab
                            val tint by animateColorAsState(
                                if (isActive) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                label = "Tab icon",
                            )
                            val pop by animateFloatAsState(if (isActive) 1.14f else 1f, MuseumSpring.Bouncy.spec(), label = "Tab pop")
                            val touch = remember { MutableInteractionSource() }
                            Column(
                                Modifier.weight(1f).heightIn(min = 49.dp).clip(RoundedCornerShape(24.dp))
                                    .selectable(isActive, touch, indication = null, role = Role.Tab, onClick = {
                                        if (!isActive) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                        select(tab)
                                    })
                                    .pressScale(touch, .9f)
                                    .padding(horizontal = 2.dp, vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                val asset = tab.artwork
                                val icon = Modifier.size(22.dp).graphicsLayer {
                                    val land = isActive && showMimi && mimi.frame.pose == MimiPose.Land
                                    scaleX = pop * (if (land) 1.08f else 1f)
                                    scaleY = pop * (if (land) .9f else 1f)
                                }
                                if (asset == null) Icon(Icons.Default.Star, tab.label, icon, tint = tint)
                                else Icon(painterResource(asset), tab.label, icon, tint = tint)
                                // Icons carry the bar; only the current place is named.
                                AnimatedVisibility(showTabLabels && isActive,
                                    enter = expandVertically(MuseumSpring.Snappy.spec()) + fadeIn(),
                                    exit = shrinkVertically(MuseumSpring.Snappy.spec()) + fadeOut()) {
                                    Text(tab.label, color = tint, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                                        modifier = Modifier.clearAndSetSemantics {})
                                }
                            }
                        }
                    }
                }
            }
            val searching = active == GalleryTab.Search
            val searchShape = androidx.compose.foundation.shape.CircleShape
            Surface(modifier = Modifier.frostedSurface(searchShape, background), shape = searchShape,
                color = if (searching) MaterialTheme.colorScheme.primaryContainer.copy(alpha = .75f)
                    else androidx.compose.ui.graphics.Color.Transparent,
                contentColor = if (searching) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface) {
                Box(Modifier.size(56.dp).selectable(searching, role = Role.Tab, onClick = { select(GalleryTab.Search) }),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Search, GalleryTab.Search.label, Modifier.size(24.dp))
                }
            }
        }
    }
}
