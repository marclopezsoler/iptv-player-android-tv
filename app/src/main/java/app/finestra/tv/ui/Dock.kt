@file:OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)

package app.finestra.tv.ui

import androidx.compose.animation.Crossfade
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
import coil3.request.crossfade
import kotlinx.coroutines.delay

/** Room the menu at the bottom of the screen takes. */
val MenuSpace = 62.dp
val DockHeight = 122.dp

/** Follows [value] once it has stopped changing, so sweeping along a row does not load everything on the way. */
@Composable
fun <T> settled(value: T, millis: Long = 260): T {
    var v by remember { mutableStateOf(value) }
    LaunchedEffect(value) { if (v != value) { delay(millis); v = value } }
    return v
}

/** Artwork behind the whole screen. Without a wide picture the poster becomes a soft wash of its own colours. */
@Composable
fun Stage(wide: Any?, poster: String?, modifier: Modifier = Modifier.fillMaxSize(), left: Boolean = false, preview: Preview? = null) {
    val context = LocalContext.current
    val engine = preview?.engine
    val playing = engine != null && !engine.opening && !engine.soundOnly && engine.problem == null
    val art by animateFloatAsState(if (playing) 0f else 1f, tween(if (playing) 450 else 120), label = "art")
    val shade by animateFloatAsState(if (playing) .84f else 1f, tween(450), label = "shade")
    LocalBehind.current.Art(wide?.takeIf { it != "" } ?: poster)
    Box(modifier) {
        if (engine != null) PreviewPicture(engine, Modifier.fillMaxSize(), playing)
        Crossfade(wide to poster, Modifier.graphicsLayer { alpha = art }.background(Ink.ground), animationSpec = tween(300), label = "stage") { (w, p) ->
            if (w != null && w != "") AsyncImage(remember(w) { ImageRequest.Builder(context).data(w).crossfade(false).build() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
            else SoftBackdrop(p, Modifier.fillMaxSize(), alpha = .7f)
        }
        Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = shade }.drawBehind {
                val dark = Color(0xFF05090E)
                drawRect(Brush.verticalGradient(0f to dark.copy(alpha = .55f), .3f to dark.copy(alpha = .22f), .52f to dark.copy(alpha = .4f), 1f to dark.copy(alpha = .95f)))
                if (left) {
                    val from = if (layoutDirection == LayoutDirection.Rtl) size.width else 0f
                    drawRect(Brush.horizontalGradient(0f to dark.copy(alpha = .82f), .6f to Color.Transparent, startX = from, endX = size.width - from))
                }
            },
        )
    }
}

