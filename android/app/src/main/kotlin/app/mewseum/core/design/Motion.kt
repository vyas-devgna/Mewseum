package app.mewseum.core.design

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/** Shrinks a control while a finger rests on it and springs back on release. */
@Composable
internal fun Modifier.pressScale(source: InteractionSource, pressed: Float = .94f, settled: Float = 1f): Modifier {
    val down by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) pressed * settled else settled,
        if (down) MuseumSpring.Snappy.spec() else MuseumSpring.Bouncy.spec(), label = "press")
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** Fades a freshly decoded picture in so thumbnails develop instead of popping. */
@Composable
internal fun Modifier.develop(key: Any?): Modifier {
    val alpha = remember(key) { Animatable(0f) }
    LaunchedEffect(alpha) { alpha.animateTo(1f, tween(280)) }
    return graphicsLayer { this.alpha = alpha.value }
}
