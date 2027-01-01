package xyz.marclopez.stream.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.marclopez.stream.Bell
import xyz.marclopez.stream.Prefs
import xyz.marclopez.stream.R
import xyz.marclopez.stream.Updates

/** A card shown once over the home screen: what an update brought, or, on request, what the next one brings. Somebody new meets the [Helper] instead. */
enum class Hint { NEWS, UPDATE, STEPS, DONE }

/** What the card of an update under way can be told. The first is the chosen one. */
enum class StepAnswer { CANCEL, NEXT, NOT_NOW, RETRY, CLOSE }
fun answers(s: Updates.State): List<StepAnswer> = when {
    s is Updates.State.Stopped || s is Updates.State.Working && s.late -> listOf(StepAnswer.RETRY, StepAnswer.CLOSE)
    s is Updates.State.Working && s.step == Updates.Step.LOAD -> listOf(StepAnswer.CANCEL)
    s is Updates.State.Working && s.step == Updates.Step.YES -> listOf(StepAnswer.NEXT, StepAnswer.NOT_NOW)
    else -> emptyList()
}

/** Whether the version the viewer wanted is the one that runs now. */
fun renewed(wanted: String, installed: String) = wanted.isNotEmpty() && wanted == installed

/** The version whose news the card tells. Change it only together with [news]. */
const val NEWS = "3.3.1"

/** What to show, if anything. [tips] is "due" for somebody new, "done" afterwards; [news] is the last version told about. */
fun hintDue(tips: String, news: String): Hint? = when {
    tips == "done" && news != NEWS -> Hint.NEWS
    else -> null
}

/** Takes the remote's keys itself while a card is open, so that nothing underneath loses its place. */
class Hints(private val prefs: Prefs, private val nav: Navigator, val updates: Updates? = null, private val scope: CoroutineScope? = null) {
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
    val now: Hint? get() = open?.takeIf { it != Hint.STEPS || updates?.state.let { s -> s is Updates.State.Working || s is Updates.State.Stopped } }?.takeIf { nav.stack.lastOrNull()?.route.let { it == Route.Main || it == Route.Settings } }

    fun show(h: Hint) { open = h; more = false; shownAt = System.currentTimeMillis() }
    fun close() {
        when (open) {
            Hint.NEWS -> prefs.news = NEWS
            Hint.DONE -> { prefs.news = NEWS; prefs.updating = "" }
            Hint.STEPS -> when ((updates?.state as? Updates.State.Working)?.step) {
                // Too short to stop.
                Updates.Step.CHECK -> return
                // In Android's hands: it goes on without the card.
                Updates.Step.ANDROID, Updates.Step.INSTALL -> if ((updates?.state as? Updates.State.Working)?.late == true) updates.drop()
                else -> updates?.drop()
            }
            else -> Unit
        }
        open = null
    }
    /** A touch beside the card, which may be a stray one. */
    fun outside() { if (open != Hint.STEPS || updates?.state is Updates.State.Stopped) close() }
    /** The update under way. */
    fun steps() = show(Hint.STEPS)
    /** Other answers are on the card now, and OK may have been meant for the ones before. */
    fun turned() { more = false; shownAt = System.currentTimeMillis() }
    fun answer(a: StepAnswer?) { when (a) {
        StepAnswer.NEXT, StepAnswer.RETRY -> { val u = updates; scope?.launch { u?.next() } }
        null -> Unit
        else -> close()
    } }
    private fun step(n: Int) = answer(updates?.let { answers(it.state) }?.getOrNull(n))
    fun offer(found: Updates.State.Found, onAccept: () -> Unit) { offer = found; accept = onAccept; show(Hint.UPDATE) }
    fun first() { if (open == Hint.STEPS) return step(0); val go = accept.takeIf { open == Hint.UPDATE }; close(); go?.invoke() }
    fun second() { if (open == Hint.STEPS) return step(1); if (open == Hint.DONE) return; val help = open != Hint.UPDATE; close(); if (help) onMore() }

    private val two get() = when (now) { Hint.DONE -> false; Hint.STEPS -> updates?.let { answers(it.state).size > 1 } == true; else -> true }

