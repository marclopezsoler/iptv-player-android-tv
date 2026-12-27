@file:OptIn(ExperimentalFoundationApi::class, ExperimentalTextApi::class)

package app.finestra.tv.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import app.finestra.tv.R
import app.finestra.tv.catalog.Item
import app.finestra.tv.source.Problem
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.delay

object Ink {
    val ground = Color(0xFF08090B)
    val raised = Color(0xFF1B1D22)
    val glass = Color(0xCC24262C)
    val edge = Color(0x26FFFFFF)
    val text = Color(0xFFF5F5F7)
    val soft = Color(0xFFA1A1AA)
    val live = Color(0xFFFF453A)
}

private fun inter(w: Int) = Font(R.font.inter, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
val Inter = FontFamily(inter(400), inter(500), inter(600), inter(700))

object Type {
    private fun s(size: Int, w: Int, line: Int = (size * 1.3).toInt(), spacing: Double = 0.0) =
        TextStyle(fontFamily = Inter, fontSize = size.sp, fontWeight = FontWeight(w), lineHeight = line.sp, color = Ink.text, letterSpacing = spacing.sp)
    val hero = s(38, 700, 42, -0.8)
    val title = s(26, 700, 31, -0.4)
    val row = s(17, 600)
    val label = s(14, 600)
    val body = s(14, 400, 20)
    val small = s(12, 500, 16)
}

val Side = 48.dp

/** Keeps the focused card near the start instead of letting it hug the far edge. */
class Pivot(private val at: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) =
        if (size >= containerSize) offset else offset - minOf(containerSize * at, containerSize - size)
}

