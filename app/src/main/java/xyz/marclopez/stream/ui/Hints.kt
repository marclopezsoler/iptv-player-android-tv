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

/** A card shown once over the home screen: a few tips for somebody new, what an update brought, or, on request, what the next one brings. */
enum class Hint { TIPS, NEWS, UPDATE }

/** The version whose news the card tells. Change it only together with [news]. */
const val NEWS = "2.10.1"

/** What to show, if anything. [tips] is "due" for somebody new, "done" afterwards; [news] is the last version told about. */
fun hintDue(tips: String, news: String): Hint? = when {
    tips == "due" -> Hint.TIPS
    tips == "done" && news != NEWS -> Hint.NEWS
    else -> null
}

/** Takes the remote's keys itself while a card is open, so that nothing underneath loses its place. */
class Hints(private val prefs: Prefs, private val nav: Navigator) {
    private var open by mutableStateOf<Hint?>(null)
    /** The newer version on offer, and what "Update" does. */
    var offer: Updates.State.Found? = null; private set
    private var accept: () -> Unit = {}
    /** Whether the second button is the chosen one: "Learn more", or "Cancel" for an update. */
    var more by mutableStateOf(false); private set
    /** Whether anything on screen has the focus. Without it no key arrives here at all. */
    var held by mutableStateOf(false)
    private var shownAt = 0L
    private var swallow: Key? = null
    /** Never over something playing, nor over a question. */
    val now: Hint? get() = open?.takeIf { nav.stack.lastOrNull()?.route.let { it == Route.Main || it == Route.Settings } }