    fun key(e: KeyEvent, rtl: Boolean): Boolean {
        if (e.type == KeyEventType.KeyUp) return (swallow == e.key).also { if (it) swallow = null }
        if (e.key == swallow) return true // still held
        if (now == null) return false
        val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
        when {
            // It may have appeared in the very moment OK was pressed for something else.
            ok -> if (System.currentTimeMillis() - shownAt > 600) { if (more) second() else first() }
            e.key == Key.Back || e.key == Key.Escape -> close()
            e.key == Key.DirectionLeft -> more = rtl && two
            e.key == Key.DirectionRight -> more = !rtl && two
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
    val app = LocalApp.current
    val hints = remember {
        // Somebody who had a profile before this card existed is not new.
        if (prefs.tips.isEmpty()) prefs.tips = if (newcomer) "due" else "done"
        val installed = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
        if (!renewed(prefs.updating, installed) && !app.updates.working) prefs.updating = ""
        Hints(prefs, nav, app.updates, app.scope)
    }
    // Android may be at work on it right now. Then this is not the new version yet.
    val fresh = prefs.updating.isNotEmpty() && app.updates.state !is Updates.State.Working
    val due = if (fresh) Hint.DONE else hintDue(prefs.tips, prefs.news)
    val home = ready && nav.stack.lastOrNull()?.route == Route.Main
    // A moment to arrive, and for a start on the last channel to take over.
    LaunchedEffect(due, home) { if (due != null && home) { delay(900); if (due == Hint.DONE) Bell.seen(app); hints.show(due) } }
    return hints
}

private class Tip(val icon: ImageVector?, val title: String, val text: String)

@Composable private fun tip(icon: ImageVector, title: Int, text: Int) = Tip(icon, stringResource(title), stringResource(text))

@Composable private fun news() = listOfNotNull(tip(Ph.Record, R.string.record_list, R.string.h_recordrow), if (Hand.touch) tip(Ph.Save, R.string.keep, R.string.h_save_ph) else null, tip(Ph.Again, R.string.backup, R.string.backup_desc), if (Hand.touch) tip(Ph.Sound, R.string.h_radio, R.string.h_radio_ph) else null)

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
        Box(Modifier.fillMaxSize().background(if (corner) Brush.horizontalGradient(.4f to Color.Transparent, 1f to Color(0x99000000)) else SolidColor(Color(0x73000000))).pointerInput(now) { detectTapGestures { hints.outside() } })
        val shape = corner(28.dp)
        if (!Hand.touch) Box(Modifier.focusRequester(self).focusable())
        Column(
            Modifier.align(if (corner) Alignment.BottomEnd else if (Hand.phone) Alignment.BottomCenter else Alignment.Center)
                .then(if (Hand.touch) Modifier.safeDrawingPadding() else Modifier)
                .padding(start = 10.dp, end = if (corner) 30.dp else 10.dp, top = 14.dp, bottom = if (corner) 72.dp else 6.dp)
                .widthIn(max = if (corner) 330.dp else 440.dp).then(if (Hand.phone) Modifier.fillMaxWidth() else Modifier)
                .pointerInput(Unit) { detectTapGestures { } }
                // The other styles have see-through panels, which are too thin over a full screen.
                .then(if (Look.style == Style.GLASS && now != Hint.DONE) Modifier else Modifier.clip(shape).background(Color(0xF2141417))).glass(28.dp)
                .verticalScroll(rememberScrollState()).padding(if (corner) 20.dp else 26.dp),
        ) {
            if (now == Hint.STEPS || now == Hint.DONE) return@Column StepsCard(hints, now == Hint.DONE)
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

/** [YOURS] waits for the viewer and does not turn, as nothing is at work. */
private enum class Mark { TODO, NOW, YOURS, DONE }

@Composable
private fun StepLine(mark: Mark, title: String, note: String? = null, below: @Composable () -> Unit = {}) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
    Box(Modifier.size(24.dp).then(when (mark) { Mark.DONE -> Modifier.clip(CircleShape).background(Color(0xFF34C759)); Mark.TODO -> Modifier.border(2.dp, Color(0x40FFFFFF), CircleShape); Mark.YOURS -> Modifier.border(7.dp, Color(0xFF35C5F4), CircleShape); Mark.NOW -> Modifier }), Alignment.Center) {
        if (mark == Mark.DONE) Sign(Ph.Check, null, 15.dp, Color.White) else if (mark == Mark.NOW) Spinner(size = 23.dp)
    }
    Column(Modifier.weight(1f)) {
        Text(title, style = Type.label, color = if (mark == Mark.TODO) Ink.soft else Ink.text)
        if (note != null) Text(note, Modifier.padding(top = 2.dp), style = Type.small, color = if (mark == Mark.TODO) Ink.soft else Color(0xC7FFFFFF))
        below()
    }
}

/** What Android's window looks like, more or less, with the answer that goes on. */
@Composable
private fun AndroidAsks(version: String) = Column(Modifier.padding(top = 10.dp).fillMaxWidth().clip(corner(14.dp)).background(Color(0xFFE9EEF6)).padding(14.dp)) {
    Text(stringResource(R.string.update_to, version), style = Type.small, color = Color(0xFF1B1B1F))
    Row(Modifier.padding(top = 8.dp).align(Alignment.End), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        val blue = Color(0xFF2F4F9E)
        Text(stringResource(R.string.cancel), style = Type.small, color = blue)
        Text(stringResource(R.string.up_update), Modifier.border(2.dp, Color(0xFFE0162F), corner(8.dp)).padding(horizontal = 9.dp, vertical = 4.dp), style = Type.small, color = blue)
    }
}

/** An update from the press to the new version. Android closes Stream in between, so that is said before. */
@Composable
private fun ColumnScope.StepsCard(hints: Hints, done: Boolean) {
    val app = LocalApp.current; val at = app.updates.state
    val installed = remember { app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty() }
    val work = at as? Updates.State.Working; val stopped = at as? Updates.State.Stopped
    val answers = if (done) emptyList() else answers(at)
    LaunchedEffect(answers) { hints.turned() }
    val scope = rememberCoroutineScope()
    // Its message may have come only after this card.
    if (done) DisposableEffect(Unit) { onDispose { Bell.seen(app) } }
    LifecycleResumeEffect(Unit) { scope.launch { app.updates.back() }; onPauseOrDispose { app.updates.left() } }
    val title = when { done -> stringResource(R.string.up_done, installed); stopped != null -> stringResource(R.string.up_stopped); else -> stringResource(R.string.update_to, work?.found?.version.orEmpty()) }
    Row(Modifier.padding(bottom = 18.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Ball(42.dp, tilt = if (rtl()) 9f else -9f); Text(title, style = Type.title) }
    if (stopped != null) {
        Text(stringResource(when (stopped.why) { Updates.Why.NET -> R.string.up_no_net; Updates.Why.ROOM -> R.string.err_full; Updates.Why.REFUSED -> R.string.up_refused; Updates.Why.BROKEN -> R.string.update_failed }), style = Type.body)
        Text(stringResource(R.string.up_still, installed), Modifier.padding(top = 6.dp), style = Type.body, color = Color(0xC7FFFFFF))
    } else Column(verticalArrangement = Arrangement.spacedBy(15.dp)) {
        val step = if (done) Updates.Step.entries.size else work?.step?.ordinal ?: 0
        fun mark(from: Updates.Step, to: Updates.Step = from) = when { step > to.ordinal -> Mark.DONE; step < from.ordinal -> Mark.TODO; else -> Mark.NOW }
        val load = mark(Updates.Step.LOAD); val size = work?.size ?: 0
        val mb = remember { java.text.NumberFormat.getNumberInstance().apply { minimumFractionDigits = 1; maximumFractionDigits = 1 } }
        StepLine(load, stringResource(R.string.up_load), if (load == Mark.NOW && size > 0) stringResource(R.string.up_size, mb.format((work?.done ?: 0) / 1e6), mb.format(size / 1e6)) else null) {
            if (load == Mark.NOW && size > 0) Bar((work?.done ?: 0).toFloat() / size, Modifier.padding(top = 9.dp).fillMaxWidth())
        }
        StepLine(mark(Updates.Step.CHECK), stringResource(R.string.up_check))
        StepLine(if (work?.step == Updates.Step.YES) Mark.YOURS else mark(Updates.Step.YES, Updates.Step.ANDROID), stringResource(R.string.up_yes), when (work?.step) { Updates.Step.YES -> stringResource(R.string.up_yes_now); Updates.Step.ANDROID -> stringResource(R.string.up_wait); else -> null }) {
            if (work?.step == Updates.Step.YES) AndroidAsks(work.found.version)
        }
        StepLine(mark(Updates.Step.INSTALL), stringResource(R.string.up_install), if (done) null else stringResource(if (work?.late == true) R.string.up_wait else R.string.up_closes))
    }
    if (done) {
        Spacer(Modifier.height(18.dp))
        if (app.prefs.news != NEWS) Tips(news()) else Text(stringResource(R.string.up_kept), style = Type.body, color = Color(0xC7FFFFFF))
    }
    val texts = if (done) listOf(stringResource(R.string.got_it) to hints::first) else answers.map { a -> stringResource(when (a) { StepAnswer.CANCEL -> R.string.cancel; StepAnswer.NEXT -> R.string.step_next; StepAnswer.NOT_NOW -> R.string.not_now; StepAnswer.RETRY -> R.string.retry; StepAnswer.CLOSE -> R.string.step_close }) to { hints.answer(a) } }
    if (texts.isEmpty()) return
    Spacer(Modifier.height(24.dp))
    if (Hand.phone) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { texts.forEachIndexed { n, (t, go) -> Answer(t, n == 0, Modifier.fillMaxWidth(), go) } }
    else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { texts.forEachIndexed { n, (t, go) -> Answer(t, (n == 1) == hints.more, Modifier, go) } }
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
