package xyz.marclopez.stream.ui

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.*
import xyz.marclopez.stream.Prefs

/** How long a button may take to turn up. */
const val LOST = 1500L

val LocalHelper = staticCompositionLocalOf<Helper?> { null }

/** What the ball has on screen. */
sealed interface Shown {
    /** Offers the tour to somebody new. */
    data object Greet : Shown
    data object Menu : Shown
    data class Topic(val id: String) : Shown
    /** Goes through [list], one help at a time. */
    data class Walk(val list: List<Help>, val at: Int, val tour: Boolean) : Shown { val help get() = list[at]; val last get() = at == list.lastIndex }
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
    private var has: Has? = null
    private var here: String? = null
    private var before: List<Entry>? = null
    private var shownAt = 0L
    private var swallow: Key? = null
    /** Opens the news. */
    var onNews: () -> Unit = {}

    /** What the list of [Shown.Menu] or [Shown.Topic] offers. */
    val rows: List<String> get() = when (val s = now) {
        Shown.Menu -> { val t = has?.let { helps(it, touch) }.orEmpty().map { it.topic }.distinct(); listOf("tour") + t.sortedByDescending { it == here } + "news" }
        is Shown.Topic -> helps(s.id).map { it.id }
        else -> emptyList()
    }
    fun helps(topic: String) = has?.let { helps(it, touch) }.orEmpty().filter { it.topic == topic }

    private fun open(s: Shown) { if (now == null) before = nav.stack.toList(); now = s; chosen = 0; shownAt = clock(); places.clear(); alone = false }

    private val places = mutableStateMapOf<String, Rect>()
    private var alone by mutableStateOf(false)
    /** Where the thing to point at is on screen. Of several, the topmost. */
    val spot: Rect? get() = places.values.minWithOrNull(compareBy({ it.top }, { it.left }))
    /** Whether the card can be shown: its place is known, or it has none. */
    val ready get() = step?.key == null || spot != null || alone
    /** Whether the button called [key] is the one to point at. [held]: holding it does something. */
    fun wants(key: String, held: Boolean): Boolean {
        val k = step?.key ?: return false
        return if (k == FIRST) held else if (k.endsWith("*")) key.startsWith(k.dropLast(1)) else k == key
    }
    fun report(key: String, at: Rect) { if (at.width > 0 && at.height > 0) places[key] = at else places.remove(key) }
    fun gone(key: String) { places.remove(key) }
    /** Its button did not turn up in time. The tour goes on without it; what was asked for is told all the same. */
    fun lost() { val s = now as? Shown.Walk ?: return; if (!ready && clock() - shownAt >= LOST) { if (s.tour) next() else alone = true } }
    /** Opens [route] on top of where the viewer was. */
    fun go(route: Route?, prepare: (ScreenMemory) -> Unit = {}) { back(); if (route != null) { nav.push(route); prepare(nav.top.memory) } }

    fun greet() = open(Shown.Greet)
    /** Somebody new has nothing to compare with, so the news count as told too. */
    private fun met() { if (prefs.tips == "due") { prefs.tips = "done"; prefs.news = NEWS } }
    /** [topic] is where the viewer is, and comes first. */
    fun menu(has: Has, topic: String? = null) { this.has = has; here = topic; open(Shown.Menu) }
    fun topic(id: String) = open(Shown.Topic(id))
    fun tour(has: Has) { met(); this.has = has; val l = tour(has, touch); if (l.isEmpty()) leave() else open(Shown.Walk(l, 0, true)) }
    fun show(h: Help) { val l = helps(h.topic).ifEmpty { listOf(h) }; open(Shown.Walk(l, l.indexOf(h).coerceAtLeast(0), false)) }
    fun next() { val s = now as? Shown.Walk ?: return; if (!s.last) open(s.copy(at = s.at + 1)) else if (s.tour) leave() else end() }
    fun no() = leave()
    /** Leaving the tour halfway is a no as well. */
    fun close() { if ((now as? Shown.Walk)?.tour == true || now == Shown.Greet) leave() else end() }
    /** Closed by the app, which says nothing about the viewer. */
    fun drop() { now = null; before = null }

    private fun leave() {
        met()
        back()
        if (!inMenu) return end()
        // Before the goodbye is read, so that it is not said twice.
        prefs.ball = "gone"; open(Shown.Bye)
    }
    private fun end() { back(); now = null; before = null }
    private fun back() { before?.let(nav::restore) }

    /** Chooses a row or a button of the card, as a finger does. */
    fun press(n: Int) {
        when (val s = now) {
            Shown.Greet -> if (n == 0) has?.let(::tour) ?: leave() else no()
            Shown.Menu -> when (val r = rows.getOrNull(n)) { null -> Unit; "tour" -> has?.let(::tour); "news" -> { end(); onNews() }; else -> topic(r) }
            is Shown.Topic -> helps(s.id).getOrNull(n)?.let(::show)
            is Shown.Walk -> if (n == 0) next() else close()
            Shown.Bye -> close()
            null -> Unit
        }
    }
    /** What the profile has, for the greeting. */
    fun know(h: Has) { has = h }
    val known get() = has

    fun key(e: KeyEvent, rtl: Boolean): Boolean {
        if (e.type == KeyEventType.KeyUp) return (swallow == e.key).also { if (it) swallow = null }
        if (e.key == swallow) return true // still held
        val s = now ?: return false
        val list = s == Shown.Menu || s is Shown.Topic
        when (e.key) {
            // It may have appeared in the very moment OK was pressed for something else.
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> if (clock() - shownAt > 600) press(chosen)
            Key.Back, Key.Escape -> if (s is Shown.Topic) open(Shown.Menu) else close()
            Key.DirectionUp -> if (list) chosen = (chosen - 1).coerceAtLeast(0)
            Key.DirectionDown -> if (list) chosen = (chosen + 1).coerceAtMost(rows.lastIndex)
            Key.DirectionLeft, Key.DirectionRight -> if (!list && s != Shown.Bye) chosen = if ((e.key == Key.DirectionRight) != rtl) 1 else 0
            Key.Tab -> Unit
            else -> return false
        }
        swallow = e.key
        return true
    }
}
