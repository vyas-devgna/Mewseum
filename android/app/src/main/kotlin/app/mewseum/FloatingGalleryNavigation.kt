package app.mewseum

import android.animation.ValueAnimator
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay

private enum class MimiMotion(val frames: IntArray, val beat: LongArray, val repeats: Boolean = true) {
    Walk(intArrayOf(R.drawable.nav_mimi_walk_1, R.drawable.nav_mimi_walk_2,
        R.drawable.nav_mimi_walk_3, R.drawable.nav_mimi_walk_4), longArrayOf(90, 90, 90, 90)),
    Idle(intArrayOf(R.drawable.nav_mimi_idle_1, R.drawable.nav_mimi_idle_2, R.drawable.nav_mimi_idle_3,
        R.drawable.nav_mimi_idle_2, R.drawable.nav_mimi_idle_4), longArrayOf(2060, 80, 140, 80, 110)),
    Sleep(intArrayOf(R.drawable.nav_mimi_sleep_1, R.drawable.nav_mimi_sleep_2, R.drawable.nav_mimi_sleep_3,
        R.drawable.nav_mimi_sleep_4, R.drawable.nav_mimi_sleep_3, R.drawable.nav_mimi_sleep_2),
        longArrayOf(500, 350, 350, 500, 350, 350)),
    Wave(intArrayOf(R.drawable.nav_mimi_wave_1, R.drawable.nav_mimi_wave_2, R.drawable.nav_mimi_wave_3,
        R.drawable.nav_mimi_wave_4, R.drawable.nav_mimi_wave_2), longArrayOf(80, 100, 260, 130, 100), false),
}

@Composable
internal fun FloatingGalleryNavigation(active: GalleryTab, quiet: Boolean, select: (GalleryTab) -> Unit) {
    val tabs = remember { listOf(GalleryTab.Photos, GalleryTab.Home, GalleryTab.Cats, GalleryTab.Albums) }
    val normalText = LocalDensity.current.fontScale < 1.5f
    val index = tabs.indexOf(active).takeIf { it >= 0 } ?: tabs.lastIndex
    val position = remember { Animatable(index.toFloat()) }
    var motion by remember { mutableStateOf(false) }
    var walking by remember { mutableStateOf(false) }
    var facingLeft by remember { mutableStateOf(false) }
    var frame by remember { mutableIntStateOf(0) }
    var interaction by remember { mutableIntStateOf(0) }
    var waving by remember { mutableStateOf(false) }
    var sleeping by remember { mutableStateOf(false) }
    val animate = motion && !quiet
    val haptics = LocalHapticFeedback.current
    val lift by animateFloatAsState(if (waving && animate) 1.17f else 1f,
        spring(dampingRatio = .48f, stiffness = 250f), label = "Mimi jumps")
    LifecycleResumeEffect(Unit) {
        motion = ValueAnimator.areAnimatorsEnabled()
        onPauseOrDispose { motion = false }
    }
    LaunchedEffect(index, animate) {
        if (!animate) {
            position.snapTo(index.toFloat())
            walking = false
        } else if (position.value != index.toFloat()) {
            facingLeft = index < position.value
            walking = true
            sleeping = false
            try {
                position.animateTo(index.toFloat(), tween(320 + 70 * kotlin.math.abs(index - position.value).toInt(),
                    easing = FastOutSlowInEasing))
            } finally {
                walking = false
            }
        }
    }
    LaunchedEffect(interaction, animate) {
        if (interaction == 0 || !animate) return@LaunchedEffect
        sleeping = false
        waving = true
        try {
            delay(MimiMotion.Wave.beat.sum())
        } finally {
            waving = false
        }
    }
    LaunchedEffect(interaction, walking, waving, animate) {
        sleeping = false
        if (!walking && !waving && animate) {
            delay(20_000)
            sleeping = true
        }
    }
    val state = when {
        walking -> MimiMotion.Walk
        waving -> MimiMotion.Wave
        sleeping -> MimiMotion.Sleep
        else -> MimiMotion.Idle
    }
    LaunchedEffect(state, animate) {
        frame = 0
        if (!animate) return@LaunchedEffect
        do {
            for (i in state.frames.indices) {
                frame = i
                delay(state.beat[i])
            }
        } while (state.repeats)
    }

    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
        contentAlignment = Alignment.Center) {
        Row(Modifier.widthIn(max = 548.dp).fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            BoxWithConstraints(Modifier.weight(1f)) {
                val showTabLabels = normalText && maxWidth >= 268.dp
                val capsule = RoundedCornerShape(30.dp)
                val width = maxWidth / tabs.size
                Surface(
                    Modifier.fillMaxWidth().padding(top = 29.dp), capsule, color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 4.dp,
                ) {
                    Row(Modifier.fillMaxWidth().padding(4.dp)) {
                        tabs.forEach { tab ->
                            val isActive = active == tab
                            val tint by animateColorAsState(
                                if (isActive) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                label = "Tab icon",
                            )
                            val panel by animateColorAsState(
                                if (isActive) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent,
                                label = "Tab selection",
                            )
                            Column(
                                Modifier.weight(1f).heightIn(min = 49.dp).clip(RoundedCornerShape(24.dp))
                                    .background(panel).selectable(isActive, role = Role.Tab, onClick = { select(tab) })
                                    .padding(horizontal = 2.dp, vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                val asset = tab.artwork
                                val description = if (showTabLabels) null else tab.label
                                if (asset == null) Icon(Icons.Default.Star, description, Modifier.size(21.dp), tint = tint)
                                else Icon(painterResource(asset), description, Modifier.size(21.dp), tint = tint)
                                if (showTabLabels) Text(tab.label, color = tint, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            }
                        }
                    }
                }
                val sprite = if (!animate) R.drawable.nav_mimi_idle_1 else state.frames[frame.coerceIn(state.frames.indices)]
                Box(Modifier.offset(x = width * (position.value + .5f) - 24.dp, y = (-8).dp)
                    .size(48.dp).zIndex(1f).clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClickLabel = "Pet Mimi") {
                        interaction++
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    }, contentAlignment = Alignment.Center) {
                    Image(painterResource(sprite), "Mimi",
                        Modifier.size(41.dp, 36.dp).graphicsLayer {
                            scaleX = if (walking && facingLeft) -lift else lift
                            scaleY = lift
                            translationY = if (waving) -(lift - 1f) * size.height else 0f
                        })
                }
            }
            val searching = active == GalleryTab.Search
            Surface(shape = androidx.compose.foundation.shape.CircleShape,
                color = if (searching) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                contentColor = if (searching) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                shadowElevation = 4.dp) {
                Box(Modifier.size(56.dp).selectable(searching, role = Role.Tab, onClick = { select(GalleryTab.Search) }),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Search, GalleryTab.Search.label, Modifier.size(24.dp))
                }
            }
        }
    }
}
