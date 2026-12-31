package xyz.marclopez.stream.ui

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.*
import xyz.marclopez.stream.Prefs
import xyz.marclopez.stream.R

/** How long a button may take to turn up, and in the player, where something has to begin first. */
const val LOST = 4000L
const val LOST_PLAYING = 8000L

val LocalHelper = staticCompositionLocalOf<Helper?> { null }

/** The cross of a card, as [Helper.chosen]. */
const val CROSS = -1

/** What the ball has on screen. */
sealed interface Shown {
    /** Offers the tour to somebody new. */
    data object Greet : Shown
    data object Menu : Shown
    data class Topic(val id: String) : Shown
    /** Goes through [list], one help at a time. */
    data class Walk(val list: List<Help>, val at: Int, val tour: Boolean) : Shown { val help get() = list[at]; val last get() = at == list.lastIndex }
    /** A shorter way for something done the long way round. */
    data class Tip(val help: Help) : Shown
    /** Says where to find it from now on. */
    data object Bye : Shown
}

/**
 * The ball: what it shows, and when it leaves the menu. It stands there once on each device, until the tour is over or the viewer
 * says no; afterwards it is found in the settings. Like [Hints] it takes the remote's keys itself.
 */
class Helper(private val prefs: Prefs, private val nav: Navigator, private val touch: Boolean, private val clock: () -> Long = System::currentTimeMillis) {
    init { if (prefs.ball.isEmpty()) prefs.ball = "menu" }

    var now by mutableStateOf<Shown?>(null); private set
    /** The chosen button or row. */
    var chosen by mutableIntStateOf(0); private set
    val inMenu get() = prefs.ball == "menu"
    /** Whether somebody new is still to be greeted. */
    val greets get() = prefs.tips == "due" && inMenu
    val step: Pointer? get() = (now as? Shown.Walk)?.help?.let { if (touch) it.phone else it.tv }
    /** Whether another device is synced with this one. */
    var synced: () -> Boolean = { false }
    /** Whether the menu is at the bottom of the screen. */
    var below: () -> Boolean = { true }
    /** Helps for what this device cannot do. */
    var without: Set<String> = emptySet()
    private val all get() = has?.let { helps(it, touch) }.orEmpty().filter { it.id !in without }
    /** What the step says. It names nothing that is not there. */
    val words: Int? get() = when ((now as? Shown.Walk)?.help?.id) {
        "menu" -> if (!touch && !below()) R.string.h_menu_tv_any else step?.text
        "pin" -> if (has?.channels == false) R.string.h_pin_films else step?.text
        // Older versions of Android ask before every update.
        "update" -> if (android.os.Build.VERSION.SDK_INT < 31) R.string.auto_update_tell else step?.text
        "remind" -> if (!touch && !synced()) R.string.h_remind_tv_alone else step?.text
        else -> step?.text
    }
    private var has: Has? = null
    private var here: String? = null
    private var before: List<Entry>? = null
    private var shownAt = 0L
    private var swallow: Key? = null
    /** Opens the news. */
    var onNews: () -> Unit = {}

    /** What the list of [Shown.Menu] or [Shown.Topic] offers. */
    val rows: List<String> get() = when (val s = now) {
        Shown.Menu -> { val t = all.map { it.topic }.distinct(); listOf("tour") + t.sortedByDescending { it == here } + "news" }
        is Shown.Topic -> helps(s.id).map { it.id }
        else -> emptyList()
    }
    /** Whether the card has a cross. On a TV only the lists need one: the others have a button for it. */
    val cross get() = now == Shown.Menu || now is Shown.Topic || touch && now != null && now != Shown.Bye
    fun helps(topic: String) = all.filter { it.topic == topic }

    private fun open(s: Shown) {
        if (now == null) { before = nav.stack.toList(); broken.clear() }
        own = nav.stack.lastOrNull(); now = s; chosen = 0; shownAt = clock(); places.clear(); plain = step?.at in broken; found = false; done = false; pressing = false
    }

    private val places = mutableStateMapOf<String, Rect>()
    /** The step cannot be shown, so it is only told, with nothing behind its card. */
    var plain by mutableStateOf(false); private set
    /** Screens that failed. They are not tried again until the help is opened anew. */
    private val broken = HashSet<Spot>()
    /** Where the thing to point at is on screen. Of several, the topmost. */
    val spot: Rect? get() = target?.let { places[it] }
    /** Which one that is. */
    val target: String? get() = places.entries.minWithOrNull(compareBy({ it.value.top }, { it.value.left }))?.key
    private var found by mutableStateOf(false)
    /** Whether the card can be shown: its place is known, or it has none. */
    val ready get() = step?.key == null || found || plain
    val patience get() = if (step?.at?.plays == true) LOST_PLAYING else LOST

