package app.finestra.tv.ui

import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** Quick to answer the remote, slow to settle. Only position and opacity move, which TV hardware does for free. */
val Settle = CubicBezierEasing(.2f, .8f, .2f, 1f)

/** Fades its content in while it slides the last few steps into place. Runs again whenever [on] changes. */
@Composable
fun Appear(on: Any?, dx: Dp = 0.dp, dy: Dp = 0.dp, millis: Int = 280, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val at = remember(on) { Animatable(0f) }
    val side = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    LaunchedEffect(on) { at.animateTo(1f, tween(millis, easing = Settle)) }
    Box(modifier.graphicsLayer { alpha = at.value; translationX = side * dx.toPx() * (1 - at.value); translationY = dy.toPx() * (1 - at.value) }, content = content)
}

@Composable
fun LeftToRight(content: @Composable () -> Unit) = CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)

@Composable
fun glide(color: Color): Color = animateColorAsState(color, tween(140), label = "color").value

@Composable
fun Spinner(modifier: Modifier = Modifier, size: Dp = 40.dp) =
    CircularProgressIndicator(modifier.size(size), color = Color.White, trackColor = Color(0x22FFFFFF), strokeWidth = if (size < 24.dp) 2.dp else 3.dp)

/** Waits a moment before showing, so that anything quick loads without a flicker. */
@Composable
fun Loader(modifier: Modifier = Modifier.fillMaxSize(), text: String? = null, wait: Long = 300) {
    var due by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(wait); due = true }
    Box(modifier, Alignment.Center) {
        if (due) Appear(Unit) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Spinner()
                if (text != null) { Spacer(Modifier.height(20.dp)); Text(text, Modifier.widthIn(max = 460.dp), style = Type.row, color = Ink.soft, textAlign = TextAlign.Center) }
            }
        }
    }
}

/** Card shapes that breathe while the real ones are on their way. */
@Composable
fun Placeholders(width: Dp, height: Dp, count: Int, modifier: Modifier = Modifier) {
    val pulse = rememberInfiniteTransition(label = "pulse").animateFloat(.45f, 1f, infiniteRepeatable(tween(850), RepeatMode.Reverse), label = "pulse")
    Row(modifier.graphicsLayer { alpha = pulse.value }, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        repeat(count) { Box(Modifier.requiredSize(width, height).clip(RoundedCornerShape(10.dp)).background(Ink.raised)) }
    }
}
