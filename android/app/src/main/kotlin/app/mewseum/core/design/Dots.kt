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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import kotlin.math.sin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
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
 * A quiet wallpaper of tiny paw prints on a staggered grid, tilted the way a cat would walk across the page.
 * It sits at a whisper of opacity so photos and text always win.
 */
@Composable
internal fun Modifier.pawPattern(
    color: Color = MaterialTheme.colorScheme.primary.copy(alpha = .08f),
    spacing: Dp = 60.dp,
    paw: Dp = 16.dp,
): Modifier = drawBehind {
    val step = spacing.toPx()
    val width = paw.toPx()
    var row = 0
    var y = step * .5f
    while (y < size.height + step) {
        var x = if (row % 2 == 0) step * .5f else step
        var column = 0
        while (x < size.width + step) {
            // Paw prints and little blossoms take turns, so the lattice never reads as a grid of identical stamps.
            if ((row + column) % 2 == 0) drawPaw(color, Offset(x, y), width, if (row % 4 < 2) -16f else 14f)
            else drawBlossom(color, Offset(x, y), width * .8f, row * 17f)
            x += step
            column++
        }
        y += step * .62f
        row++
    }
}

private fun DrawScope.drawPaw(color: Color, centre: Offset, width: Float, turn: Float) {
    rotate(turn, centre) {
        val paw = Path().apply {
            // The pad is a soft rounded triangle, wider at the heel.
            addOval(Rect(Offset(centre.x - width * .32f, centre.y - width * .02f), Size(width * .64f, width * .5f)))
            listOf(-.37f to -.18f, -.13f to -.4f, .13f to -.4f, .37f to -.18f).forEach { (dx, dy) ->
                addOval(Rect(Offset(centre.x + dx * width - width * .085f, centre.y + dy * width - width * .12f), Size(width * .17f, width * .25f)))
            }
        }
        drawPath(paw, color)
    }
}

private fun DrawScope.drawBlossom(color: Color, centre: Offset, width: Float, turn: Float) {
    rotate(turn, centre) {
        val flower = Path().apply {
            for (petal in 0 until 5) {
                val angle = petal * 2 * PI / 5
                val middle = Offset(centre.x + (cos(angle) * width * .2f).toFloat(), centre.y + (sin(angle) * width * .2f).toFloat())
                addOval(Rect(middle, width * .16f))
            }
        }
        drawPath(flower, color)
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