    /** The viewer did what the step asks for. What came of it stays in view for a moment. */
    var done by mutableStateOf(false); private set
    private var pressing = false
    /** Whether the viewer is to try it now. */
    val waiting get() = now is Shown.Walk && !done && !plain && step?.act.let { it != null && it != Try.NONE }
    fun did(act: Try) { if (waiting && step?.act == act) done = true }
    /** Whether the button called [key] is the one to point at. [held]: holding it does something. */
    fun wants(key: String, held: Boolean): Boolean {
        val k = step?.key ?: return false
        return if (k == FIRST) held else if (k.endsWith("*")) key.startsWith(k.dropLast(1)) else k == key
    }
    fun report(key: String, at: Rect) { if (at.width > 0 && at.height > 0) { places[key] = at; found = true } else places.remove(key) }
    fun gone(key: String) { places.remove(key) }
    /** Its button did not turn up in time. */
    fun lost() { if (now !is Shown.Walk) return; if (!ready && clock() - shownAt >= patience) fail() }
    /** It cannot be shown here. It is told all the same: no step is left out. What was opened for it goes. */
    fun fail() { if (now !is Shown.Walk) return; plain = true; done = false; pressing = false; back(); place = null; kind = null; own = nav.stack.lastOrNull() }
    /** The screen [from] cannot do what it was opened for. One that is only on its way out has no say. */
    fun failed(from: Entry?) { val at = step?.at ?: return; if (from != null && from === place && at == kind) { broken += at; fail() } }
    /** The screen the step is on. */
    var place: Entry? = null; private set
    private var kind: Spot? = null
    /** Opens [route] on top of where the viewer was, at [tab] if it has several; [first] is where it begins. A player goes on for the next step. */
    fun visit(route: Route, tab: Tab? = null, first: Tab? = null) {
        val s = step ?: return
        if (s.at.plays && kind == s.at && nav.stack.lastOrNull() === place) return
        back(); kind = s.at
        val top = nav.top
        if (route != Route.Main || top.route != Route.Main || (top.memory.values["tab"] ?: first) != tab) {
            nav.push(route)
            if (tab != null) nav.top.memory.values["tab"] = tab
            if (s.section != null) { nav.top.memory.values["here"] = s.section; nav.top.memory.values["go"] = s.section }
        }
        place = nav.top; own = place
    }
    /** The screen that was on top after the last thing the ball did itself. */
    private var own: Entry? = null
    /**
     * Another screen is on top now. If neither the ball nor what the viewer was asked to try has opened it, it is something else, such as
     * a reminder's channel or a film from the phone: the ball steps aside and takes nothing back. If the screen it opened has only closed
     * itself, the ball goes on without it.
     */
    fun moved() {
        val top = nav.stack.lastOrNull()
        if (now == null || top === own) return
        if (now is Shown.Walk && own === place && before.orEmpty().any { it === top }) return fail()
        if (now is Shown.Walk && step?.act == Try.HOLD && top?.route.let { it is Route.Details || it is Route.Station }) return
        drop()
    }

    fun greet() = open(Shown.Greet)
    /** Somebody new has nothing to compare with, so the news count as told too. */
    private fun met() { if (prefs.tips == "due") { prefs.tips = "done"; prefs.news = NEWS } }
    /** [topic] is where the viewer is, and comes first. */
    fun menu(has: Has, topic: String? = null) { this.has = has; here = topic; open(Shown.Menu) }
    fun topic(id: String) = open(Shown.Topic(id))
    fun tour(has: Has) { met(); this.has = has; val l = tour(has, touch); if (l.isEmpty()) leave() else open(Shown.Walk(l, 0, true)) }
    fun show(h: Help) { val l = helps(h.topic).ifEmpty { listOf(h) }; open(Shown.Walk(l, l.indexOf(h).coerceAtLeast(0), false)) }
    fun tell(h: Help, has: Has) { this.has = has; if (h in helps(has, touch)) open(Shown.Tip(h)) }
    fun next() { val s = now as? Shown.Walk ?: return; if (!s.last) open(s.copy(at = s.at + 1)) else if (s.tour) leave() else end() }
    /** The step before. Its button stays chosen, for whoever wants to go back further. */
    fun prev() { val s = now as? Shown.Walk ?: return; if (s.at > 0) { open(s.copy(at = s.at - 1)); if (s.at > 1) chosen = 1 } }
    /** The buttons of a step, in order. */
    val buttons: List<String> get() = (now as? Shown.Walk)?.let { listOfNotNull("next", "prev".takeIf { _ -> it.at > 0 }, "close") }.orEmpty()
    fun no() = leave()
    /** One step back: from a topic to all of them, otherwise out. */
    fun out() = if (now is Shown.Topic) open(Shown.Menu) else close()
    /** Leaving the tour halfway is a no as well. */
    fun close() { if ((now as? Shown.Walk)?.tour == true || now == Shown.Greet) leave() else end() }
    /** Closed by the app, which says nothing about the viewer. */
    fun drop() { now = null; before = null; place = null; own = null }

