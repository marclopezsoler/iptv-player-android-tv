@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package xyz.marclopez.stream.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.animateContentSize
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.player.Engine
import xyz.marclopez.stream.source.Kind
import xyz.marclopez.stream.source.Problem

const val MULTI_MOST = 4

/** Where picture [i] of [n] goes, in parts of the screen: x, y, width, height. All keep the shape of a television. */
fun place(n: Int, i: Int): FloatArray = when (n) {
    1 -> floatArrayOf(0f, 0f, 1f, 1f)
    2 -> floatArrayOf(i * .5f, .25f, .5f, .5f)
    3 -> if (i == 0) floatArrayOf(0f, 1 / 6f, 2 / 3f, 2 / 3f) else floatArrayOf(2 / 3f, 1 / 6f + (i - 1) / 3f, 1 / 3f, 1 / 3f)
    else -> floatArrayOf(i % 2 * .5f, i / 2 * .5f, .5f, .5f)
}

/** The picture next to [i] in a direction, or null at the edge. */
fun beside(n: Int, i: Int, dx: Int, dy: Int): Int? {
    val a = place(n, i)
    fun mid(p: FloatArray) = p[0] + p[2] / 2 to p[1] + p[3] / 2
    val (x, y) = mid(a)
    return (0 until n).filter { k -> k != i && mid(place(n, k)).let { (u, v) -> if (dx != 0) (u - x) * dx > .1f else (v - y) * dy > .1f && kotlin.math.abs(u - x) < .1f } }
        .minByOrNull { k -> mid(place(n, k)).let { (u, v) -> kotlin.math.abs(u - x) + kotlin.math.abs(v - y) } }
}

private class Tile(val item: Item, val engine: Engine)
private enum class Over { NONE, BAR, PICK }