    fun show(h: Hint) { open = h; more = false; shownAt = System.currentTimeMillis() }
    /** Somebody new has nothing to compare with, so the news count as told too. */
    fun close() { if (open != Hint.UPDATE) { prefs.tips = "done"; prefs.news = NEWS }; open = null }
    fun offer(found: Updates.State.Found, onAccept: () -> Unit) { offer = found; accept = onAccept; show(Hint.UPDATE) }
    fun first() { val go = accept.takeIf { open == Hint.UPDATE }; close(); go?.invoke() }
    fun second() { val help = open != Hint.UPDATE; close(); if (help) nav.push(Route.Help) }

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

@Composable private fun hold() = tip(Ph.Heart, if (Hand.touch) R.string.tip_hold else R.string.tip_hold_ok, R.string.tip_hold_desc)
@Composable private fun last() = tip(Ph.Swap, R.string.tip_last, R.string.tip_last_desc)
@Composable private fun slide() = tip(Ph.Sun, R.string.tip_slide, R.string.tip_slide_desc)
@Composable private fun send() = tip(Ph.Cast, R.string.play_on_tv, R.string.tip_send_desc)
@Composable private fun lists() = tip(Ph.List, R.string.my_lists, R.string.news_lists_desc)
@Composable private fun tracks() = tip(Ph.Subtitles, R.string.audio_and_subtitles, R.string.news_tracks_desc)
@Composable private fun next() = tip(Ph.Next, R.string.next_episode, R.string.news_next_desc)
@Composable private fun own() = tip(Ph.Gear, R.string.tip_own, R.string.tip_own_desc)

@Composable private fun calendar() = tip(Ph.BellOn, R.string.calendar_title, if (Hand.touch) R.string.calendar_desc else R.string.calendar_tv)

@Composable private fun tips() = if (Hand.touch) listOf(hold(), slide(), send()) else listOf(hold(), last(), own())
@Composable private fun news() = listOf(if (Hand.touch) tip(Ph.Bell, R.string.remind_where, R.string.remind_desc) else tip(Ph.Grid, R.string.multiview, R.string.help_multi_desc), calendar(), tip(Ph.Cast, R.string.play_from_phone, R.string.arrive_desc))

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
    // On a TV the news keep to a corner. Somebody new gets the middle; on a phone everything stays near the thumb.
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
            Text(if (now == Hint.TIPS) stringResource(R.string.good_to_know) else stringResource(R.string.new_in, offer?.version ?: NEWS), Modifier.padding(bottom = if (corner) 13.dp else 18.dp), style = if (corner) Type.row else Type.title)
            Tips(if (now == Hint.TIPS) tips() else offer?.news?.map { Tip(null, it.first, it.second) } ?: news(), corner)
            if (offer != null) Text(stringResource(R.string.update_note), Modifier.padding(top = if (offer.news.isEmpty()) 0.dp else 18.dp), style = Type.small, color = Ink.soft)
            Spacer(Modifier.height(if (corner) 16.dp else 24.dp))
            val got = if (offer != null) stringResource(R.string.update_to, offer.version) else stringResource(R.string.got_it); val more = stringResource(if (offer != null) R.string.cancel else R.string.learn_more)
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

private class Topic(val id: String, val title: String, val tips: List<Tip>)

@Composable
private fun topics(): List<Topic> {
    val multi = stringResource(R.string.multiview)
    return listOf(
        Topic("live", stringResource(R.string.live), listOf(hold(), if (Hand.touch) slide() else last(), tip(Ph.Pause, R.string.help_pause, R.string.help_pause_desc), tip(Ph.Guide, R.string.guide, if (Hand.touch) R.string.help_guide_touch else R.string.help_guide_desc), calendar())),
        Topic("multi", multi, listOf(tip(Ph.Grid, R.string.multiview, R.string.help_multi_desc), tip(Ph.Up, R.string.make_big, R.string.help_hear_desc))),
        Topic("lists", stringResource(R.string.my_lists) + " · " + stringResource(R.string.favourites), listOf(lists(), tip(Ph.HeartOn, R.string.favourites, R.string.help_fav_desc), tip(Ph.Tv, R.string.your_channels, R.string.help_yours_desc))),
        Topic("films", stringResource(R.string.films) + " · " + stringResource(R.string.series), listOf(tracks(), next(), Tip(Ph.Skip, stringResource(R.string.speed), "0.75× – 2×"))),
        Topic("send", stringResource(if (Hand.touch) R.string.play_on_tv else R.string.play_from_phone), listOf(Tip(Ph.Cast, stringResource(if (Hand.touch) R.string.play_on_tv else R.string.play_from_phone),
            if (Hand.touch) stringResource(R.string.phone_help, stringResource(R.string.settings), stringResource(R.string.play_from_phone)) else stringResource(R.string.tv_help, stringResource(R.string.play_on_tv))))),
        Topic("sync", stringResource(R.string.sync), listOf(tip(Ph.Swap, R.string.sync, R.string.sync_help))),
        Topic("look", stringResource(R.string.appearance), listOf(own(), tip(Ph.Tune, R.string.edit_categories, R.string.help_cats_desc))),
        Topic("privacy", stringResource(R.string.privacy), listOf(tip(Ph.Lock, R.string.help_free, R.string.help_free_desc), tip(Ph.History, R.string.clear_history, R.string.clear_also), tip(Ph.Again, R.string.check_updates, R.string.check_note))),
    )
}

/** How to use the app, one short topic at a time. All of it is part of the app: nothing is loaded. */
@Composable
fun HelpScreen(m: ScreenMemory) {
    val topics = topics()
    var here by remember { mutableStateOf(m.values["here"] as String? ?: "live") }
    fun look(id: String) { here = id; m.values["here"] = id }
    val title = stringResource(R.string.how_to_use)
    if (Hand.phone) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Side).padding(top = 14.dp, bottom = 40.dp), Arrangement.spacedBy(10.dp)) {
            Text(title, Modifier.padding(bottom = 6.dp), style = Type.title)
            for (t in topics) Column(Modifier.fillMaxWidth().quiet(20.dp)) {
                Row(Modifier.fillMaxWidth().clickable(remember { MutableInteractionSource() }, null) { look(if (here == t.id) "" else t.id) }.padding(horizontal = 18.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(t.title, Modifier.weight(1f), style = Type.row)
                    Sign(if (here == t.id) Ph.Up else Ph.Down, null, 16.dp, Ink.soft)
                }
                if (here == t.id) Box(Modifier.padding(start = 18.dp, end = 18.dp, bottom = 20.dp, top = 2.dp)) { Tips(t.tips) }
            }
        }
        return
    }
    val names = remember { HashMap<String, FocusRequester>() }
    LaunchedEffect(Unit) { names[here]?.eventually { true } }
    Text(title, Modifier.padding(start = 34.dp, top = 20.dp), style = Type.title)
    Row(Modifier.fillMaxSize()) {
        // There is nothing to go into on the right: moving down the menu is all it takes.
        SideMenu(m, topics.map { it.id }, here, names, { id -> topics.first { it.id == id }.title }, Modifier, 22.dp, top = 66.dp, onLook = ::look, onEnter = {})
        val t = topics.first { it.id == here }
        Appear(t.id, dy = 10.dp, millis = 180, modifier = Modifier.weight(1f).padding(start = 18.dp, end = Side, top = 66.dp + TopSpace, bottom = 22.dp)) {
            Column(Modifier.widthIn(max = 620.dp).fillMaxWidth().quiet(22.dp).verticalScroll(rememberScrollState()).padding(28.dp)) {
                Text(t.title, Modifier.padding(bottom = 20.dp), style = Type.title)
                Tips(t.tips)
            }
        }
    }
}

@Composable
fun rtl() = LocalLayoutDirection.current == LayoutDirection.Rtl
