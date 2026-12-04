package app.mewseum.core.design

import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mewseum.R

internal data class MuseumColors(
    val label: Color,
    val secondaryLabel: Color,
    val tertiaryLabel: Color,
    val systemBackground: Color,
    val secondarySystemBackground: Color,
    val groupedBackground: Color,
    val separator: Color,
    val fill: Color,
    val tint: Color,
    val destructive: Color,
)

// Ink on paper with one red signal: black controls, white cards, a warm-free grey ground.
internal val daylight = MuseumColors(
    label = Color(0xff0a0a0a),
    secondaryLabel = Color(0xff4a4a4f),
    tertiaryLabel = Color(0xff66666b),
    systemBackground = Color.White,
    secondarySystemBackground = Color.White,
    groupedBackground = Color(0xfff2f2f0),
    separator = Color(0xffd8d8d4),
    fill = Color(0xffe8e8e5),
    tint = Color(0xff0a0a0a),
    destructive = Color(0xffc3141c),
)

internal val twilight = MuseumColors(
    label = Color(0xfff5f5f5),
    secondaryLabel = Color(0xffb8b8bc),
    tertiaryLabel = Color(0xff94949a),
    systemBackground = Color.Black,
    secondarySystemBackground = Color(0xff161616),
    groupedBackground = Color(0xff0c0c0c),
    separator = Color(0xff2e2e30),
    fill = Color(0xff262628),
    tint = Color(0xfff5f5f5),
    destructive = Color(0xffff6b72),
)

private val morning = daylight.run {
    lightColorScheme(
        primary = tint, onPrimary = Color.White,
        primaryContainer = fill, onPrimaryContainer = label,
        secondary = secondaryLabel, onSecondary = Color.White,
        secondaryContainer = fill, onSecondaryContainer = label,
        tertiary = Color(0xffd71921), onTertiary = Color.White,
        tertiaryContainer = Color(0xffffe3e4), onTertiaryContainer = Color(0xff5a0b0f),
        background = groupedBackground, onBackground = label,
        surface = secondarySystemBackground, onSurface = label,
        surfaceVariant = fill, onSurfaceVariant = secondaryLabel,
        surfaceContainerLow = systemBackground, surfaceContainer = secondarySystemBackground,
        surfaceContainerHigh = fill, surfaceContainerHighest = fill,
        outline = tertiaryLabel, outlineVariant = separator,
        error = destructive, onError = Color.White,
    )
}

private val night = twilight.run {
    darkColorScheme(
        primary = tint, onPrimary = Color.Black,
        primaryContainer = fill, onPrimaryContainer = label,
        secondary = secondaryLabel, onSecondary = Color.Black,
        secondaryContainer = fill, onSecondaryContainer = label,
        tertiary = Color(0xffff4a52), onTertiary = Color.Black,
        tertiaryContainer = Color(0xff3a1214), onTertiaryContainer = Color(0xffffd9db),
        background = groupedBackground, onBackground = label,
        surface = secondarySystemBackground, onSurface = label,
        surfaceVariant = fill, onSurfaceVariant = secondaryLabel,
        surfaceContainerLow = systemBackground, surfaceContainer = secondarySystemBackground,
        surfaceContainerHigh = fill, surfaceContainerHighest = fill,
        outline = tertiaryLabel, outlineVariant = separator,
        error = destructive, onError = Color(0xff47040e),
    )
}

// Static instances: some OEM font stacks (HyperOS) ignore variable-font axes and drew Nunito at its 200 default.
private val inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

internal val wordmark = TextStyle(
    fontFamily = FontFamily(Font(R.font.nunito_black, FontWeight.Black)),
    fontSize = 27.sp, lineHeight = 32.sp, fontWeight = FontWeight.Black, letterSpacing = (-.6).sp,
)

// Rounded Nunito carries the museum's voice in headings; Inter keeps captions and controls crisp.
private val rounded = FontFamily(
    Font(R.font.nunito_bold, FontWeight.Bold),
    Font(R.font.nunito_extrabold, FontWeight.ExtraBold),
    Font(R.font.nunito_black, FontWeight.Black),
)

