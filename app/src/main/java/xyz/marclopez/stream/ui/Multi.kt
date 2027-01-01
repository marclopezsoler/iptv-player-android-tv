@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package xyz.marclopez.stream.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.animateContentSize
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalResources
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
import xyz.marclopez.stream.source.SourceException

const val MULTI_MOST = 4

/**
 * Where picture [i] of [n] goes, in parts of the screen: x, y, width, height. All keep the shape of a television.
 * The first is the big one. A second lies over its corner; from three on the small ones stand in a row below.
 */
fun place(n: Int, i: Int): FloatArray {
    if (n == 2 && i == 1) return floatArrayOf(.735f, .72f, .24f, .24f)
    if (n < 3) return floatArrayOf(0f, 0f, 1f, 1f)
    val small = if (n == 3) .25f else 1 / 3f
    val big = 1 - small
    return if (i == 0) floatArrayOf(small / 2, 0f, big, big) else floatArrayOf((1 - small * (n - 1)) / 2 + (i - 1) * small, big, small, small)
}

/** The picture next to [i] in a direction, or null at the edge. */
fun beside(n: Int, i: Int, dx: Int, dy: Int): Int? = when {
    n < 2 -> null
    n == 2 -> if (i == 0 && dx + dy > 0) 1 else if (i == 1 && dx + dy < 0) 0 else null
    i == 0 -> if (dy > 0) n / 2 else null
    dy < 0 -> 0
    else -> (i + dx).takeIf { dx != 0 && it in 1 until n }
}

private class Tile(val owner: Profile, val item: Item, episode: Episode?, val engine: Engine) {
    var episode by mutableStateOf(episode)
    /** What follows [episode]. */
    var next by mutableStateOf<Episode?>(null)
    val live get() = item.kind == Kind.LIVE
    /** Stopped by the viewer. Read from what the engine shows, so that the screen follows. */
    val paused get() = !live && !engine.playing && !engine.buffering && !engine.opening && !engine.ended && engine.problem == null
    fun shows(p: Pick) = item.kind == p.item.kind && item.key == p.item.key && item.profileId == p.item.profileId && episode?.key == p.episode?.key
}
private enum class Over { NONE, MENU, PICK }
private class Act(val name: String, val icon: ImageVector, val run: () -> Unit)

