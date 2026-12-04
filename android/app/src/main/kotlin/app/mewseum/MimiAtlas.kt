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
    // The petal story lives on its own sheet: look up, crouch, leap, clap, hold, play on her back, sniff, let go.
    PetalLook, PetalCrouch, PetalLeap, PetalClap, PetalHold, PetalPlay, PetalSniff, PetalLeave,
}

private const val ATLAS_POSES = 30

@Composable
internal fun MimiAtlas(frame: () -> MimiFrame, rtl: Boolean, modifier: Modifier = Modifier) {
    val atlas = ImageBitmap.imageResource(R.drawable.mimi_atlas)
    val petal = ImageBitmap.imageResource(R.drawable.mimi_petal)
    Canvas(modifier) {
        val cel = frame()
        val onPetalSheet = cel.pose.ordinal >= ATLAS_POSES
        val sheet = if (onPetalSheet) petal else atlas
        val columns = if (onPetalSheet) 4 else 6
        val index = if (onPetalSheet) cel.pose.ordinal - ATLAS_POSES else cel.pose.ordinal
        val cell = sheet.width / columns
        val side = size.minDimension.toInt()
        if (side <= 0) return@Canvas
        val left = (size.width.toInt() - side) / 2
        val top = size.height.toInt() - side
        val unit = side / 32f
        scale(scaleX = if (cel.facesStart != rtl) -1f else 1f, scaleY = 1f) {
            drawImage(
                sheet,
                srcOffset = IntOffset(index % columns * cell, index / columns * cell),
                srcSize = IntSize(cell, cell),
                dstOffset = IntOffset(left, top),
                dstSize = IntSize(side, side),
                filterQuality = FilterQuality.High,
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
