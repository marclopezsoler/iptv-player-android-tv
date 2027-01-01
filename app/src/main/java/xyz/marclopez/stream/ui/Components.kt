@file:OptIn(ExperimentalFoundationApi::class, ExperimentalTextApi::class)

package xyz.marclopez.stream.ui

import android.icu.util.MeasureUnit
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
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
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.Item
import xyz.marclopez.stream.source.Problem
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.delay

object Ink {
    private fun of(own: Long, other: Long) = Color(if (Look.style == Style.STREAM) own else other)
    val ground get() = of(0xFF0E0E10, 0xFF07090D)
    val raised get() = of(0xFF1E1E22, 0xFF151B23)
    val lit get() = of(0xFF37373E, 0xFF2B333E)
    /** The highlight, and what is written on it. */
    val hi = Color.White
    val onHi = Color(0xFF0B0B0D)
    val onFlat = Color(0xFF0D0D10)
    val glass = Color(0xBD090E14)
    val edge = Color(0x2EFFFFFF)
    val text = Color(0xFFF5F5F7)
    val soft = Color(0xFFA1A1AA)
    val live = Color(0xFFFF453A)
}

private fun inter(w: Int) = Font(R.font.inter, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
val Inter = FontFamily(inter(300), inter(400), inter(500), inter(600), inter(700))

object Type {
    private val made = HashMap<String, TextStyle>()

    /** Letters missing from the font come from the TV's own. */
    private fun s(size: Int, w: Int, line: Int = (size * 1.3).toInt(), spacing: Double = 0.0): TextStyle {
        // Where letters join, tightening them pulls words apart.
        val joined = java.util.Locale.getDefault().language in JOINED
        return made.getOrPut("$size/$w/$line/$joined") {
        TextStyle(fontFamily = Inter, fontSize = size.sp, fontWeight = FontWeight(w), lineHeight = maxOf(line.toFloat(), size * 1.1f).sp, color = Ink.text, letterSpacing = if (joined) 0.sp else spacing.sp, fontSynthesis = FontSynthesis.None)
        }
    }
    private val JOINED = setOf("ar", "fa", "ur")
    /** Heavy, and thin in the minimal style. */
    fun display(size: Int) = s(size, if (Look.style == Style.MINIMAL) 300 else 700, (size * 1.1).toInt(), -.045 * size)
    val title get() = if (Look.style != Style.MINIMAL) s(28, 700, 33, -1.0) else s(27, 500, 33, -0.5)
    val row get() = s(17, 600)
    val label get() = s(14, 600)
    val body get() = s(14, 400, 20)
    val small get() = s(12, 500, 16)
}

/** Free space at the sides of a page. */
val Side get() = if (Hand.phone) 16.dp else 48.dp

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
    shape: Shape = corner(10.dp),
    ring: Boolean = true,
    ringWidth: Dp = 2.dp,
    lift: Boolean = true,
    content: @Composable BoxScope.(Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val requester = remember { FocusRequester() }
    // The ball asks to hold this one down, which needs the focus.
    val helper = LocalHelper.current
    val aimed by remember(helper, key) { derivedStateOf { helper != null && helper.waiting && helper.step?.act == Try.HOLD && helper.target == key } }
    if (aimed && !Hand.touch) LaunchedEffect(Unit) { while (true) { if (!focused) runCatching { requester.requestFocus() }; delay(120) } } // the screen may still place its own
    val onLong: (() -> Unit)? = onLongClick?.let { { if (helper?.wants(key, true) == true) helper.did(Try.HOLD); it() } }
    requester.once { if (memory.pending != null) memory.pending == key else initial && memory.last == null }
    val lit = animateFloatAsState(if (focused) 1f else 0f, Follow, label = "lit")
    var held by remember { mutableStateOf(false) }
    var down by remember { mutableStateOf(false) }
    Box(
        modifier.pointedAt(key, onLongClick != null)
            .graphicsLayer {
                scaleX = 1 + (scale - 1) * lit.value; scaleY = scaleX
                if (lift && ring && lit.value > 0) { shadowElevation = 16.dp.toPx() * lit.value; this.shape = shape; clip = false }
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
                val again = e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount > 0
                if (center && !again) down = e.type == KeyEventType.KeyDown
                when {
                    // Still held from the screen before, where it opened this one.
                    center && again && !down -> true
                    onLongClick == null || !center -> false
                    e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount > 0 -> { if (!held && e.nativeKeyEvent.isLongPress) { held = true; onLong?.invoke() }; true }
                    e.type == KeyEventType.KeyUp && held -> { held = false; true }
                    else -> false
                }
            }
            .then(
                if (Hand.touch) Modifier.combinedClickable(remember { MutableInteractionSource() }, indication = null, onLongClick = onLong, onClick = { memory.last = key; onClick() })
                else Modifier.clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick),
            )
            .clip(shape)
            // Half of the line falls outside and is clipped away.
            .then(if (ring) Modifier.drawWithContent { drawContent(); if (lit.value > .01f) drawOutline(shape.createOutline(size, layoutDirection, this), Ink.hi, lit.value.coerceIn(0f, 1f), Stroke(ringWidth.toPx() * 2)) } else Modifier),
    ) { content(focused) }
}