    private fun leave() {
        met()
        back()
        if (!inMenu) return end()
        // Before the goodbye is read, so that it is not said twice.
        prefs.ball = "gone"; open(Shown.Bye)
    }
    private fun end() { back(); now = null; before = null; place = null; own = null }
    private fun back() { before?.let(nav::restore) }

    /** Chooses a row or a button of the card, as a finger does. */
    fun press(n: Int) {
        if (n == CROSS) return close()
        when (val s = now) {
            Shown.Greet -> if (n == 0) has?.let(::tour) ?: leave() else no()
            Shown.Menu -> when (val r = rows.getOrNull(n)) { null -> Unit; "tour" -> has?.let(::tour); "news" -> { end(); onNews() }; else -> topic(r) }
            is Shown.Topic -> helps(s.id).getOrNull(n)?.let(::show)
            is Shown.Walk -> when (buttons.getOrNull(n)) { "next" -> next(); "prev" -> prev(); "close" -> close() }
            is Shown.Tip -> if (n == 0) show(s.help) else close()
            Shown.Bye -> close()
            null -> Unit
        }
    }
    /** What the profile has, for the greeting. */
    fun know(h: Has) { has = h }
    val known get() = has

    fun key(e: KeyEvent, rtl: Boolean): Boolean {
        val center = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
        if (e.type == KeyEventType.KeyUp) {
            // Let go too soon to be held: then it was meant for the card.
            if (center && pressing) { pressing = false; if (!done) { if (clock() - shownAt > 600) press(chosen); return true } }
            return (swallow == e.key).also { if (it) swallow = null }
        }
        if (e.key == swallow) return true // still held
        val s = now ?: return false
        if (ready && !plain && s is Shown.Walk) when (step?.act) {
            Try.HOLD -> if (center && (pressing || !done)) { if (e.nativeKeyEvent.repeatCount == 0) pressing = true; return !pressing }
            Try.UP_DOWN -> if (e.key == Key.DirectionUp || e.key == Key.DirectionDown) return false
            Try.LEFT -> if (e.key == Key.DirectionLeft) return false
            Try.RIGHT -> if (e.key == Key.DirectionLeft || e.key == Key.DirectionRight) return false
            else -> Unit
        }
        if (done && e.key != Key.Back && e.key != Key.Escape) { swallow = e.key; return true }
        val list = s == Shown.Menu || s is Shown.Topic
        when (e.key) {
            // It may have appeared in the very moment OK was pressed for something else.
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> if (clock() - shownAt > 600) press(chosen)
            Key.Back, Key.Escape -> out()
            // Up and down reach the buttons of a step too: left and right may be what it wants tried.
            Key.DirectionUp -> if (list) chosen = (chosen - 1).coerceAtLeast(CROSS) else if (s is Shown.Walk) chosen = (chosen - 1).coerceAtLeast(0)
            Key.DirectionDown -> if (list) chosen = (chosen + 1).coerceAtMost(rows.lastIndex) else if (s is Shown.Walk) chosen = (chosen + 1).coerceAtMost(buttons.lastIndex)
            Key.DirectionLeft, Key.DirectionRight -> if (!list && s != Shown.Bye) chosen = (chosen + if ((e.key == Key.DirectionRight) != rtl) 1 else -1).coerceIn(0, if (s is Shown.Walk) buttons.lastIndex else 1)
            Key.Tab -> Unit
            else -> return false
        }
        swallow = e.key
        return true
    }
}
