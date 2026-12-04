package app.mewseum

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloatAsState
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.widget.ImageView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.mewseum.core.design.MuseumSpring
import kotlinx.coroutines.delay

@Composable
fun Mimi(quiet: Boolean, modifier: Modifier = Modifier) {
    val resources = LocalResources.current
    val haptics = LocalHapticFeedback.current
    var foreground by remember { mutableStateOf(false) }
    var animated by remember { mutableStateOf(false) }
    var tapped by remember { mutableIntStateOf(0) }
    var celebrating by remember { mutableStateOf(false) }
    val bounce by animateFloatAsState(if (celebrating && !quiet) 1.10f else 1f,
        MuseumSpring.Bouncy.spec(),
        label = "Mimi stretch")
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
            celebrating -> Image(painterResource(R.drawable.mimi_celebrate), "Mimi",
                Modifier.graphicsLayer { scaleX = bounce; scaleY = bounce; rotationZ = (bounce - 1f) * -45f })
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
