package app.mewseum.core.design

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot

/** A faint lattice of dots: the quiet texture behind headers, empty states and widgets. */
@Composable
internal fun Modifier.dotGrid(
    color: Color = MaterialTheme.colorScheme.onSurface.copy(alpha = .13f),
    spacing: Dp = 14.dp,
    radius: Dp = 1.1.dp,
): Modifier = drawBehind {
    val step = spacing.toPx()
    val dot = radius.toPx()
    var y = step / 2
    while (y < size.height) {
        var x = step / 2
        while (x < size.width) {
            drawCircle(color, dot, Offset(x, y))
            x += step
        }
        y += step
    }
}

/**
 * A square dot matrix that sweeps a soft ripple from the centre outwards while Mimi works.
 * It holds still when the user has turned animations off.
 */
@Composable
internal fun DotLoader(
    modifier: Modifier = Modifier,
    size: Dp = 96.dp,
    accent: Color = MaterialTheme.colorScheme.tertiary,
    ink: Color = MaterialTheme.colorScheme.onSurface,
    grid: Int = 7,
) {
    val animated = remember { ValueAnimator.areAnimatorsEnabled() }
    val phase by rememberInfiniteTransition(label = "Dot loader").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Restart), label = "Ripple",
    )
    Canvas(modifier.size(size)) {
        val cell = this.size.width / grid
        val centre = (grid - 1) / 2f
        val reach = hypot(centre, centre)
        for (row in 0 until grid) for (column in 0 until grid) {
            val distance = hypot(column - centre, row - centre) / reach
            val wave = if (animated) .5f + .5f * cos(2 * PI * (phase - distance)).toFloat() else .35f
            val core = distance < .08f
            drawCircle(
                if (core) accent else ink.copy(alpha = .12f + .78f * wave * wave),
                (if (core) .24f else .09f + .09f * wave) * cell,
                Offset((column + .5f) * cell, (row + .5f) * cell),
            )
        }
    }
}