@Composable
fun MultiScreen(start: List<Pick>) {
    val app = LocalApp.current
    val repo = app.repo
    val nav = LocalNav.current
    val activity = LocalActivity.current!!
    val scope = rememberCoroutineScope()
    val tiles = remember { mutableStateListOf<Tile>() }
    var at by remember { mutableIntStateOf(0) }
    var heard by remember { mutableStateOf<Tile?>(null) }
    /** The one watched alone; the others wait behind it, silent. */
    var alone by remember { mutableStateOf<Tile?>(null) }
    /** Whose sound it was before that. */
    var before by remember { mutableStateOf<Tile?>(null) }
    /** The place kept free while its channel is being changed, so that the others stay where they are. */
    var gap by remember { mutableStateOf<Int?>(null) }
    var over by remember { mutableStateOf(Over.NONE) }
    var replacing by remember { mutableStateOf<Tile?>(null) }
    var adding by remember { mutableStateOf(false) }
    var says by remember { mutableStateOf<String?>(null) }
    var stir by remember { mutableIntStateOf(0) }
    var awake by remember { mutableStateOf(true) }
    var teach by remember { mutableIntStateOf(0) }
    val turn = remember { Mutex() }
    val texts = LocalResources.current
    val limit = stringResource(R.string.multi_limit)
    val busy = stringResource(R.string.err_too_many)

    LaunchedEffect(stir) { awake = true; delay(5000); awake = false }
    LaunchedEffect(teach) { if (teach > 0) { delay(6000); teach = 0 } }
    LaunchedEffect(says) { if (says != null) { delay(7000); says = null } }

    // Opened by the ball to show something: that is not watching.
    val helper = LocalHelper.current
    val here = remember { nav.stack.lastOrNull() }
    val guided = remember { helper?.step?.at == Spot.MULTI && here === helper.place }
    if (guided) LaunchedEffect(tiles.any { it.engine.problem != null }) { if (tiles.any { it.engine.problem != null }) helper?.failed(here) }
    // The others go silent first: whoever still holds the sound when another asks for it is paused by Android.
    fun listen(t: Tile?) { heard = t; tiles.forEach { if (it !== t) it.engine.loud(false) }; t?.engine?.loud(true) }
    fun save(t: Tile) {
        if (guided) return
        val player = t.engine.player
        val length = player.duration
        if (t.live || length <= 0 || player.currentPosition <= 0) return
        val at = if (t.engine.ended) length else player.currentPosition
        val e = t.episode; val n = t.next; val p = t.owner.own
        app.scope.launch {
            if (e == null) repo.saveProgress(p, Kind.MOVIE, t.item.key, t.item.key, at, length)
            else repo.saveProgress(p, Kind.SERIES, e.key, t.item.key, at, length, e, n, nextIn(at, length, 1f, repo.dao.lead(p, t.item.key).first() ?: LEAD) != null)
        }
    }
    suspend fun open(t: Tile, from: Long?) {
        val e = t.episode; val p = t.owner
        if (app.keeper.blocks(p, null)) return t.engine.refuse(Problem.RECORDING)
        app.keeper.watch(tiles, p)
        if (t.live) return repo.playChannel(p, t.item).let { t.engine.open(it.urls, true, 0) }
        t.engine.prefer(repo.dao.chosen(p.own, t.item.kind, t.item.key))
        val at = from ?: repo.dao.progress(p.own, t.item.kind, e?.key ?: t.item.key)?.positionMs ?: 0
        t.engine.open((if (e == null) repo.playMovie(p, t.item) else repo.playEpisode(p, t.item, e)).urls, false, at)
        if (e != null) { val all = repo.dao.episodes(p.id, t.item.key); t.next = all.getOrNull(all.indexOfFirst { it.key == e.key } + 1)?.takeIf { it.key != e.key } }
    }
    fun follow(t: Tile) { val n = t.next ?: return; save(t); t.episode = n; t.next = null; scope.launch { open(t, 0) } }
    fun toggle(t: Tile) { val x = t.engine.player; if (t.engine.ended) { x.seekTo(0); x.play() } else if (x.playWhenReady) x.pause() else x.play() }
    fun remove(t: Tile) {
        val i = tiles.indexOf(t)
        if (i < 0) return
        save(t); t.engine.release(); tiles.removeAt(i)
        at = at.coerceIn(0, maxOf(0, tiles.lastIndex))
        if (alone != null) { alone = null; listen(before?.takeIf { it in tiles }) }
        // Whoever follows the big one takes its sound too.
        if (i == 0 || heard == null || heard === t) listen(tiles.firstOrNull())
    }
    fun enlarge(t: Tile) {
        val i = tiles.indexOf(t)
        if (i > 0) { tiles[i] = tiles[0]; tiles[0] = t }
        at = 0; listen(t)
    }
    fun watch(t: Tile) { at = tiles.indexOf(t); before = heard; alone = t; listen(t) }
    fun together() { alone = null; listen(before?.takeIf { it in tiles } ?: tiles.firstOrNull()) }
    suspend fun add(pick: Pick, instead: Tile?) = turn.withLock {
        val item = pick.item
        if (tiles.any { it.shows(pick) }) return@withLock
        val spot = instead?.let { tiles.indexOf(it) }?.takeIf { it >= 0 }
        // The old one goes first: an account may allow no more than are open already.
        val sounding = if (alone != null) before else heard
        if (instead != null) { remove(instead); gap = spot }
        try {
            if (tiles.size >= MULTI_MOST) return@withLock
            val owner = repo.profile(item.profileId) ?: return@withLock
            adding = true
            val no = repo.room(owner, tiles.count { it.item.profileId == owner.id })
            adding = false
            if (no != null) { says = if (no is Refusal.Limit) limit.format(no.most) else busy; return@withLock }
            val e = Engine(activity, app.http, app.prefs, small = true, tap = app.keeper::tap, store = repo::store).also { it.preview = true }
            e.onRefused = { app.scope.launch { val why = repo.whyRefused(owner); activity.runOnUiThread { if (e.problem != null) e.problem = why } } }
            val t = Tile(owner, item, pick.episode, e)
            open(t, pick.at)
            val place = spot ?: tiles.size
            tiles.add(minOf(place, tiles.size), t)
            gap = null
            at = tiles.indexOf(t); stir++
            // A changed channel takes over the sound only from the one it replaces.
            listen(if (sounding == null || sounding === instead) t else sounding.takeIf { it in tiles } ?: t)
            // One channel alone is only the beginning.
            if (tiles.size == 1) over = Over.MENU else teach++
        } finally { gap = null; adding = false }
    }
    LaunchedEffect(Unit) { start.forEach { add(it, null) }; if (tiles.isEmpty() && guided) helper?.failed(here); if (tiles.isEmpty()) over = Over.PICK else if (start.size > 1 && over == Over.MENU) over = Over.NONE }
    DisposableEffect(Unit) {
        val s = Showing({ tiles.isNotEmpty() }, { tiles.map { Pick(it.item, it.episode, if (it.live) null else it.engine.player.currentPosition) } }) { scope.launch { if (over == Over.MENU) over = Over.NONE; add(it, null) } }
        app.showing = s
        onDispose { if (app.showing === s) app.showing = null }
    }

    val view = LocalView.current
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false; app.keeper.unwatch(tiles); tiles.forEach { save(it); it.engine.onRefused = {}; it.engine.release() }; app.syncSoon() } }
    LaunchedEffect(Unit) { while (true) { delay(10_000); tiles.forEach { if (it.engine.playing) save(it) } } }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) nav.pop() }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
    }
    fun back() {
        when {
            over != Over.NONE -> { over = Over.NONE; replacing = null; if (tiles.isEmpty() && !adding) nav.pop() }
            alone != null -> together()
            else -> nav.pop()
        }
    }
    BackHandler { back() }

    val root = remember { FocusRequester() }
    val system = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    LaunchedEffect(over) { if (over == Over.NONE) { withFrameNanos { }; runCatching { root.requestFocus() } } }
    val pressed = remember { booleanArrayOf(false) }
    fun ok() {
        val t = tiles.getOrNull(at)
        when {
            // Nothing moves while a channel is being changed.
            gap != null -> Unit
            t == null -> over = Over.PICK
            alone == null || t.engine.problem != null -> over = Over.MENU
            // Watched alone a channel has nothing to choose from, and a film stops and goes on.
            !t.live -> toggle(t)
        }
    }
    fun hold() { if (alone?.live == false && gap == null) over = Over.MENU else ok() }

    // Where a film watched alone is, polled only while that is shown.
    var position by remember { mutableLongStateOf(0) }
    var length by remember { mutableLongStateOf(0) }
    var goal by remember { mutableStateOf<Long?>(null) }
    val strip = alone?.takeIf { !it.live && it.engine.problem == null && !it.engine.opening && over == Over.NONE && (awake || it.paused || it.engine.ended) }
    LaunchedEffect(strip) { while (strip != null) { position = strip.engine.player.currentPosition; length = maxOf(0, strip.engine.player.duration); delay(400) } }
    LaunchedEffect(goal) { goal?.let { delay(450); alone?.engine?.player?.seekTo(it); position = it; goal = null } }
    fun nudge(t: Tile, by: Int, repeats: Int) {
        val step = if (repeats > 25) 60_000 else if (repeats > 10) 30_000 else 10_000
        goal = ((goal ?: t.engine.player.currentPosition) + by * step).coerceIn(0, maxOf(0, t.engine.player.duration - 2000)); stir++
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { e ->
        val down = e.type == KeyEventType.KeyDown
        if (down) stir++
        if (over != Over.NONE) {
            // Left alone, Back would only take the focus from the menu to this box and leave the menu there.
            if (e.key != Key.Back) return@onPreviewKeyEvent false
            if (!down) system?.onBackPressed()
            return@onPreviewKeyEvent true
        }
        val n = tiles.size
        when (e.key) {
            Key.DirectionCenter, Key.Enter -> {
                if (down && e.nativeKeyEvent.repeatCount == 0) pressed[0] = true
                else if (down && e.nativeKeyEvent.isLongPress && pressed[0]) { pressed[0] = false; hold() }
                else if (!down && pressed[0]) { pressed[0] = false; ok() }
            }
            Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown -> if (down && n > 0) {
                val dx = if (e.key == Key.DirectionLeft) -1 else if (e.key == Key.DirectionRight) 1 else 0
                val dy = if (e.key == Key.DirectionUp) -1 else if (e.key == Key.DirectionDown) 1 else 0
                val a = alone
                if (a == null && gap == null) beside(n, at, dx, dy)?.let { at = it }
                else if (a != null && !a.live && dx != 0) nudge(a, dx, e.nativeKeyEvent.repeatCount)
            }
            Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> (alone ?: heard)?.takeIf { !it.live }?.let { if (down && e.nativeKeyEvent.repeatCount == 0) toggle(it) }
            else -> return@onPreviewKeyEvent false
        }
        true
    }.focusRequester(root).focusable()) {
        val n = tiles.size + if (gap != null) 1 else 0
        fun slot(i: Int) = if (gap.let { it != null && i >= it }) i + 1 else i
        // Only what is seen large is worth the finest quality.
        LaunchedEffect(tiles.toList(), alone, gap) { tiles.forEachIndexed { i, t -> t.engine.large(slot(i) == 0 || t === alone) } }
        tiles.forEachIndexed { i, t ->
            key(t) {
                LaunchedEffect(t.engine.ended) { if (t.engine.ended) { if (t.next != null) follow(t) else save(t) } }
                val hidden = alone != null && alone !== t
                val p = if (alone != null) place(1, 0) else place(n, slot(i))
                // A picture behind the large one keeps running, tucked away, so that it is there at once on the way back.
                val spot = if (hidden) Modifier.size(1.dp) else Modifier.offset(maxWidth * p[0], maxHeight * p[1]).size(maxWidth * p[2], maxHeight * p[3])
                Box(spot.background(Color.Black).then(if (Hand.touch && !hidden) Modifier.combinedClickable(remember { MutableInteractionSource() }, null, onLongClick = { at = i; stir++; hold() }) { val shown = strip != null; stir++; if (over != Over.NONE) over = Over.NONE else { at = i; if (alone == null || shown || t.engine.problem != null) ok() } } else Modifier)) {
                    PreviewPicture(t.engine, Modifier.fillMaxSize(), false, above = n == 2 && slot(i) == 1)
                    if (!hidden) Status(t, n)
                    if (alone == null && n > 1 && awake && i == at && over != Over.PICK) Box(Modifier.fillMaxSize().border(3.dp, Ink.hi))
                    // The names go after a moment; the sign for whose sound it is stays.
                    val sounds = heard === t; val named = awake || t.engine.problem != null || t.paused
                    if (!hidden && (named || sounds && alone == null && n > 1)) Row(
                        // On a phone the arrow back stands in that corner of the screen.
                        Modifier.align(Alignment.TopStart).then(if (Hand.touch && p[0] == 0f && p[1] == 0f) Modifier.safeDrawingPadding().padding(start = 70.dp, top = 20.dp) else Modifier.padding(12.dp)).clip(corner(8.dp)).background(Color(0xB3000000)).animateContentSize().padding(horizontal = 10.dp, vertical = 6.dp),
                        Arrangement.spacedBy(7.dp), Alignment.CenterVertically,
                    ) {
                        if (sounds) Sign(Ph.Sound, null, 15.dp, Ink.text)
                        if (t.paused) Sign(Ph.Pause, null, 15.dp, Ink.text)
                        if (named) Text(t.name(), Modifier.widthIn(max = 220.dp), style = Type.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        if (adding) Loader(wait = 200)
        if (Hand.touch && over != Over.PICK) BackArrow(Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(start = 14.dp, top = 12.dp))
        when (over) {
            Over.NONE -> Unit
            Over.MENU -> {
                val m = remember { ScreenMemory() }
                val t = tiles.getOrNull(at)
                val acts = buildList {
                    fun act(name: Int, icon: ImageVector, then: Over = Over.NONE, run: () -> Unit) { add(Act(texts.getString(name), icon) { over = then; run() }) }
                    if (t?.engine?.problem != null) act(R.string.retry, Ph.Again) { t.engine.retry() }
                    // One alone is only the beginning.
                    val first = alone == null && tiles.size == 1 && t?.engine?.problem == null
                    if (first) act(R.string.add_channel, Ph.Add, Over.PICK) { }
                    if (t?.engine?.ended == true) act(R.string.start_over, Ph.Again) { toggle(t) }
                    if (t != null && alone == null && at > 0) act(R.string.make_big, Ph.Up) { enlarge(t) }
                    if (t != null && alone == null && tiles.size > 1) act(R.string.watch_alone, Ph.Tv) { watch(t) }
                    if (t != null && heard !== t) act(R.string.listen_here, Ph.Sound) { listen(t) }
                    if (t != null && !t.live && !t.engine.ended && t.engine.problem == null) {
                        if (t.engine.player.playWhenReady) act(R.string.pause, Ph.Pause) { toggle(t) } else act(R.string.play, Ph.Play) { toggle(t) }
                        act(R.string.start_over, Ph.Again) { t.engine.player.seekTo(0); t.engine.player.play() }
                    }
                    if (t?.next != null) act(R.string.next_episode, Ph.Next) { follow(t) }
                    if (alone == null && !first && tiles.size < MULTI_MOST) act(R.string.add_channel, Ph.Add, Over.PICK) { }
                    if (t != null) act(R.string.change_channel, Ph.Swap, Over.PICK) { replacing = t }
                    if (t != null) act(R.string.remove_channel, Ph.Close) { remove(t); if (tiles.isEmpty()) over = Over.PICK }
                }
                Column(Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(16.dp).width(320.dp).heightIn(max = maxHeight - 32.dp).glass(28.dp).verticalScroll(rememberScrollState()).padding(14.dp), Arrangement.spacedBy(2.dp)) {
                    if (t != null) Text(t.name(), Modifier.padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 8.dp), style = Type.row, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    acts.forEachIndexed { k, a ->
                        Focusable(m, "a$k", { a.run() }, scale = 1f, shape = corner(14.dp), ring = false, initial = k == 0, lift = false) { focused ->
                            Row(Modifier.fillMaxWidth().wash(if (focused) Ink.hi else Color(0x00FFFFFF)).padding(horizontal = 14.dp, vertical = if (Hand.touch) 12.dp else 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                Sign(a.icon, null, 22.dp, if (focused) Ink.onHi else Ink.text)
                                Text(a.name, Modifier.padding(start = 14.dp), style = Type.label, color = if (focused) Ink.onHi else Ink.text)
                            }
                        }
                    }
                }
            }
            Over.PICK -> Picker(Modifier.align(Alignment.CenterStart), replacing?.item?.kind ?: Kind.LIVE, ::back) { c -> val r = replacing; replacing = null; over = Over.NONE; scope.launch { add(c, r); if (tiles.isEmpty()) over = Over.PICK } }
        }
        if (strip != null) Column(Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(horizontal = Side, vertical = 20.dp).fillMaxWidth().glass(20.dp, .42f).padding(horizontal = 20.dp, vertical = 12.dp)) {
            val m = remember { ScreenMemory() }
            val at = goal ?: position
            SeekBar(if (length > 0) at.toFloat() / length else 0f) { if (length > 0) { goal = (it * length).toLong().coerceIn(0, maxOf(0, length - 2000)); stir++ } }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(time(at), style = Type.small)
                if (Hand.touch) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    RoundButton(m, "back10", Ph.Rewind, span(10)) { nudge(strip, -1, 0) }
                    RoundButton(m, "toggle", if (strip.paused || strip.engine.ended) Ph.Play else Ph.Pause, stringResource(if (strip.paused || strip.engine.ended) R.string.play else R.string.pause)) { toggle(strip); stir++ }
                    RoundButton(m, "on10", Ph.Skip, span(10)) { nudge(strip, 1, 0) }
                } else if (strip.paused) Sign(Ph.Pause, null, 18.dp, Ink.text)
                Text("-" + time(length - at), style = Type.small, color = Ink.soft)
            }
        }
        // Words go over the big picture, clear of the small ones.
        val words = Modifier.align(Alignment.BottomCenter).padding(bottom = if (alone == null) maxHeight * (1 - place(n, 0)[3]) else 0.dp)
        if (!Hand.touch && teach > 0 && over == Over.NONE && n > 1 && alone == null && says == null) Toast(stringResource(R.string.multi_hint), words)
        says?.let { Toast(it, words) }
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
    } else if (e.ended && t.next == null) Box(Modifier.fillMaxSize().background(Color(0x99000000)), Alignment.Center) { Sign(Ph.Again, stringResource(R.string.start_over), 34.dp, Ink.text) }
    else if (e.buffering) Loader(wait = 450)
}

@Composable
private fun Tile.name() = item.title + (episode?.let { "  " + stringResource(R.string.season_episode, it.season, it.number) } ?: "")

private enum class What { CONTINUE, FAVOURITES, RECENT, CATEGORY }

/** One group of channels, films or series to choose from. */
private class Group(val profile: Profile, val kind: Kind, val what: What, val category: Category? = null) { val key = "${profile.id}/$kind/$what/${category?.remoteId}" }

private const val PAGE = 60

/** Everything there is on this device: something from a provider can stand beside a free channel or a film of one's own. */
@Composable
private fun Picker(modifier: Modifier, first: Kind, onBack: () -> Unit, onPick: (Pick) -> Unit) {
    val app = LocalApp.current
    val repo = app.repo
    val mine = LocalProfile.current
    var kind by remember { mutableStateOf(first) }
    var group by remember { mutableStateOf<Group?>(null) }
    var series by remember { mutableStateOf<Item?>(null) }
    val groups by produceState<List<Group>?>(null, kind) {
        value = null
        val all = repo.profiles().first()
        value = (all.filter { it.id == mine.id } + all.filter { it.id != mine.id }).filter { kind in it.login.kinds }.flatMap { p ->
            val shut = repo.dao.shutCategories(p.id).first().filter { it.kind == kind }.map { it.remoteId }
            val categories = repo.dao.ownCategories(p.id, kind).first().filter { !it.hidden && it.remoteId !in shut }.map { Group(p, kind, What.CATEGORY, it) }
            buildList {
                if (kind != Kind.LIVE && repo.dao.continuing(p.own).first().any { it.kind == kind }) add(Group(p, kind, What.CONTINUE))
                if (repo.dao.favourites(p.own, kind).first().isNotEmpty()) add(Group(p, kind, What.FAVOURITES))
                if (kind != Kind.LIVE && categories.isNotEmpty()) add(Group(p, kind, What.RECENT))
                addAll(categories)
            }
        }
    }
    val chosen = group
    val show = series
    fun up() { if (series != null) series = null else if (group != null) group = null else onBack() }
    BackHandler(chosen != null) { up() }
    val top = remember { ScreenMemory() }
    val toLeft = Modifier.fillMaxSize().onPreviewKeyEvent { if (it.key == Key.DirectionLeft) { if (it.type == KeyEventType.KeyDown) up(); true } else false }
    Column(modifier.fillMaxHeight().padding(26.dp).width(370.dp).glass(tone = .5f)) {
        Pill(top, "leave", stringResource(R.string.back), ::up, Modifier.padding(start = 14.dp, top = 14.dp), icon = Ph.Back)
        if (chosen == null) Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 3.dp), Arrangement.spacedBy(8.dp)) {
            for ((k, name) in listOf(Kind.LIVE to R.string.live, Kind.MOVIE to R.string.films, Kind.SERIES to R.string.series)) Pill(top, "kind/$k", stringResource(name), { kind = k }, selected = k == kind, small = true)
        }
        if (show != null) Text(show.title, Modifier.padding(start = 26.dp, end = 14.dp, top = 10.dp), style = Type.row, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Pivoted(.35f) {
            if (chosen == null) key(kind) {
                if (groups?.isEmpty() == true) Text(stringResource(R.string.empty_section), Modifier.padding(26.dp), style = Type.body, color = Ink.soft)
                LazyColumn(Modifier.fillMaxSize(), top.list("groups/$kind"), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(groups.orEmpty(), key = { _, g -> g.key }) { n, g ->
                        val owner = if (g.profile.login == Login.FREE) countryName(g.profile.base) else g.profile.name
                        Column {
                            if (n == 0 || groups!![n - 1].profile.id != g.profile.id) Text(owner, Modifier.padding(start = 12.dp, top = if (n == 0) 4.dp else 18.dp, bottom = 6.dp), style = Type.row)
                            Focusable(top, g.key, { top.pending = g.key; group = g }, Modifier.fillMaxWidth(), scale = 1.02f, ring = false, initial = n == 0) { f ->
                                val name = when (g.what) { What.CONTINUE -> stringResource(R.string.continue_watching); What.FAVOURITES -> stringResource(R.string.favourites); What.RECENT -> stringResource(R.string.sort_added); What.CATEGORY -> g.category!!.label() }
                                Words(name, Modifier.fillMaxWidth().wash(if (f) Ink.hi else Color(0x00FFFFFF)).padding(horizontal = 12.dp, vertical = 9.dp), Type.label, if (f) Ink.onHi else Ink.text)
                            }
                        }
                    }
                }
            } else if (show != null) Episodes(chosen.profile, show, toLeft) { onPick(Pick(show, it)) }
            else Titles(chosen, remember(chosen) { ScreenMemory() }, toLeft) { m, c -> if (c.kind == Kind.SERIES) { m.pending = c.key; series = c } else onPick(Pick(c)) }
        }
    }
}

@Composable
private fun Titles(g: Group, m: ScreenMemory, modifier: Modifier, onPick: (ScreenMemory, Item) -> Unit) {
    val repo = LocalApp.current.repo
    val list = remember(g) { mutableStateListOf<Item>() }
    var wanted by remember(g) { mutableIntStateOf(1) }
    var all by remember(g) { mutableStateOf(false) }
    LaunchedEffect(g, wanted) {
        val p = g.profile.id
        // Only films and series come in pages; there can be tens of thousands.
        val paged = g.kind != Kind.LIVE && (g.what == What.RECENT || g.what == What.CATEGORY)
        while (!all && list.size < wanted) {
            val more = when {
                paged -> repo.page(p, g.kind, g.category?.remoteId, Sort.ADDED, list.size, PAGE)
                g.what == What.FAVOURITES -> repo.dao.favourites(g.profile.own, g.kind).first()
                g.what == What.CONTINUE -> repo.dao.continuing(g.profile.own).first().filter { it.kind == g.kind }.mapNotNull { repo.dao.item(p, g.kind, it.group) }
                else -> repo.dao.channels(p, g.category!!.remoteId)
            }
            list += more.filter { x -> list.none { it.key == x.key } }
            all = !paged || more.size < PAGE
        }
    }
    LazyColumn(modifier, m.list("titles"), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        itemsIndexed(list, key = { _, c -> c.key }) { n, c ->
            if (n >= list.size - 12) LaunchedEffect(list.size) { wanted = maxOf(wanted, list.size + 1) }
            if (g.kind == Kind.LIVE) CompositionLocalProvider(LocalProfile provides g.profile) { ChannelRow(m, c.key, c, false, { onPick(m, c) }, null, initial = n == 0) }
            else Focusable(m, c.key, { onPick(m, c) }, Modifier.fillMaxWidth(), scale = 1.02f, initial = n == 0, lift = false) { f ->
                Row(Modifier.fillMaxWidth().height(76.dp).wash(if (f) Color(0x38FFFFFF) else Color(0x00FFFFFF)).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Picture(c.poster, c.title, Modifier.size(43.dp, 64.dp).clip(corner(7.dp)), plain = false)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(c.title, style = Type.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        c.year?.let { Text("$it", style = Type.small, color = if (f) Color(0xD9FFFFFF) else Ink.soft) }
                    }
                }
            }
        }
    }
}

/** The episodes of a series, opened at the one to watch next. */
@Composable
private fun Episodes(p: Profile, series: Item, modifier: Modifier, onPick: (Episode) -> Unit) {
    val repo = LocalApp.current.repo
    val m = remember(series) { ScreenMemory() }
    val found by produceState<Pair<List<Episode>, Int>?>(null, series) {
        // Asking for the page of the series is what brings its episodes.
        try { repo.detail(p, series) } catch (_: SourceException) { }
        val list = repo.dao.episodes(p.id, series.key)
        val last = repo.dao.progressOf(p.own, Kind.SERIES, series.key).first().firstOrNull()
        val at = list.indexOfFirst { it.key == last?.key }
        value = list to (if (at < 0) 0 else if (last!!.watched) minOf(at + 1, list.lastIndex) else at)
    }
    val (list, start) = found ?: return Loader()
    if (list.isEmpty()) return Text(stringResource(R.string.empty_section), Modifier.padding(26.dp), style = Type.body, color = Ink.soft)
    val state = m.list("episodes")
    remember(found) { state.requestScrollToItem(maxOf(0, start - 1)) }
    LazyColumn(modifier, state, contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        itemsIndexed(list, key = { _, e -> e.key }) { n, e ->
            Column {
                if (n == 0 || list[n - 1].season != e.season) Text(stringResource(R.string.season, e.season), Modifier.padding(start = 12.dp, top = if (n == 0) 4.dp else 18.dp, bottom = 6.dp), style = Type.row)
                Focusable(m, e.key, { onPick(e) }, Modifier.fillMaxWidth(), scale = 1.02f, ring = false, initial = n == start) { f ->
                    val name = TitleCleaner.episode(e.title).let { if (it.isEmpty()) stringResource(R.string.episode, e.number) else "${e.number}. $it" }
                    Words(name, Modifier.fillMaxWidth().wash(if (f) Ink.hi else Color(0x00FFFFFF)).padding(horizontal = 12.dp, vertical = 9.dp), Type.label, if (f) Ink.onHi else Ink.text)
                }
            }
        }
    }
}
