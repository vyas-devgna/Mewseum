package app.mewseum

import android.animation.ValueAnimator
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.widget.ImageView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay

private val morning = lightColorScheme(
    primary = Color(0xff8c3e50), onPrimary = Color(0xfffff9f4),
    primaryContainer = Color(0xffffd8cd), onPrimaryContainer = Color(0xff552534),
    secondary = Color(0xff49614a), onSecondary = Color(0xffffffff), secondaryContainer = Color(0xffe2ead7),
    onSecondaryContainer = Color(0xff2c432d),
    tertiaryContainer = Color(0xffffe8b6), onTertiaryContainer = Color(0xff573b1c),
    background = Color(0xfffff7ee), onBackground = Color(0xff30211f),
    surface = Color(0xfffffaf4), onSurface = Color(0xff30211f),
    surfaceVariant = Color(0xfff2e6dc), onSurfaceVariant = Color(0xff67504b), outline = Color(0xff91746d),
)

private val night = darkColorScheme(
    primary = Color(0xffffb5ba), onPrimary = Color(0xff50252e),
    primaryContainer = Color(0xff633643), onPrimaryContainer = Color(0xffffd8d7),
    secondary = Color(0xffbacfb4), secondaryContainer = Color(0xff344336), onSecondaryContainer = Color(0xffe0ebd9),
    tertiaryContainer = Color(0xff523e24), onTertiaryContainer = Color(0xffffe4ae),
    background = Color(0xff211919), onBackground = Color(0xfff9e8dd),
    surface = Color(0xff2a2020), onSurface = Color(0xfff9e8dd),
    surfaceVariant = Color(0xff403230), onSurfaceVariant = Color(0xffdbc3bc), outline = Color(0xffad928a),
)

private val body = FontFamily(Font(R.font.dmsans))
private val heading = FontFamily(Font(R.font.nunito))
private val letters = Typography(
    displaySmall = TextStyle(fontFamily = heading, fontWeight = FontWeight.Black, fontSize = 39.sp, lineHeight = 42.sp, letterSpacing = (-1).sp),
    headlineLarge = TextStyle(fontFamily = heading, fontWeight = FontWeight.Black, fontSize = 31.sp, lineHeight = 35.sp),
    headlineMedium = TextStyle(fontFamily = heading, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp, lineHeight = 30.sp),
    titleLarge = TextStyle(fontFamily = heading, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, lineHeight = 26.sp),
    titleMedium = TextStyle(fontFamily = body, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontFamily = body, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = body, fontSize = 14.sp, lineHeight = 21.sp),
    labelLarge = TextStyle(fontFamily = body, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontFamily = body, fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 16.sp),
)

@Composable
fun MewseumTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) night else morning,
        typography = letters,
        shapes = Shapes(
            small = RoundedCornerShape(13.dp), medium = RoundedCornerShape(18.dp),
            large = RoundedCornerShape(25.dp), extraLarge = RoundedCornerShape(32.dp),
        ),
        content = content,
    )
}

@Composable
fun Mimi(quiet: Boolean, modifier: Modifier = Modifier) {
    val resources = LocalResources.current
    val haptics = LocalHapticFeedback.current
    var foreground by remember { mutableStateOf(false) }
    var animated by remember { mutableStateOf(false) }
    var tapped by remember { mutableIntStateOf(0) }
    var celebrating by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        foreground = true
        animated = ValueAnimator.areAnimatorsEnabled()
        onPauseOrDispose { foreground = false }
    }
    LaunchedEffect(tapped) {
        if (tapped > 0) {
            celebrating = true
            delay(720)
            celebrating = false
        }
    }
    Box(
        modifier.size(66.dp).clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.tertiaryContainer)
            .clickable(role = Role.Button, onClickLabel = "Pet Mimi") {
                if (!quiet && animated) tapped++
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            }.padding(5.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            quiet || !foreground || !animated -> Image(painterResource(R.drawable.mimi_still), "Mimi")
            celebrating -> Image(painterResource(R.drawable.mimi_celebrate), "Mimi")
            else -> {
                val idle = remember(resources) {
                    ImageDecoder.decodeDrawable(ImageDecoder.createSource(resources, R.drawable.mimi_idle))
                        as AnimatedImageDrawable
                }
                DisposableEffect(idle) {
                    idle.start()
                    onDispose { idle.stop() }
                }
                AndroidView(modifier = Modifier.fillMaxSize(), factory = {
                    ImageView(it).apply {
                        contentDescription = "Mimi"
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageDrawable(idle)
                    }
                })
            }
        }
    }
}

@Composable
fun EmptyLibrary(title: String, message: String, art: Int = R.drawable.mimi_purr, action: @Composable (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Image(painterResource(art), null, Modifier.width(132.dp).height(106.dp))
        Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Text(message, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        action?.invoke()
    }
}
