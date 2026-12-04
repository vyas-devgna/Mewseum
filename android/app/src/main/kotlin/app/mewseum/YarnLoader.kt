package app.mewseum

import android.animation.ValueAnimator
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Mimi batting a ball of yarn around: sit, crouch, swat it away, chase it, tackle it, roll over with it, hug it.
 * It stands in for a spinner wherever the app is working, so waiting always has someone to watch.
 */
private val yarnBeats = longArrayOf(520, 260, 230, 380, 260, 300, 620, 520)

@Composable
internal fun YarnLoader(modifier: Modifier = Modifier, width: Dp = 164.dp) {
    val sheet = ImageBitmap.imageResource(R.drawable.mimi_yarn)
    var step by remember { mutableIntStateOf(7) }
    LaunchedEffect(Unit) {
        // With animations off she simply hugs the yarn.
        if (!ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
        step = 0
        while (true) {
            delay(yarnBeats[step])
            step = (step + 1) % yarnBeats.size
        }
    }
    val cellWidth = sheet.width / 4
    val cellHeight = sheet.height / 2
    Canvas(modifier.size(width, width * cellHeight / cellWidth)) {
        drawImage(
            sheet,
            srcOffset = IntOffset(step % 4 * cellWidth, step / 4 * cellHeight),
            srcSize = IntSize(cellWidth, cellHeight),
            dstSize = IntSize(size.width.toInt(), size.height.toInt()),
            filterQuality = FilterQuality.High,
        )
    }
}
