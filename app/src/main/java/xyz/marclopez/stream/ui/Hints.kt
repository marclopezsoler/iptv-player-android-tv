package xyz.marclopez.stream.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import xyz.marclopez.stream.Prefs
import xyz.marclopez.stream.R
import xyz.marclopez.stream.Updates

/** A card shown once over the home screen: what an update brought, or, on request, what the next one brings. Somebody new meets the [Helper] instead. */
enum class Hint { NEWS, UPDATE }

/** The version whose news the card tells. Change it only together with [news]. */
const val NEWS = "2.13.0"

/** What to show, if anything. [tips] is "due" for somebody new, "done" afterwards; [news] is the last version told about. */
fun hintDue(tips: String, news: String): Hint? = when {
    tips == "done" && news != NEWS -> Hint.NEWS
    else -> null
}

/** Takes the remote's keys itself while a card is open, so that nothing underneath loses its place. */
class Hints(private val prefs: Prefs, private val nav: Navigator) {
    private var open by mutableStateOf<Hint?>(null)
    /** The newer version on offer, and what "Update" does. */
    var offer: Updates.State.Found? = null; private set
    private var accept: () -> Unit = {}
    /** Has the ball show what is new. */
    var onMore: () -> Unit = {}
    /** Whether the second button is the chosen one: "Show me around", or "Cancel" for an update. */
    var more by mutableStateOf(false); private set
    /** Whether anything on screen has the focus. Without it no key arrives here at all. */
    var held by mutableStateOf(false)
    private var shownAt = 0L
    private var swallow: Key? = null
    /** Never over something playing, nor over a question. */
    val now: Hint? get() = open?.takeIf { nav.stack.lastOrNull()?.route.let { it == Route.Main || it == Route.Settings } }

    fun show(h: Hint) { open = h; more = false; shownAt = System.currentTimeMillis() }
    fun close() { if (open != Hint.UPDATE) prefs.news = NEWS; open = null }
    fun offer(found: Updates.State.Found, onAccept: () -> Unit) { offer = found; accept = onAccept; show(Hint.UPDATE) }
    fun first() { val go = accept.takeIf { open == Hint.UPDATE }; close(); go?.invoke() }
    fun second() { val help = open != Hint.UPDATE; close(); if (help) onMore() }

    fun key(e: KeyEvent, rtl: Boolean): Boolean {
        if (e.type == KeyEventType.KeyUp) return (swallow == e.key).also { if (it) swallow = null }
        if (e.key == swallow) return true // still held
        if (now == null) return false
        val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
        when {
            // It may have appeared in the very moment OK was pressed for something else.
            ok -> if (System.currentTimeMillis() - shownAt > 600) { if (more) second() else first() }
            e.key == Key.Back || e.key == Key.Escape -> close()
            e.key == Key.DirectionLeft -> more = rtl
            e.key == Key.DirectionRight -> more = !rtl
            e.key == Key.DirectionUp || e.key == Key.DirectionDown || e.key == Key.Tab -> Unit
            else -> return false
        }
        swallow = e.key
        return true
    }
}

/** To open the news again. */
val LocalHints = staticCompositionLocalOf<Hints> { error("hints") }

@Composable
fun rememberHints(prefs: Prefs, nav: Navigator, newcomer: Boolean, ready: Boolean): Hints {
    val hints = remember {
        // Somebody who had a profile before this card existed is not new.
        if (prefs.tips.isEmpty()) prefs.tips = if (newcomer) "due" else "done"
        Hints(prefs, nav)
    }
    val due = hintDue(prefs.tips, prefs.news)
    val home = ready && nav.stack.lastOrNull()?.route == Route.Main
    // A moment to arrive, and for a start on the last channel to take over.
    LaunchedEffect(due, home) { if (due != null && home) { delay(900); hints.show(due) } }
    return hints
}

private class Tip(val icon: ImageVector?, val title: String, val text: String)

@Composable private fun tip(icon: ImageVector, title: Int, text: Int) = Tip(icon, stringResource(title), stringResource(text))

@Composable private fun news() = listOf(tip(Ph.Info, R.string.ball_news, R.string.ball_news_desc), tip(Ph.Swap, R.string.move_out, R.string.move_out_desc))