@Composable
fun MultiScreen(start: List<Item>) {
    val app = LocalApp.current
    val repo = app.repo
    val nav = LocalNav.current
    val activity = LocalActivity.current!!
    val scope = rememberCoroutineScope()
    val tiles = remember { mutableStateListOf<Tile>() }
    var at by remember { mutableIntStateOf(0) }
    var heard by remember { mutableStateOf<Tile?>(null) }
    var full by remember { mutableStateOf(false) }
    var over by remember { mutableStateOf(Over.NONE) }
    var replacing by remember { mutableStateOf<Tile?>(null) }
    var adding by remember { mutableStateOf(false) }
    var says by remember { mutableStateOf<String?>(null) }
    var stir by remember { mutableIntStateOf(0) }
    var awake by remember { mutableStateOf(true) }
    var teach by remember { mutableIntStateOf(0) }
    val turn = remember { Mutex() }
    val limit = stringResource(R.string.multi_limit)
    val busy = stringResource(R.string.err_too_many)

    LaunchedEffect(stir) { awake = true; delay(5000); awake = false }
    LaunchedEffect(teach) { if (teach > 0) { delay(6000); teach = 0 } }
    LaunchedEffect(says) { if (says != null) { delay(7000); says = null } }

    fun listen(t: Tile?) { heard = t; tiles.forEach { it.engine.loud(it === t) } }
    fun remove(t: Tile) {
        val i = tiles.indexOf(t)
        if (i < 0) return
        t.engine.release(); tiles.removeAt(i)
        at = at.coerceIn(0, maxOf(0, tiles.lastIndex)); full = false
        if (heard === t) listen(tiles.getOrNull(at))
    }
    suspend fun add(item: Item, instead: Tile?) = turn.withLock {
        if (tiles.any { it.item.key == item.key && it.item.profileId == item.profileId }) return@withLock
        val spot = instead?.let { tiles.indexOf(it) }?.takeIf { it >= 0 }
        // The old one goes first: an account may allow no more than are open already.
        if (instead != null) remove(instead)
        if (tiles.size >= MULTI_MOST) return@withLock
        val owner = repo.profile(item.profileId) ?: return@withLock
        adding = true
        val no = repo.room(owner, tiles.count { it.item.profileId == owner.id })
        adding = false
        if (no != null) { says = if (no is Refusal.Limit) limit.format(no.most) else busy; return@withLock }
        val stream = repo.playChannel(owner, item)
        val e = Engine(activity, app.http, app.prefs, small = true).also { it.preview = true }
        e.onRefused = { app.scope.launch { val why = repo.whyRefused(owner); activity.runOnUiThread { if (e.problem != null) e.problem = why } } }
        e.open(stream.urls, true, 0)
        val t = Tile(item, e)
        val place = spot ?: tiles.size
        tiles.add(minOf(place, tiles.size), t)
        at = tiles.indexOf(t); stir++
        if (heard == null) listen(t)
        // One channel alone is only the beginning.
        if (tiles.size == 1) over = Over.BAR else teach++
    }
    LaunchedEffect(Unit) { start.forEach { add(it, null) }; if (tiles.isEmpty()) over = Over.PICK }

    val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false; tiles.forEach { it.engine.onRefused = {}; it.engine.release() } } }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) nav.pop() }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
    }
    fun back() {
        when {
            over != Over.NONE -> { over = Over.NONE; replacing = null; if (tiles.isEmpty() && !adding) nav.pop() }
            full -> full = false
            else -> nav.pop()
        }
    }
    BackHandler { back() }

    val root = remember { FocusRequester() }
    LaunchedEffect(over) { if (over == Over.NONE) { withFrameNanos { }; runCatching { root.requestFocus() } } }
    val pressed = remember { booleanArrayOf(false) }
    fun ok() {
        val t = tiles.getOrNull(at)
        when {
            t == null -> over = Over.PICK
            t.engine.problem != null -> over = Over.BAR
            heard !== t -> listen(t)
            tiles.size > 1 -> full = !full
            else -> over = Over.BAR
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { e ->
        val down = e.type == KeyEventType.KeyDown
        if (down) stir++
        if (over != Over.NONE) return@onPreviewKeyEvent false
        val n = tiles.size
        when (e.key) {
            Key.DirectionCenter, Key.Enter -> {
                if (down && e.nativeKeyEvent.repeatCount == 0) pressed[0] = true
                else if (down && e.nativeKeyEvent.isLongPress && pressed[0]) { pressed[0] = false; over = Over.BAR }
                else if (!down && pressed[0]) { pressed[0] = false; ok() }
            }
            Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown -> if (down && n > 0) {
                val dx = if (e.key == Key.DirectionLeft) -1 else if (e.key == Key.DirectionRight) 1 else 0
                val dy = if (e.key == Key.DirectionUp) -1 else if (e.key == Key.DirectionDown) 1 else 0
                val to = if (full) null else beside(n, at, dx, dy)
                if (to != null) at = to else if (dy == 1) over = Over.BAR
            }
            else -> return@onPreviewKeyEvent false
        }
        true
    }.focusRequester(root).focusable()) {
        val n = tiles.size
        tiles.forEachIndexed { i, t ->
            key(t) {
                val hidden = full && i != at
                val p = if (full) place(1, 0) else place(n, i)
                // A picture behind the large one keeps running, tucked away, so that it is there at once on the way back.
                val spot = if (hidden) Modifier.size(1.dp) else Modifier.offset(maxWidth * p[0], maxHeight * p[1]).size(maxWidth * p[2], maxHeight * p[3])
                Box(spot.background(Color.Black).then(if (Hand.touch && !hidden) Modifier.combinedClickable(remember { MutableInteractionSource() }, null, onLongClick = { at = i; stir++; over = Over.BAR }) { stir++; if (over != Over.NONE) over = Over.NONE else { at = i; ok() } } else Modifier)) {
                    PreviewPicture(t.engine, Modifier.fillMaxSize(), false)
                    if (!hidden) Status(t, n)
                    if (!full && n > 1 && awake && i == at && over != Over.PICK) Box(Modifier.fillMaxSize().border(3.dp, Ink.hi))
                    // The names go after a moment; the sign for whose sound it is stays.
                    val sounds = heard === t; val named = awake || t.engine.problem != null
                    if (!hidden && (named || sounds && !full && n > 1)) Row(
                        Modifier.align(Alignment.TopStart).padding(12.dp).clip(corner(8.dp)).background(Color(0xB3000000)).animateContentSize().padding(horizontal = 10.dp, vertical = 6.dp),
                        Arrangement.spacedBy(7.dp), Alignment.CenterVertically,
                    ) {
                        if (sounds) Sign(Ph.Sound, null, 15.dp, Ink.text)
                        if (named) Text(t.item.title, Modifier.widthIn(max = 220.dp), style = Type.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        if (adding) Loader(wait = 200)
        if (Hand.touch && over != Over.PICK) BackArrow(Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(start = 14.dp, top = 12.dp))
        when (over) {
            Over.NONE -> Unit
            Over.BAR -> {
                val m = remember { ScreenMemory() }
                val t = tiles.getOrNull(at)
                Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 26.dp).onPreviewKeyEvent { if (it.key == Key.DirectionUp) { if (it.type == KeyEventType.KeyDown) over = Over.NONE; true } else false }, Arrangement.spacedBy(12.dp)) {
                    if (n < MULTI_MOST) Pill(m, "add", stringResource(R.string.add_channel), { over = Over.PICK }, icon = Ph.Add, initial = true)
                    if (t != null) {
                        if (t.engine.problem != null) Pill(m, "retry", stringResource(R.string.retry), { t.engine.retry(); over = Over.NONE }, icon = Ph.Again)
                        Pill(m, "change", stringResource(R.string.change_channel), { replacing = t; over = Over.PICK }, icon = Ph.Swap, initial = n >= MULTI_MOST)
                        Pill(m, "remove", stringResource(R.string.remove_channel), { remove(t); over = if (tiles.isEmpty()) Over.PICK else Over.NONE }, icon = Ph.Close)
                    }
                }
            }
            Over.PICK -> Picker(Modifier.align(Alignment.CenterStart), ::back) { c -> val r = replacing; replacing = null; over = Over.NONE; scope.launch { add(c, r); if (tiles.isEmpty()) over = Over.PICK } }
        }
        if (!Hand.touch && teach > 0 && over == Over.NONE && n > 1 && !full && says == null) Toast(stringResource(R.string.multi_hint), Modifier.align(Alignment.BottomCenter))
        says?.let { Toast(it, Modifier.align(Alignment.BottomCenter)) }
    }
}

@Composable
private fun BoxScope.Status(t: Tile, n: Int) {
    val e = t.engine
    val problem = e.problem
    if (problem != null) Column(Modifier.fillMaxSize().background(Color.Black).padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(if (problem == Problem.UNSUPPORTED && n > 1) stringResource(R.string.multi_device) else problemText(problem), style = Type.label, color = Ink.soft, textAlign = TextAlign.Center)
    } else if (e.opening || e.soundOnly) Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
        if (e.opening) Spinner() else Logo(t.item, Modifier.size(110.dp, 76.dp).clip(corner(12.dp)))
    } else if (e.buffering) Loader(wait = 450)
}

/** One group of channels to choose from. */
private class Group(val profile: Profile, val category: Category?)

/** Channels of every profile on this TV: one from a provider can stand beside free ones. */
@Composable
private fun Picker(modifier: Modifier, onBack: () -> Unit, onPick: (Item) -> Unit) {
    val app = LocalApp.current
    val repo = app.repo
    val mine = LocalProfile.current
    var group by remember { mutableStateOf<Group?>(null) }
    val groups by produceState<List<Group>?>(null) {
        val all = repo.profiles().first()
        value = (all.filter { it.id == mine.id } + all.filter { it.id != mine.id }).flatMap { p ->
            val shut = repo.dao.shutCategories(p.id).first().filter { it.kind == Kind.LIVE }.map { it.remoteId }
            val favourites = if (repo.dao.favourites(p.id, Kind.LIVE).first().isEmpty()) emptyList() else listOf(Group(p, null))
            favourites + repo.dao.categoriesOnce(p.id, Kind.LIVE).filter { !it.hidden && it.remoteId !in shut }.map { Group(p, it) }
        }
    }
    val chosen = group
    val channels by produceState<List<Item>?>(null, chosen) {
        value = null
        if (chosen != null) value = if (chosen.category == null) repo.dao.favourites(chosen.profile.id, Kind.LIVE).first() else repo.dao.channels(chosen.profile.id, chosen.category.remoteId)
    }
    BackHandler(chosen != null) { group = null }
    val top = remember { ScreenMemory() }
    Column(modifier.fillMaxHeight().padding(26.dp).width(370.dp).glass(tone = .5f)) {
        Pill(top, "leave", stringResource(R.string.back), { if (group != null) group = null else onBack() }, Modifier.padding(start = 14.dp, top = 14.dp), icon = Ph.Back)
        Pivoted(.35f) {
            if (chosen == null) LazyColumn(Modifier.fillMaxSize(), top.list("groups"), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                itemsIndexed(groups.orEmpty()) { n, g ->
                    val owner = if (g.profile.login == Login.FREE) countryName(g.profile.base) else g.profile.name
                    if (n == 0 || groups!![n - 1].profile.id != g.profile.id) Text(owner, Modifier.padding(start = 12.dp, top = if (n == 0) 4.dp else 18.dp, bottom = 6.dp), style = Type.row)
                    val key = "${g.profile.id}/${g.category?.remoteId}"
                    Focusable(top, key, { top.pending = key; group = g }, Modifier.fillMaxWidth(), scale = 1.02f, ring = false, initial = n == 0) { f ->
                        Words(g.category?.label() ?: stringResource(R.string.favourites), Modifier.fillMaxWidth().wash(if (f) Ink.hi else Color(0x00FFFFFF)).padding(horizontal = 12.dp, vertical = 9.dp), Type.label, if (f) Ink.onHi else Ink.text)
                    }
                }
            } else {
                val m = remember(chosen) { ScreenMemory() }
                LazyColumn(Modifier.fillMaxSize().onPreviewKeyEvent { if (it.key == Key.DirectionLeft) { if (it.type == KeyEventType.KeyDown) group = null; true } else false }, contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    itemsIndexed(channels.orEmpty(), key = { _, c -> c.key }) { n, c ->
                        CompositionLocalProvider(LocalProfile provides chosen.profile) { ChannelRow(m, c.key, c, false, { onPick(c) }, null, initial = n == 0) }
                    }
                }
            }
        }
    }
}