/** As large as fits on one line; the longest names take two. */
@Composable
fun BigTitle(text: String, max: Dp, modifier: Modifier = Modifier, largest: Int = 74, center: Boolean = false) {
    val measurer = rememberTextMeasurer()
    val width = with(LocalDensity.current) { max.roundToPx() }
    val size = remember(text, width, largest) {
        // Width grows with size, so measuring once is enough.
        val at = measurer.measure(text, Type.display(largest), maxLines = 1, softWrap = false).size.width
        listOf(74, 64, 54, 46, 40).firstOrNull { it <= largest && at.toFloat() * it / largest <= width }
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

/** A glass shelf of cards. The row moves itself, because cards change width as they gain focus. */
@Composable
fun <T> Dock(
    memory: ScreenMemory, id: String, items: List<T>, key: (T) -> String, modifier: Modifier = Modifier, height: Dp = DockHeight, start: Int = 0,
    enter: FocusRequester = remember { FocusRequester() }, above: FocusRequester? = null, card: @Composable (item: T, key: String, onFocus: () -> Unit) -> Unit,
) {
    val state: LazyListState = memory.list("dock/$id")
    var at by remember(id) { mutableIntStateOf(memory.values["dock/$id"] as Int? ?: start.also { if (it > 0) state.requestScrollToItem(maxOf(0, it - 1)) }) }
    LaunchedEffect(id, at) { if (memory.values["dock/$id"] != at) { memory.values["dock/$id"] = at; state.animateScrollToItem(maxOf(0, at - 1)) } }
    Box(modifier.padding(horizontal = Side).fillMaxWidth().height(height).glass(), Alignment.CenterStart) {
        CompositionLocalProvider(LocalBringIntoViewSpec provides Still) {
            LazyRow(
                Modifier.stay(up = above).focusRestorer(enter).focusGroup(), state, contentPadding = PaddingValues(horizontal = 15.dp),
                horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(items, key = { _, it -> key(it) }) { n, it ->
                    Box(if (n == at.coerceIn(0, items.lastIndex)) Modifier.focusRequester(enter) else Modifier) { card(it, "$id/${key(it)}") { at = n } }
                }
            }
        }
    }
}

/** Opens up while it has focus. [tall] cards rest as posters. */
@Composable
fun DockCard(
    memory: ScreenMemory, key: String, image: Any?, wide: String?, title: String, onClick: () -> Unit, onFocus: () -> Unit,
    progress: Float? = null, tall: Boolean = false, onLongClick: (() -> Unit)? = null, initial: Boolean = false, content: (@Composable BoxScope.() -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    val w by animateDpAsState(if (open) 168.dp else if (tall) 58.dp else 104.dp, tween(170, easing = Settle), label = "w")
    val h by animateDpAsState(if (open) 95.dp else if (tall) 87.dp else 82.dp, tween(170, easing = Settle), label = "h")
    Focusable(memory, key, onClick, Modifier.onFocusChanged { open = it.hasFocus }, onLongClick, onFocus, initial, scale = 1f, shape = RoundedCornerShape(15.dp), ringWidth = 2.5.dp, lift = false) {
        Box(Modifier.size(w, h)) {
            if (content != null) content()
            else Picture(if (open || !tall) wide ?: image else image, title, Modifier.fillMaxSize(), high = wide == null)
            if (progress != null && progress > 0) Bar(progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(9.dp), 3.dp)
        }
    }
}

/** Words above the dock that choose what it holds. */
@Composable
fun Chips(memory: ScreenMemory, ids: List<String>, chosen: String, current: FocusRequester, name: @Composable (String) -> String, onChoose: (String) -> Unit, modifier: Modifier = Modifier, onClick: (String) -> Unit = {}) {
    val state = memory.list("chips")
    remember(memory) { ids.indexOf(chosen).takeIf { it > 2 && state.firstVisibleItemIndex == 0 }?.let { state.requestScrollToItem(it - 1) } }
    Pivoted(.3f) {
        LazyRow(
            modifier.fillMaxWidth().stay().focusGroup(), state,
            contentPadding = PaddingValues(horizontal = Side + 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            itemsIndexed(ids, key = { _, it -> it }) { _, id ->
                Chip(memory, "chip/$id", name(id), id == chosen, if (id == chosen) Modifier.focusRequester(current) else Modifier, { onClick(id) }) { onChoose(id) }
            }
        }
    }
}

@Composable
private fun Chip(m: ScreenMemory, key: String, text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit, onSelect: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    if (focused) LaunchedEffect(Unit) { delay(160); onSelect() }
    Focusable(m, key, onClick, modifier.onFocusChanged { focused = it.hasFocus }, scale = 1f, shape = CircleShape, ring = false) { f ->
        Text(
            text, Modifier.background(glide(if (f) Color.White else Color(0x00FFFFFF))).padding(horizontal = 13.dp, vertical = 6.dp),
            style = Type.label, color = glide(if (f) Color.Black else if (selected) Ink.text else Color(0xC7FFFFFF)), maxLines = 1,
        )
    }
}

/** A round button with only a picture on it. */
@Composable
fun RoundButton(m: ScreenMemory, key: String, icon: ImageVector, label: String, onClick: () -> Unit) =
    Focusable(m, key, onClick, scale = 1.05f, shape = CircleShape, ring = false) { f ->
        Box(Modifier.size(38.dp).glass().background(glide(if (f) Color.White else Color(0x00FFFFFF))), Alignment.Center) { Icon(icon, label, Modifier.size(19.dp), tint = glide(if (f) Color.Black else Ink.text)) }
    }

@Composable
fun Clock(modifier: Modifier = Modifier) = Text(clock(minuteClock()), modifier.padding(top = 27.dp, end = 40.dp), style = Type.label)