@Composable
private fun Tips(list: List<Tip>, small: Boolean = false) = Column(verticalArrangement = Arrangement.spacedBy(if (small) 11.dp else 16.dp)) {
    for (t in list) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (t.icon != null) Sign(t.icon, null, if (small) 19.dp else 22.dp, Ink.text)
        Column { Text(t.title, style = Type.label); if (t.text.isNotEmpty()) Text(t.text, Modifier.padding(top = 2.dp), style = if (small) Type.small else Type.body, color = Color(0xC7FFFFFF)) }
    }
}

@Composable
fun HintCard(hints: Hints) {
    val now = hints.now ?: return
    BackHandler { hints.close() }
    val self = remember { FocusRequester() }
    if (!Hand.touch) LaunchedEffect(now, hints.held) { if (!hints.held) { delay(60); if (!hints.held) runCatching { self.requestFocus() } } }
    // On a TV the news keep to a corner. What was asked for gets the middle; on a phone everything stays near the thumb.
    val corner = now == Hint.NEWS && !Hand.touch
    Appear(now, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(if (corner) Brush.horizontalGradient(.4f to Color.Transparent, 1f to Color(0x99000000)) else SolidColor(Color(0x73000000))).pointerInput(now) { detectTapGestures { hints.close() } })
        val shape = corner(28.dp)
        if (!Hand.touch) Box(Modifier.focusRequester(self).focusable())
        Column(
            Modifier.align(if (corner) Alignment.BottomEnd else if (Hand.phone) Alignment.BottomCenter else Alignment.Center)
                .then(if (Hand.touch) Modifier.safeDrawingPadding() else Modifier)
                .padding(start = 10.dp, end = if (corner) 30.dp else 10.dp, top = 14.dp, bottom = if (corner) 72.dp else 6.dp)
                .widthIn(max = if (corner) 330.dp else 440.dp).then(if (Hand.phone) Modifier.fillMaxWidth() else Modifier)
                .pointerInput(Unit) { detectTapGestures { } }
                // The other styles have see-through panels, which are too thin over a full screen.
                .then(if (Look.style == Style.GLASS) Modifier else Modifier.clip(shape).background(Color(0xF2141417))).glass(28.dp)
                .verticalScroll(rememberScrollState()).padding(if (corner) 20.dp else 26.dp),
        ) {
            val offer = hints.offer?.takeIf { now == Hint.UPDATE }
            Row(Modifier.padding(bottom = if (corner) 13.dp else 18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                if (offer == null) Ball(if (corner) 34.dp else 42.dp, tilt = if (rtl()) 9f else -9f)
                Text(stringResource(R.string.new_in, offer?.version ?: NEWS), style = if (corner) Type.row else Type.title)
            }
            Tips(offer?.news?.map { Tip(null, it.first, it.second) } ?: news(), corner)
            if (offer != null) Text(stringResource(R.string.update_note), Modifier.padding(top = if (offer.news.isEmpty()) 0.dp else 18.dp), style = Type.small, color = Ink.soft)
            Spacer(Modifier.height(if (corner) 16.dp else 24.dp))
            val got = if (offer != null) stringResource(R.string.update_to, offer.version) else stringResource(R.string.got_it); val more = stringResource(if (offer != null) R.string.cancel else R.string.show_me)
            if (Hand.phone) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { Answer(got, true, Modifier.fillMaxWidth(), hints::first); Answer(more, false, Modifier.fillMaxWidth(), hints::second) }
            else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Answer(got, !hints.more, Modifier, hints::first); Answer(more, hints.more, Modifier, hints::second) }
        }
    }
}

/** Never takes the focus, which stays where it was below the card: [Hints.key] knows which one is [chosen]. */
@Composable
private fun Answer(text: String, chosen: Boolean, modifier: Modifier, onClick: () -> Unit) = Box(
    modifier.clip(CircleShape).wash(if (chosen) Ink.hi else Color(0x24FFFFFF)).then(if (Hand.touch) Modifier.clickable(remember { MutableInteractionSource() }, null, onClick = onClick) else Modifier.pointerInput(onClick) { detectTapGestures { onClick() } })
        .padding(horizontal = 20.dp, vertical = if (Hand.touch) 14.dp else 10.dp),
    Alignment.Center,
) { Text(text, style = Type.label, color = if (chosen) Ink.onHi else Ink.text, textAlign = TextAlign.Center) }

@Composable
fun rtl() = LocalLayoutDirection.current == LayoutDirection.Rtl
