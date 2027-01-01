@file:OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)

package xyz.marclopez.stream.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.graphicsLayer
import coil3.size.Scale
import androidx.compose.animation.core.Animatable
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalWindowInfo
import coil3.SingletonImageLoader
import coil3.request.SuccessResult
import coil3.toBitmap
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import kotlinx.coroutines.delay

/** Room the menu at the bottom of the screen takes. */
val MenuSpace = 68.dp
val DockHeight = 100.dp

/** An open card. Small enough to leave most of the picture behind it in view. */
private val OpenWidth = 154.dp
private val OpenHeight = 87.dp

/** Follows [value] once it has stopped changing, so sweeping along a row does not load everything on the way. */
@Composable
fun <T> settled(value: T, millis: Long = 260): T {
    var v by remember { mutableStateOf(value) }
    LaunchedEffect(value) { if (v != value) { delay(millis); v = value } }
    return v
}

/** What fills the screen behind everything: artwork, a playing preview, or a soft copy of a poster, darkened so that words stay readable. */
@Composable
fun Stage(wide: Any?, poster: String?, modifier: Modifier = Modifier.fillMaxSize(), left: Boolean = false, preview: Preview? = null) {
    val context = LocalContext.current
    val engine = preview?.engine
    val playing = engine != null && !engine.opening && !engine.soundOnly && engine.problem == null
    val art = animateFloatAsState(if (playing) 0f else 1f, tween(if (playing) 450 else 120), label = "art")
    val shade = animateFloatAsState(if (playing) .84f else 1f, tween(450), label = "shade")
    val big = wide?.takeIf { it != "" }
    LocalBehind.current.Art(big ?: poster)
    // The whole screen is painted as few times as possible: that is what a TV's graphics chip is slowest at.
    var old by remember { mutableStateOf<ImageBitmap?>(null) }
    var now by remember { mutableStateOf<ImageBitmap?>(null) }
    val fade = remember { Animatable(1f) }
    val size = LocalWindowInfo.current.containerSize
    val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    val dark = remember(left, mirrored) { shadeOf(left, mirrored) }
    LaunchedEffect(big, poster, dark) {
        val picture = when {
            big != null -> {
                val request = ImageRequest.Builder(context).data(big).size(minOf(size.width, 1280), minOf(size.height, 720)).scale(Scale.FILL).allowHardware(false).build()
                (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
            }
            !poster.isNullOrEmpty() -> softCopy(context, poster)?.asAndroidBitmap()
            else -> null
        }
        val next = withContext(Dispatchers.Default) { shaded(picture, dark.asAndroidBitmap()) }
        old = now; fade.snapTo(0f); now = next
        fade.animateTo(1f, tween(300))
        old = null
    }
    Box(modifier) {
        if (engine != null) PreviewPicture(engine, Modifier.fillMaxSize(), playing)
        Canvas(Modifier.fillMaxSize()) {
            val a = art.value
            val whole = IntSize(this.size.width.toInt(), this.size.height.toInt())
            // Over a video there is only the shade. The artwork has it painted in, so at rest there is one layer.
            if (a < 1) drawImage(dark, dstSize = whole, alpha = shade.value * (1 - a), filterQuality = FilterQuality.Low)
            if (a > 0) {
                val n = now; val o = old; val f = fade.value
                if (n == null || f < 1f) { if (o != null) drawImage(o, dstSize = whole, alpha = a, filterQuality = FilterQuality.Low) else drawRect(Ink.ground, alpha = a) }
                if (n != null) drawImage(n, dstSize = whole, alpha = a * f, filterQuality = FilterQuality.Low)
            }
        }
    }
}

/** The picture filling the screen from its top, with the shade over it, as one solid image held by the graphics chip. */
private fun shaded(b: Bitmap?, shade: Bitmap): ImageBitmap {
    val w = b?.width?.coerceIn(240, 1280) ?: 240; val h = w * 9 / 16
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val whole = android.graphics.Rect(0, 0, w, h); val smooth = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
    android.graphics.Canvas(out).apply {
        drawColor(Ink.ground.toArgb())
        if (b != null) {
            val k = maxOf(w.toFloat() / b.width, h.toFloat() / b.height)
            val x = (w - b.width * k) / 2
            drawBitmap(b, null, android.graphics.RectF(x, 0f, x + b.width * k, b.height * k), smooth)
        }
        drawBitmap(shade, null, whole, smooth)
    }
    out.setHasAlpha(false)
    return (out.copy(Bitmap.Config.HARDWARE, false) ?: out).asImageBitmap()
}

/** Both shades in one small picture, stretched over the screen. */
private fun shadeOf(left: Boolean, mirrored: Boolean): ImageBitmap {
    val w = if (left) 96 else 2; val h = 136
    fun mix(at: Float, vararg stops: Pair<Float, Float>): Float {
        val n = stops.indexOfFirst { at <= it.first }.coerceAtLeast(1)
        val (x0, y0) = stops[n - 1]; val (x1, y1) = stops[n]
        return y0 + (y1 - y0) * ((at - x0) / (x1 - x0)).coerceIn(0f, 1f)
    }
    val px = IntArray(w * h) { i ->
        val down = mix((i / w + .5f) / h, 0f to .55f, .3f to .22f, .52f to .42f, .76f to .72f, 1f to .95f)
        val side = if (left) mix(((if (mirrored) w - 1 - i % w else i % w) + .5f) / w, 0f to .82f, .6f to 0f, 1f to 0f) else 0f
        ((1 - (1 - down) * (1 - side)) * 255 + .5f).toInt() shl 24 or 0x05090E
    }
    return android.graphics.Bitmap.createBitmap(px, w, h, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** As large as fits on one line; the longest names take two. */
@Composable
fun BigTitle(text: String, max: Dp, modifier: Modifier = Modifier, largest: Int = 74, center: Boolean = false) {
    val measurer = rememberTextMeasurer()
    val width = with(LocalDensity.current) { max.roundToPx() }
    val size = remember(text, width, largest) {
        // Width grows with size, so measuring once is enough.
        val at = measurer.measure(text, Type.display(largest), maxLines = 1, softWrap = false).size.width
        listOf(74, 64, 54, 46, 40).firstOrNull { it <= largest && it < 74 && at.toFloat() * it / largest <= width }
    }
    Text(text, modifier.widthIn(max = max), style = Type.display(size ?: 38), maxLines = if (size == null) 2 else 1, overflow = TextOverflow.Ellipsis, textAlign = if (center) TextAlign.Center else TextAlign.Start)
}

/** Left and right end at the ends of a group. Up and down lead where they are told to, or to whatever is nearest. */
fun Modifier.stay(up: FocusRequester? = null, down: FocusRequester? = null) = focusProperties {
    onExit = {
        when (requestedFocusDirection) {
            FocusDirection.Left, FocusDirection.Right -> cancelFocusChange()
            FocusDirection.Up -> up?.requestFocus()
            FocusDirection.Down -> down?.requestFocus()
            else -> Unit
        }
    }
}

private val Still = object : BringIntoViewSpec { override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = 0f }

/** A line of cards. Null means still loading. */
@Composable
fun <T> Dock(
    memory: ScreenMemory, id: String, items: List<T>?, key: (T) -> String, modifier: Modifier = Modifier, height: Dp = DockHeight, start: Int = 0,
    enter: FocusRequester = remember { FocusRequester() }, above: FocusRequester? = null, card: @Composable (item: T, key: String, onFocus: () -> Unit) -> Unit,
) = Box(modifier.height(height).fillMaxWidth()) {
    if (items == null) Loader()
    else key(id) { Appear(Unit, dx = 14.dp, modifier = Modifier.fillMaxSize()) {
        val state: LazyListState = memory.list("dock/$id")
        var at by remember { mutableIntStateOf(memory.values["dock/$id"] as Int? ?: start.also { if (it > 0) state.requestScrollToItem(maxOf(0, it - 1)) }) }
        val speed = remember { floatArrayOf(0f) }
        LaunchedEffect(at) {
            if (memory.values["dock/$id"] == at) return@LaunchedEffect
            memory.values["dock/$id"] = at
            val goal = maxOf(0, at - 1)
            fun place() = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == goal }?.offset
            val from = place()
            if (from == null) { state.animateScrollToItem(goal); return@LaunchedEffect }
            // The cards change width on the way, so each step is measured from where the card really is.
            state.scroll { animate(from.toFloat(), 0f, speed[0], Follow) { v, s -> speed[0] = s; place()?.let { scrollBy(it - v) } } }
        }
        CompositionLocalProvider(LocalBringIntoViewSpec provides Still) {
            LazyRow(
                Modifier.fillMaxSize().stay(up = above).focusRestorer(enter).focusGroup(), state, contentPadding = PaddingValues(horizontal = Side),
                horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(items, key = { _, it -> key(it) }) { n, it ->
                    Box(if (n == at.coerceIn(0, items.lastIndex)) Modifier.focusRequester(enter) else Modifier) { card(it, "$id/${key(it)}") { at = n } }
                }
            }
        }
    } }
}

/** Opens up while it has focus. [tall] cards rest as posters and turn into the wide picture on the way. */
@Composable
fun DockCard(
    memory: ScreenMemory, key: String, image: Any?, wide: String?, title: String, onClick: () -> Unit, onFocus: () -> Unit,
    progress: Float? = null, tall: Boolean = false, onLongClick: (() -> Unit)? = null, initial: Boolean = false, content: (@Composable BoxScope.() -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    val f = animateFloatAsState(if (open) 1f else 0f, Follow, label = "open")
    val moving by remember { derivedStateOf { f.value > 0f } }
    Focusable(memory, key, onClick, Modifier.onFocusChanged { open = it.hasFocus }, onLongClick, onFocus, initial, scale = 1f, shape = corner(15.dp), ringWidth = 2.5.dp, lift = false) {
        Box(
            // Read while measuring: the card grows without being built again for each step.
            Modifier.layout { inside, _ ->
                val w = lerp(if (tall) 54.dp else 104.dp, OpenWidth, f.value).roundToPx(); val h = lerp(if (tall) 81.dp else 66.dp, OpenHeight, f.value).roundToPx()
                inside.measure(Constraints.fixed(w, h)).let { layout(w, h) { it.place(0, 0) } }
            },
        ) {
            if (content != null) content()
            else {
                Picture(full(if (tall) image else wide ?: image), title, Modifier.fillMaxSize(), high = wide == null)
                if (tall && wide != null && (open || moving)) AsyncImage(full(wide), null, Modifier.fillMaxSize().graphicsLayer { alpha = f.value.coerceIn(0f, 1f) }, contentScale = ContentScale.Crop)
            }
            if (progress != null && progress > 0) Bar(progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(9.dp), 3.dp)
        }
    }
}

/** Loaded once at the size of an open card, whatever size it has at that moment. */
@Composable
private fun full(url: Any?): Any? {
    if (url == null || url == "") return null
    val context = LocalContext.current
    val density = LocalDensity.current
    return remember(url) { with(density) { ImageRequest.Builder(context).data(url).size(OpenWidth.roundToPx(), OpenHeight.roundToPx()).scale(Scale.FILL).crossfade(220).build() } }
}

/** Words above the dock that choose what it holds. */
@Composable
fun Chips(memory: ScreenMemory, ids: List<String>, chosen: String, current: FocusRequester, name: @Composable (String) -> String, onChoose: (String) -> Unit, modifier: Modifier = Modifier, onClick: (String) -> Unit = {}) {
    val state = memory.list("chips")
    remember(memory) { ids.indexOf(chosen).takeIf { it > 2 && state.firstVisibleItemIndex == 0 }?.let { state.requestScrollToItem(it - 1) } }
    if (Hand.touch) LaunchedEffect(chosen) { ids.indexOf(chosen).takeIf { it >= 0 }?.let { state.animateScrollToItem(maxOf(0, it - 1)) } }
    Pivoted(.3f) {
        LazyRow(
            modifier.fillMaxWidth().stay().focusGroup(), state,
            contentPadding = PaddingValues(horizontal = if (Hand.phone) Side else Side - 13.dp), horizontalArrangement = Arrangement.spacedBy(if (Hand.phone) 8.dp else 4.dp),
        ) {
            itemsIndexed(ids, key = { _, it -> it }) { _, id ->
                Chip(memory, "chip/$id", name(id), id == chosen, if (id == chosen) Modifier.focusRequester(current) else Modifier, { if (Hand.touch) onChoose(id); onClick(id) }) { onChoose(id) }
            }
        }
    }
}

@Composable
private fun Chip(m: ScreenMemory, key: String, text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit, onSelect: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    if (focused) LaunchedEffect(Unit) { delay(160); onSelect() }
    Focusable(m, key, onClick, modifier.onFocusChanged { focused = it.hasFocus }, scale = 1f, shape = CircleShape, ring = false) { f ->
        // On a phone these are the same buttons as all others, the chosen one filled.
        if (Hand.phone) Words(text, Modifier.glass().wash(if (selected) Ink.hi else Color(0x00FFFFFF)).padding(horizontal = 16.dp, vertical = 13.dp), Type.label, if (selected) Ink.onHi else Ink.text)
        else Words(text, Modifier.wash(if (f) Ink.hi else Color(0x00FFFFFF)).padding(horizontal = 13.dp, vertical = if (Hand.touch) 12.dp else 6.dp), Type.label, if (f) Ink.onHi else if (selected) Ink.text else Color(0xC7FFFFFF))
    }
}

/** A round button with only a picture on it. */
@Composable
fun RoundButton(m: ScreenMemory, key: String, icon: ImageVector, label: String, small: Boolean = false, tint: androidx.compose.ui.graphics.Color? = null, onClick: () -> Unit) =
    Focusable(m, key, onClick, scale = 1.05f, shape = CircleShape, ring = false) { f ->
        Box(Modifier.size(if (Hand.touch && !small) 44.dp else 38.dp).buttonGlass().wash(if (f) Ink.hi else Color(0x00FFFFFF)), Alignment.Center) { Sign(icon, label, 19.dp, tint ?: if (f) Ink.onHi else Ink.text) }
    }

@Composable
fun Clock(modifier: Modifier = Modifier) = Text(clock(minuteClock()), modifier.padding(top = 27.dp, end = 40.dp), style = Type.label)