@Composable
fun Pivoted(at: Float, content: @Composable () -> Unit) {
    val spec = remember(at) { Pivot(at) }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

/** Requests focus once something is actually laid out to receive it. */
@Composable
fun FocusRequester.once(wanted: () -> Boolean) = LaunchedEffect(Unit) {
    if (wanted()) repeat(8) {
        withFrameNanos { }
        if (runCatching { requestFocus() }.getOrDefault(false) == true) return@LaunchedEffect
        delay(30)
    }
}

@Composable
fun Focusable(
    memory: ScreenMemory,
    key: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onFocus: () -> Unit = {},
    initial: Boolean = false,
    scale: Float = 1.08f,
    shape: Shape = RoundedCornerShape(10.dp),
    ring: Boolean = true,
    content: @Composable BoxScope.(Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val requester = remember { FocusRequester() }
    requester.once { if (memory.pending != null) memory.pending == key else initial && memory.last == null }
    val grow by animateFloatAsState(if (focused) scale else 1f, spring(dampingRatio = 0.8f, stiffness = 700f), label = "grow")
    var held by remember { mutableStateOf(false) }
    Box(
        modifier
            .graphicsLayer {
                scaleX = grow; scaleY = grow
                if (ring && focused) { shadowElevation = 16.dp.toPx(); this.shape = shape; clip = false }
            }
            .focusRequester(requester)
            .onFocusChanged {
                if (it.isFocused != focused) {
                    focused = it.isFocused
                    if (focused) { memory.last = key; memory.pending = null; onFocus() }
                }
            }
            .onPreviewKeyEvent { e ->
                val center = e.key == Key.DirectionCenter || e.key == Key.Enter
                when {
                    onLongClick == null || !center -> false
                    e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount > 0 -> { if (!held && e.nativeKeyEvent.isLongPress) { held = true; onLongClick() }; true }
                    e.type == KeyEventType.KeyUp && held -> { held = false; true }
                    else -> false
                }
            }
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .clip(shape)
            .then(if (ring && focused) Modifier.border(1.5.dp, Color.White.copy(alpha = .75f), shape) else Modifier),
    ) { content(focused) }
}

@Composable
fun Pill(memory: ScreenMemory, key: String, text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, initial: Boolean = false, selected: Boolean = false, enabled: Boolean = true, onFocus: () -> Unit = {}) {
    Focusable(memory, key, { if (enabled) onClick() }, modifier, initial = initial, scale = 1.05f, shape = CircleShape, ring = false, onFocus = onFocus) { focused ->
        val fg = glide(if (focused) Color.Black else if (enabled) Ink.text else Ink.soft)
        Row(
            Modifier.background(glide(if (focused) Color.White else if (selected) Color(0x55FFFFFF) else Color(0x24FFFFFF))).padding(horizontal = 18.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = fg)
            if (text.isNotEmpty()) Text(text, style = Type.label, color = fg, maxLines = 1)
        }
    }
}

@Composable
fun Picture(url: String?, title: String, modifier: Modifier = Modifier, scale: ContentScale = ContentScale.Crop, plain: Boolean = true) {
    var failed by remember(url) { mutableStateOf(url.isNullOrEmpty()) }
    Box(modifier.background(Ink.raised), contentAlignment = Alignment.Center) {
        if (failed) {
            if (plain) Text(title, Modifier.padding(10.dp), style = Type.label, color = Ink.soft, maxLines = 5, overflow = TextOverflow.Ellipsis)
        } else AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = scale, onError = { failed = true })
    }
}

/** A tiny copy stretched over the screen reads as a blur and costs almost nothing to draw. */
@Composable
fun SoftBackdrop(url: String?, modifier: Modifier = Modifier, alpha: Float = .45f) {
    val context = LocalContext.current
    if (!url.isNullOrEmpty()) AsyncImage(
        remember(url) { ImageRequest.Builder(context).data(url).size(24, 24).memoryCacheKey("soft:$url").crossfade(300).build() },
        null, modifier, contentScale = ContentScale.Crop, alpha = alpha, filterQuality = FilterQuality.High,
    )
}

/** Wide art when the provider has it, otherwise the poster over a soft copy of itself. */
@Composable
fun HeroArt(wide: String?, poster: String?, title: String, modifier: Modifier = Modifier, high: Boolean = false) {
    val context = LocalContext.current
    Box(modifier) {
        if (wide != null) AsyncImage(
            remember(wide) { ImageRequest.Builder(context).data(wide).crossfade(300).build() }, null, Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
        ) else {
            SoftBackdrop(poster, Modifier.fillMaxSize())
            if (!poster.isNullOrEmpty()) Picture(poster, title, Modifier.align(if (high) Alignment.TopEnd else Alignment.CenterEnd).padding(end = 96.dp, top = 40.dp).height(if (high) 250.dp else 290.dp).aspectRatio(2f / 3).clip(RoundedCornerShape(12.dp)), plain = false)
        }
        Box(
            Modifier.fillMaxSize().drawBehind {
                val from = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width else 0f
                drawRect(Brush.horizontalGradient(0f to Ink.ground.copy(alpha = .92f), .55f to Ink.ground.copy(alpha = .25f), 1f to Color.Transparent, startX = from, endX = size.width - from))
                drawRect(Brush.verticalGradient(0f to Ink.ground.copy(alpha = .5f), .3f to Color.Transparent, .6f to Color.Transparent, 1f to Ink.ground))
            },
        )
    }
}

@Composable
fun Bar(fraction: Float, modifier: Modifier = Modifier, height: Dp = 4.dp, color: Color = Color.White) = Box(
    modifier.height(height).drawBehind {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(Color(0x55FFFFFF), cornerRadius = r)
        val done = size.width * fraction.coerceIn(0f, 1f)
        val from = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width - done else 0f
        drawRoundRect(color, Offset(from, 0f), Size(done, size.height), cornerRadius = r)
    },
)

@Composable
fun PosterCard(memory: ScreenMemory, key: String, item: Item, onClick: () -> Unit, modifier: Modifier = Modifier, initial: Boolean = false, onFocus: () -> Unit = {}) {
    var focused by remember { mutableStateOf(false) }
    Column(modifier.width(118.dp).onFocusChanged { focused = it.hasFocus }) {
        Focusable(memory, key, onClick, initial = initial, onFocus = onFocus) { Picture(item.poster, item.title, Modifier.fillMaxWidth().aspectRatio(2f / 3)) }
        Spacer(Modifier.height(10.dp))
        Text(item.title, style = Type.small, color = if (focused) Ink.text else Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun WideCard(memory: ScreenMemory, key: String, image: String?, title: String, subtitle: String?, progress: Float?, onClick: () -> Unit, initial: Boolean = false, onFocus: () -> Unit = {}, onLongClick: (() -> Unit)? = null) {
    var focused by remember { mutableStateOf(false) }
    Column(Modifier.width(214.dp).onFocusChanged { focused = it.hasFocus }) {
        Focusable(memory, key, onClick, initial = initial, scale = 1.06f, onFocus = onFocus, onLongClick = onLongClick) {
            Picture(image, title, Modifier.fillMaxWidth().aspectRatio(16f / 9))
            if (progress != null && progress > 0) Bar(progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(10.dp))
        }
        Spacer(Modifier.height(9.dp))
        Text(title, style = Type.small, color = if (focused) Ink.text else Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!subtitle.isNullOrEmpty()) Text(subtitle, style = Type.small, color = Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun ChannelCard(memory: ScreenMemory, key: String, item: Item, onClick: () -> Unit) {
    Column(Modifier.width(118.dp)) {
        Focusable(memory, key, onClick) { Logo(item, Modifier.fillMaxWidth().aspectRatio(16f / 10)) }
        Spacer(Modifier.height(9.dp))
        Text(item.title, style = Type.small, color = Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Logo(item: Item, modifier: Modifier) = Box(modifier.background(Ink.raised), contentAlignment = Alignment.Center) {
    var broken by remember(item.poster) { mutableStateOf(false) }
    if (item.poster == null || broken) Text(item.title.take(2).uppercase(), style = Type.row, color = Ink.soft)
    else AsyncImage(item.poster, null, Modifier.fillMaxSize().padding(7.dp), contentScale = ContentScale.Fit, onError = { broken = true })
}

@Composable
fun RowTitle(text: String) = Text(text, Modifier.padding(start = Side, top = 14.dp), style = Type.row)

@Composable
fun <T> CardRow(memory: ScreenMemory, id: String, title: String, items: List<T>, key: (T) -> String, more: (@Composable () -> Unit)? = null, card: @Composable (T, String) -> Unit) {
    // A row is entered at its first card, or at the one last used in it.
    val first = remember { FocusRequester() }
    Column {
        RowTitle(title)
        Pivoted(.05f) {
            LazyRow(
                Modifier.focusRestorer(first), memory.list(id),
                contentPadding = PaddingValues(start = Side, end = Side, top = 12.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                itemsIndexed(items, key = { _, it -> key(it) }) { n, it -> Box(if (n == 0) Modifier.focusRequester(first) else Modifier) { card(it, "$id/${key(it)}") } }
                if (more != null) item(key = "more") { more() }
            }
        }
    }
}

/** Focusable like a button; typing starts only when OK is pressed, so moving past it never opens the keyboard. */
@Composable
fun Field(memory: ScreenMemory, key: String, label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, secret: Boolean = false, url: Boolean = false, initial: Boolean = false, typeNow: MutableState<Boolean>? = null, onDone: () -> Unit = {}) {
    var editing by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    val input = remember { FocusRequester() }
    if (typeNow?.value == true) LaunchedEffect(Unit) { typeNow.value = false; editing = true }
    val manager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    if (editing) LaunchedEffect(Unit) { withFrameNanos { }; input.requestFocus(); keyboard?.show() }
    val shape = RoundedCornerShape(12.dp)
    Column(modifier) {
        if (label.isNotEmpty()) Text(label, Modifier.padding(start = 4.dp, bottom = 5.dp), style = Type.small, color = Ink.soft)
        Focusable(memory, key, { editing = true }, Modifier.focusProperties { canFocus = !editing }, initial = initial, scale = 1.02f, shape = shape) { focused ->
            Box(Modifier.fillMaxWidth().background(if (focused || editing) Color(0xFF34363D) else Ink.raised).padding(horizontal = 16.dp, vertical = 12.dp)) {
                BasicTextField(
                    value, onChange,
                    Modifier.fillMaxWidth().focusRequester(input).focusProperties { canFocus = editing }.onFocusChanged {
                        if (typing && !it.isFocused) editing = false
                        typing = it.isFocused
                    }.onPreviewKeyEvent {
                        // The text box would keep these for its cursor, which has nowhere to go on a single line.
                        val way = when (it.key) { Key.DirectionDown -> FocusDirection.Down; Key.DirectionUp -> FocusDirection.Up; else -> null }
                        if (way != null && it.type == KeyEventType.KeyDown) { keyboard?.hide(); editing = false; manager.moveFocus(way) }
                        way != null
                    },
                    textStyle = Type.row, singleLine = true, cursorBrush = SolidColor(Color.White),
                    visualTransformation = if (secret && !editing) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = if (secret) KeyboardType.Password else if (url) KeyboardType.Uri else KeyboardType.Text, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { keyboard?.hide(); editing = false; manager.moveFocus(FocusDirection.Down); onDone() }),
                )
            }
        }
    }
}

@Composable
fun Message(text: String, modifier: Modifier = Modifier) =
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, Modifier.widthIn(max = 520.dp), style = Type.row, color = Ink.soft) }

@Composable
fun problemText(p: Problem) = stringResource(
    when (p) {
        Problem.UNREACHABLE -> R.string.err_unreachable
        Problem.REJECTED -> R.string.err_rejected
        Problem.EXPIRED -> R.string.err_expired
        Problem.TOO_MANY -> R.string.err_too_many
        Problem.UNAVAILABLE -> R.string.err_unavailable
        Problem.UNSUPPORTED -> R.string.err_unsupported
        Problem.BAD_DATA -> R.string.err_bad_data
        Problem.EMPTY -> R.string.err_empty
    },
)

fun meta(vararg parts: String?) = parts.filterNot { it.isNullOrBlank() }.joinToString("  ·  ")
fun length(secs: Int): String? = if (secs < 60) null else if (secs >= 3600) "${secs / 3600} h ${secs % 3600 / 60} min" else "${secs / 60} min"
fun stars(r: Double?): String? = r?.let { "★ " + String.format(java.util.Locale.getDefault(), "%.1f", it) }