/** Buttons beside each other, going on in a new line where the screen or the language leaves no room. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Buttons(modifier: Modifier = Modifier, gap: Dp = 10.dp, content: @Composable FlowRowScope.() -> Unit) =
    FlowRow(modifier, Arrangement.spacedBy(gap), Arrangement.spacedBy(gap), itemVerticalAlignment = Alignment.CenterVertically, content = content)

@Composable
fun Pill(memory: ScreenMemory, key: String, text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, initial: Boolean = false, selected: Boolean = false, enabled: Boolean = true, danger: Boolean = false, small: Boolean = false, onFocus: () -> Unit = {}) {
    Focusable(memory, key, { if (enabled) onClick() }, modifier, initial = initial, scale = 1.05f, shape = CircleShape, ring = false, onFocus = onFocus) { focused ->
        val fg = if (danger && focused) Color.White else if (danger) Color(0xFFFF6961) else if (focused) Ink.onHi else if (enabled) Ink.text else Ink.soft
        Row(
            Modifier.buttonGlass().wash(if (danger && focused) Color(0xFFE5342B) else if (focused) Ink.hi else if (selected) Color(0x55FFFFFF) else Color(0x00FFFFFF)).animateContentSize(spring(1f, 420f)).padding(horizontal = if (small) 13.dp else if (Hand.touch) 16.dp else 18.dp, vertical = if (Hand.touch && !small) 13.dp else 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (icon != null) Sign(icon, null, 18.dp, fg)
            if (text.isNotEmpty()) Words(text, style = Type.label, color = fg)
        }
    }
}

@Composable
fun Picture(url: Any?, title: String, modifier: Modifier = Modifier, scale: ContentScale = ContentScale.Crop, plain: Boolean = true, high: Boolean = false) {
    var failed by remember(url) { mutableStateOf(url == null || url == "") }
    Box(modifier.background(if (failed) flat(title) else Ink.raised), contentAlignment = Alignment.Center) {
        if (failed) {
            if (plain) Text(title, Modifier.align(Alignment.BottomStart).padding(10.dp), style = Type.row.copy(lineHeight = 19.sp), color = Ink.onFlat, maxLines = 5, overflow = TextOverflow.Ellipsis)
        } else AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = scale, alignment = if (high) BiasAlignment(0f, -.5f) else Alignment.Center, onError = { failed = true })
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

@Composable
fun Bar(fraction: Float, modifier: Modifier = Modifier, height: Dp = 4.dp, color: Color = Ink.hi) = Box(
    modifier.height(height).drawBehind {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(Color(0x55FFFFFF), cornerRadius = r)
        val done = size.width * fraction.coerceIn(0f, 1f)
        val from = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) size.width - done else 0f
        drawRoundRect(color, Offset(from, 0f), Size(done, size.height), cornerRadius = r)
    },
)

/** For fingers the name under a picture belongs to it. */
@Composable
fun Modifier.tap(onLongClick: (() -> Unit)? = null, onClick: () -> Unit) = if (Hand.touch) combinedClickable(remember { MutableInteractionSource() }, null, onLongClick = onLongClick, onClick = onClick) else this

