package app.finestra.tv.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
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

/** One movement for all that answers the remote: size, place, ring and colour arrive together, and a new press carries the speed on. */
val Follow: SpringSpec<Float> = spring(1f, 420f)

/** The states below are read while drawing, so a change of colour never lays anything out again. */
@Composable
fun glideState(color: Color): State<Color> = animateColorAsState(color, spring(1f, 420f), label = "color")

@Composable
fun Modifier.wash(color: Color): Modifier { val c = glideState(color); return drawBehind { drawRect(c.value) } }

@Composable
fun Words(text: String, modifier: Modifier = Modifier, style: TextStyle, color: Color, maxLines: Int = 1) {
    val c = glideState(color)
    BasicText(text, modifier, style = style, overflow = TextOverflow.Ellipsis, maxLines = maxLines, color = { c.value })
}

@Composable
fun Sign(icon: ImageVector, label: String?, size: Dp, color: Color) {
    val c = glideState(color)
    val painter = rememberVectorPainter(icon)
    Box(Modifier.size(size).semantics { if (label != null) contentDescription = label }.drawBehind { with(painter) { draw(this@drawBehind.size, colorFilter = ColorFilter.tint(c.value)) } })
}

/** Old and new cross over while the space between them grows or shrinks. */
@Composable
fun <T> Swap(to: T, modifier: Modifier = Modifier, align: Alignment = Alignment.CenterStart, content: @Composable (T) -> Unit) = AnimatedContent(
    to, modifier, { fadeIn(tween(220)) togetherWith fadeOut(tween(140)) using SizeTransform(clip = false) { _, _ -> spring(1f, 420f) } }, align, "swap",
) { content(it) }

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
