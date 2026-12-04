package app.mewseum

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

internal enum class MimiPose {
    Sit, Blink, Tail, LookRight, LookLeft, Alert,
    Walk1, Walk2, Walk3, Walk4, Skid, Scratch,
    Run1, Run2, Run3, Run4, Jump, Land,
    Groom1, Groom2, Yawn1, Yawn2, Sleep1, Sleep2,
    Purr, Crouch, Pounce, Dangle, Wake, Parcel,
}

@Composable
internal fun MimiAtlas(frame: () -> MimiFrame, rtl: Boolean, modifier: Modifier = Modifier) {
    val atlas = ImageBitmap.imageResource(R.drawable.mimi_atlas)
    Canvas(modifier) {
        val cel = frame()
        val cell = 128
        val side = size.minDimension.toInt()
        if (side <= 0) return@Canvas
        val left = (size.width.toInt() - side) / 2
        val top = size.height.toInt() - side
        val unit = side / 32f
        scale(scaleX = if (cel.facesStart != rtl) -1f else 1f, scaleY = 1f) {
            drawImage(
                atlas,
                srcOffset = IntOffset(cel.pose.ordinal % 6 * cell, cel.pose.ordinal / 6 * cell),
                srcSize = IntSize(cell, cell),
                dstOffset = IntOffset(left, top),
                dstSize = IntSize(side, side),
                filterQuality = FilterQuality.Medium,
            )
        }
        if (cel.pose == MimiPose.Sleep2) {
            val z = Offset(left + (if (cel.facesStart != rtl) 4 else 25) * unit, top + 6 * unit)
            val tint = Color(0xff786988)
            val end = 4 * unit
            drawLine(tint, z, z + Offset(end, 0f), unit, StrokeCap.Round)
            drawLine(tint, z + Offset(end, 0f), z + Offset(0f, end), unit, StrokeCap.Round)
            drawLine(tint, z + Offset(0f, end), z + Offset(end, end), unit, StrokeCap.Round)
        }
    }
}
