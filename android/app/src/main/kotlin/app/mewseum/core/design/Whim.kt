package app.mewseum.core.design

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import app.mewseum.R

/**
 * The app's icon set: Phosphor, in its soft two-tone "duotone" weight (MIT licence). Rounded corners and a pale
 * second tone give every control a friendlier hand than the stock Material glyphs. Plain marks that read better
 * without a tint, such as the tick, the cross and the arrows, use Phosphor's regular weight.
 */
internal object Whim {
    val Back: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ph_arrow_left)
    val Next: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ph_caret_right)
    val More: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ph_dots_three_vertical)
    val Add: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ph_plus)
    val Check: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ph_check)
    val Close: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ph_x)
    val Settings: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ph_gear_six)
    val Edit: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ph_pencil_simple)
    val Sparkle: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ph_sparkle)
    val Cat: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ph_cat)
    val Play: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ph_play)
    val Heart: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ph_heart)
    val HeartFilled: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ph_heart_fill)
    val Trash: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ph_trash)
    val Share: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ph_share_fat)
    val Info: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ph_info)
    val Lock: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ph_lock_key)
    val Search: ImageVector @Composable get() = ImageVector.vectorResource(R.drawable.ph_magnifying_glass)
}
