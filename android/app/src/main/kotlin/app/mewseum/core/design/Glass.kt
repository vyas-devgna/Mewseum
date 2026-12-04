package app.mewseum.core.design

import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import androidx.compose.foundation.background

@Composable
internal fun Modifier.frostedSurface(shape: Shape, state: HazeState?): Modifier {
    val surface = MaterialTheme.colorScheme.surface
    val rimOpacity = if (surface.luminance() > .4f) .58f else .20f
    val style = remember(surface) {
        HazeBlurStyle {
            backgroundColor(surface)
            blurRadius(22.dp)
            noiseFactor(.03f)
            colorEffects(listOf(HazeColorEffect.tint(surface.copy(alpha = .74f))))
            fallbackColorEffect(HazeColorEffect.tint(surface.copy(alpha = .94f)))
        }
    }
    val rim = remember(rimOpacity) {
        Brush.verticalGradient(listOf(Color.White.copy(alpha = rimOpacity), Color.White.copy(alpha = .06f),
            Color.Black.copy(alpha = .09f)))
    }
    return shadow(5.dp, shape, clip = false).clip(shape)
        .then(if (state == null) Modifier.background(surface) else Modifier.hazeBlur(HazeInput.Sources(state), style))
        .border(1.dp, rim, shape)
}