@Composable
fun PosterCard(memory: ScreenMemory, key: String, item: Item, onClick: () -> Unit, modifier: Modifier = Modifier, initial: Boolean = false, under: String? = null, onFocus: () -> Unit = {}) {
    var focused by remember { mutableStateOf(false) }
    Column(modifier.width(118.dp).tap(onClick = onClick).onFocusChanged { focused = it.hasFocus }) {
        Focusable(memory, key, onClick, initial = initial, onFocus = onFocus) { Picture(item.poster, item.title, Modifier.fillMaxWidth().aspectRatio(2f / 3)) }
        Spacer(Modifier.height(10.dp))
        Words(item.title, style = Type.small, color = if (focused) Ink.text else Ink.soft)
        if (under != null) Text(under, Modifier.padding(top = 1.dp), style = Type.small, color = Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun WideCard(memory: ScreenMemory, key: String, image: String?, title: String, subtitle: String?, progress: Float?, onClick: () -> Unit, initial: Boolean = false, onFocus: () -> Unit = {}, onLongClick: (() -> Unit)? = null) {
    var focused by remember { mutableStateOf(false) }
    Column(Modifier.width(214.dp).tap(onLongClick, onClick).onFocusChanged { focused = it.hasFocus }) {
        Focusable(memory, key, onClick, initial = initial, scale = 1.06f, onFocus = onFocus, onLongClick = onLongClick) {
            Picture(image, title, Modifier.fillMaxWidth().aspectRatio(16f / 9))
            if (progress != null && progress > 0) Bar(progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(10.dp))
        }
        Spacer(Modifier.height(9.dp))
        Words(title, style = Type.small, color = if (focused) Ink.text else Ink.soft)
        if (!subtitle.isNullOrEmpty()) Text(subtitle, style = Type.small, color = Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun ChannelCard(memory: ScreenMemory, key: String, item: Item, modifier: Modifier = Modifier, initial: Boolean = false, list: List<Item> = emptyList(), onClick: () -> Unit) {
    val nav = LocalNav.current
    val hold = { nav.push(Route.Station(item, list)) }
    Column(modifier.width(118.dp).tap(hold, onClick)) {
        Focusable(memory, key, onClick, onLongClick = hold, initial = initial) { Logo(item, Modifier.fillMaxWidth().aspectRatio(16f / 10)) }
        Spacer(Modifier.height(9.dp))
        Text(item.title, style = Type.small, color = Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** "Aurora One" is AO, "Copper" is CO. */
private fun initials(name: String) = name.split(' ').filter { it.firstOrNull()?.isLetterOrDigit() == true }.let { w -> if (w.size > 1) "${w[0].first()}${w[1].first()}" else name.take(2) }.uppercase()

@Composable
fun Logo(item: Item, modifier: Modifier, inset: Dp = 7.dp) {
    var broken by remember(item.poster) { mutableStateOf(false) }
    val none = item.poster.isNullOrEmpty() || broken
    Box(modifier.background(if (none) flat(item.title) else Ink.raised), contentAlignment = Alignment.Center) {
    if (none) Text(initials(item.title), style = Type.row, color = Ink.onFlat, maxLines = 1)
    else AsyncImage(item.poster, null, Modifier.fillMaxSize().padding(inset), contentScale = ContentScale.Fit, onError = { broken = true })
    }
}

@Composable
fun RowTitle(text: String, start: Dp = Side) = Text(text, Modifier.padding(start = start, top = 14.dp), style = Type.row)

@Composable
fun <T> CardRow(memory: ScreenMemory, id: String, title: String, items: List<T>, key: (T) -> String, more: (@Composable () -> Unit)? = null, start: Dp = Side, enter: FocusRequester? = null, all: (() -> Unit)? = null, card: @Composable (T, String) -> Unit) {
    // A row is entered at its first card, or at the one last used in it.
    val first = remember { FocusRequester() }
    Column {
        if (all == null || !Hand.touch) RowTitle(title, start)
        else Row(Modifier.fillMaxWidth().clickable(remember { MutableInteractionSource() }, null, onClick = all).padding(start = start, end = Side, top = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = Type.row, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.see_all), style = Type.label, color = Ink.soft)
        }
        Pivoted(if (Hand.phone) .05f else start.value / 960) {
            LazyRow(
                (if (enter != null) Modifier.focusRequester(enter) else Modifier).focusRestorer(first), memory.row(id, 7),
                contentPadding = PaddingValues(start = start, end = Side, top = 12.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                itemsIndexed(items, key = { _, it -> key(it) }) { n, it -> Box(if (n == 0) Modifier.focusRequester(first) else Modifier) { card(it, "$id/${key(it)}") } }
                if (more != null) item(key = "more") { more() }
            }
        }
    }
}

/** Focusable like a button; typing starts only when OK is pressed, so moving past it never opens the keyboard. */
@Composable
fun Field(memory: ScreenMemory, key: String, label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, secret: Boolean = false, url: Boolean = false, initial: Boolean = false, end: Dp = 16.dp, typeNow: MutableState<Boolean>? = null, hint: String = "", onDone: () -> Unit = {}) {
    var editing by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    val input = remember { FocusRequester() }
    if (typeNow?.value == true) LaunchedEffect(Unit) { typeNow.value = false; editing = true }
    val manager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    if (editing) LaunchedEffect(Unit) { withFrameNanos { }; input.requestFocus(); keyboard?.show() }
    val shape = corner(12.dp)
    Column(modifier) {
        if (label.isNotEmpty()) Text(label, Modifier.padding(start = 4.dp, bottom = 5.dp), style = Type.small, color = Ink.soft)
        Focusable(memory, key, { editing = true }, Modifier.focusProperties { canFocus = !editing }, initial = initial, scale = 1.02f, shape = shape, lift = false) { focused ->
            Box(Modifier.fillMaxWidth().quiet(12.dp, 0x1FFFFFFF).wash(if (focused || editing) Color(0x2BFFFFFF) else Color(0x00FFFFFF)).padding(start = 16.dp, end = end, top = 12.dp, bottom = 12.dp)) {
                if (value.isEmpty() && hint.isNotEmpty()) Text(hint, style = Type.row.copy(fontWeight = FontWeight(400)), color = Color(0x73FFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicTextField(
                    value, onChange,
                    Modifier.fillMaxWidth().focusRequester(input).focusProperties { canFocus = editing || Hand.touch }.onFocusChanged {
                        // A finger lands on the text box itself.
                        if (Hand.touch && it.isFocused) editing = true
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

/** The viewer's own files have no provider to blame. */
@Composable
fun problemText(p: Problem, login: xyz.marclopez.stream.catalog.Login) = if (login != xyz.marclopez.stream.catalog.Login.FILES) problemText(p) else when (p) {
    Problem.UNREACHABLE -> stringResource(R.string.place_unreachable)
    Problem.REJECTED -> stringResource(R.string.place_rejected)
    Problem.UNAVAILABLE -> stringResource(R.string.place_gone)
    else -> problemText(p)
}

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
        Problem.FULL -> R.string.err_full
        Problem.RECORDING -> R.string.record_one
    },
)

fun meta(vararg parts: String?) = parts.filterNot { it.isNullOrBlank() }.joinToString("  ·  ")
fun length(secs: Int): String? = if (secs < 60) null else if (secs >= 3600) unit(secs / 3600, MeasureUnit.HOUR) + " " + minutes(secs % 3600 / 60) else minutes(secs / 60)
fun stars(r: Double?): String? = r?.let { "★ " + String.format(java.util.Locale.getDefault(), "%.1f", it) }