private fun type(size: Int, height: Int, weight: FontWeight, tracking: Double = 0.0, family: FontFamily = inter) =
    TextStyle(fontFamily = family, fontSize = size.sp, lineHeight = height.sp,
        fontWeight = weight, letterSpacing = tracking.sp)

private fun display(size: Int, height: Int, weight: FontWeight, tracking: Double) =
    type(size, height, weight, tracking, rounded)

internal val museumType = with(FontWeight) {
    Typography(
        displayLarge = display(48, 52, Black, -1.4), displayMedium = display(40, 44, Black, -1.1),
        displaySmall = display(34, 38, ExtraBold, -.8),
        headlineLarge = display(32, 36, ExtraBold, -.7), headlineMedium = display(27, 31, ExtraBold, -.5),
        headlineSmall = display(22, 26, ExtraBold, -.3),
        titleLarge = display(21, 26, ExtraBold, -.3), titleMedium = display(17, 22, ExtraBold, -.15),
        titleSmall = type(15, 20, SemiBold, -.15),
        bodyLarge = type(17, 24, Normal, -.25), bodyMedium = type(15, 21, Normal, -.15), bodySmall = type(13, 18, Normal, -.05),
        labelLarge = type(15, 20, SemiBold, -.1), labelMedium = type(12, 16, SemiBold, .1), labelSmall = type(11, 13, SemiBold, .3),
    )
}

internal enum class MuseumSpring(val damping: Float, val stiffness: Float) {
    Default(.85f, 200f), Snappy(.9f, 450f), Bouncy(.65f, 300f), Gentle(1f, 80f);

    fun <T> spec() = spring<T>(dampingRatio = damping, stiffness = stiffness)
}

internal class SmoothCornerShape(
    topStart: CornerSize,
    topEnd: CornerSize,
    bottomEnd: CornerSize,
    bottomStart: CornerSize,
) : CornerBasedShape(topStart, topEnd, bottomEnd, bottomStart) {
    constructor(radius: Dp) : this(CornerSize(radius), CornerSize(radius), CornerSize(radius), CornerSize(radius))

    override fun createOutline(
        size: Size, topStart: Float, topEnd: Float, bottomEnd: Float, bottomStart: Float,
        layoutDirection: LayoutDirection,
    ): Outline {
        val ltr = layoutDirection == LayoutDirection.Ltr
        val tl = if (ltr) topStart else topEnd
        val tr = if (ltr) topEnd else topStart
        val bl = if (ltr) bottomStart else bottomEnd
        val br = if (ltr) bottomEnd else bottomStart
        val w = size.width
        val h = size.height
        val tension = .26f
        return Outline.Generic(Path().apply {
            moveTo(tl, 0f)
            lineTo(w - tr, 0f)
            cubicTo(w - tr * tension, 0f, w, tr * tension, w, tr)
            lineTo(w, h - br)
            cubicTo(w, h - br * tension, w - br * tension, h, w - br, h)
            lineTo(bl, h)
            cubicTo(bl * tension, h, 0f, h - bl * tension, 0f, h - bl)
            lineTo(0f, tl)
            cubicTo(0f, tl * tension, tl * tension, 0f, tl, 0f)
            close()
        })
    }

    override fun copy(topStart: CornerSize, topEnd: CornerSize, bottomEnd: CornerSize, bottomStart: CornerSize) =
        SmoothCornerShape(topStart, topEnd, bottomEnd, bottomStart)
}

internal val museumShapes = Shapes(
    extraSmall = SmoothCornerShape(8.dp),
    small = SmoothCornerShape(12.dp),
    medium = SmoothCornerShape(22.dp),
    large = SmoothCornerShape(28.dp),
    extraLarge = SmoothCornerShape(32.dp),
)
internal val Capsule = CircleShape

@Composable
internal fun MewseumTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val scheme = if (dark) night else morning
    MaterialTheme(colorScheme = scheme, typography = museumType, shapes = museumShapes) {
        CompositionLocalProvider(LocalContentColor provides scheme.onBackground, content = content)
    }
}
