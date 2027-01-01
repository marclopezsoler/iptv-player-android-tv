@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package xyz.marclopez.stream.ui

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import xyz.marclopez.stream.player.SPEEDS
import java.text.NumberFormat
import androidx.compose.ui.zIndex
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import xyz.marclopez.stream.player.AT_LIVE
import xyz.marclopez.stream.catalog.Item
import xyz.marclopez.stream.catalog.shelfId
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import android.view.SurfaceView
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.*
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.LATER
import xyz.marclopez.stream.RadioService
import xyz.marclopez.stream.player.tapUri
import androidx.compose.foundation.verticalScroll
import xyz.marclopez.stream.source.Problem
import xyz.marclopez.stream.player.Engine
import xyz.marclopez.stream.player.Track
import xyz.marclopez.stream.source.Kind
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.ceil

private enum class Panel { NONE, SEEK, CONTROLS, TRACKS, CHANNELS, INFO, NEXT, SHARE, RECORD }

/** Seconds before the end at which the next episode is offered, unless something else was chosen for the series. */
const val LEAD = 30
/** What the remote's digits have typed so far; [now] once OK was pressed. */
private data class Typed(val text: String = "", val now: Boolean = false)
/** How many others are tried before giving up on a channel. */
private const val MOST_STAND_INS = 5
/** Lines of the largest picture this device can decode. */
private val mostLines: Int by lazy {
    val large = runCatching { android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos.any { c ->
        !c.isEncoder && c.supportedTypes.any { t -> (t.equals("video/hevc", true) || t.equals("video/avc", true)) && c.getCapabilitiesForType(t).videoCapabilities?.isSizeSupported(3840, 2160) == true }
    } }.getOrDefault(true)
    if (large) Int.MAX_VALUE else 1080
}
/** How long another digit is waited for. */
private const val DIGIT_WAIT = 2_000
/** The digit on a key, or null. */
fun digit(code: Int): Int? = when (code) { in 7..16 -> code - 7; in 144..153 -> code - 144; else -> null }
/** [typed] with one more digit. A sixth begins anew. */
fun typing(typed: String, digit: Int): String = if (typed.length >= 5) "$digit" else "$typed$digit"

val SUB_COLOURS = listOf(R.string.white to 0xFFFFFFFF.toInt(), R.string.yellow to 0xFFFFE34D.toInt(), R.string.green to 0xFF7CF28A.toInt(), R.string.cyan to 0xFF6FE8FF.toInt())
val SHAPES = listOf(R.string.shape_fit to AspectRatioFrameLayout.RESIZE_MODE_FIT, R.string.shape_zoom to AspectRatioFrameLayout.RESIZE_MODE_ZOOM, R.string.shape_stretch to AspectRatioFrameLayout.RESIZE_MODE_FILL)
val LEADS = listOf(10, 15, 20, LEAD, 45, 60, 90, 120, 180, 300)

/**
 * Seconds until the next episode, once this one is in its last [lead] seconds, or null before that.
 * Short ones wait until they count as watched, or for a chosen time at least until half of them is over.
 */
fun nextIn(position: Long, length: Long, speed: Float, lead: Int = LEAD): Int? {
    val left = length - position
    return if (length <= 0 || left > minOf(lead * 1000L, if (lead == LEAD) length / 21 else length / 2)) null else ceil(maxOf(0, left) / speed / 1000.0).toInt()
}

fun time(ms: Long): String {
    val s = maxOf(0, ms) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
fun PlayerScreen(initial: Route) {
    val app = LocalApp.current
    val repo = app.repo
    val nav = LocalNav.current
    val p = LocalProfile.current
    val activity = LocalActivity.current!!
    // A channel already running behind the menu carries on instead of starting again.
    val taken = remember { (initial as? Route.Channel)?.let { Handover.take(it.channel.key) } }
    val engine = remember { taken ?: Engine(activity, app.http, app.prefs, tap = app.keeper::tap, store = app.repo::store) }
    val state = remember { booleanArrayOf(taken != null, false) }
    // Opened by the ball to show something: that is not watching, and leaves no trace.
    val helper = LocalHelper.current
    val here = remember { nav.stack.lastOrNull() }
    val guided = remember { helper?.step?.at?.plays == true && here === helper.place }
    val player = engine.player
    var route by remember { mutableStateOf(initial) }
    var playable by remember { mutableStateOf<Playable?>(null) }
    var next by remember { mutableStateOf<Episode?>(null) }
    var panel by remember { mutableStateOf(Panel.NONE) }
    /** The viewer does not want the episode after this one. */
    var enough by remember(route) { mutableStateOf(false) }
    var touched by remember { mutableIntStateOf(0) }
    val live = route is Route.Channel
    val behind = remember { Behind() }
    var screen by remember { mutableStateOf<SurfaceView?>(null) }
    val seekable = !live
    // Against accidental taps: the picture answers to nothing but the button that ends it.
    var locked by remember { mutableStateOf(false) }
    var asked by remember { mutableIntStateOf(0) }
    LaunchedEffect(asked) { if (asked > 0) { delay(3000); asked = 0 } }
    var level by remember { mutableStateOf<Level?>(null) }
    LaunchedEffect(level) { if (level != null) { delay(900); level = null } }

    val pip = floating(engine.playing && !engine.opening && !engine.soundOnly && engine.problem == null, engine.size.first, engine.size.second)
    LaunchedEffect(pip) { if (pip) { panel = Panel.NONE; level = null } }

    // Also follows a choice that arrives from another device while this plays.
    var lead by remember { mutableIntStateOf(LEAD) }
    val series = (route as? Route.Show)?.series?.key
    LaunchedEffect(series) { if (series != null) repo.dao.lead(p.own, series).collect { lead = it ?: LEAD } }

    // When the channel stops working another one's stream takes its place. The channel chosen stays the same, and with it the guide and the history.
    var stand by remember { mutableStateOf<StandIn?>(null) }
    /** One that is probably the same. That is for the viewer to say. */
    var offered by remember { mutableStateOf<StandIn?>(null) }
    var looking by remember { mutableStateOf(false) }
    /** Lines of the chosen channel's own picture, once seen. */
    var tall by remember { mutableIntStateOf(0) }
    val broken = remember { HashSet<Pair<Long, String>>() }
    val down = remember { HashSet<Long>() }
    val scope = rememberCoroutineScope()
    val instead = stringResource(R.string.backup_now)
    suspend fun streaming(): Profile = stand?.let { repo.profile(it.channel.profileId) } ?: p
    // A channel that is being recorded is watched from its recording, as many accounts allow only one connection.
    val saved by app.keeper.rows.collectAsState()
    val streamed = stand?.channel ?: (route as? Route.Channel)?.channel
    val recording = remember(saved, streamed) { streamed?.let { app.keeper.recording(it) } }
    var tapped by remember { mutableStateOf<Long?>(null) }
    suspend fun openLive(c: Item) {
        val q = if (c.profileId == p.id) p else repo.profile(c.profileId) ?: return
        val own = app.keeper.recording(c)
        tapped = own?.id
        if (own == null && app.keeper.blocks(q, c.key)) return engine.refuse(Problem.RECORDING)
        val stream = repo.playChannel(q, c)
        playable = playable?.takeIf { stand != null } ?: stream
        if (own == null) app.keeper.watch(engine, q)
        engine.open(if (own != null) listOf(tapUri(own.id) to null) else stream.urls, true, 0)
    }
    suspend fun use(s: StandIn) {
        (route as? Route.Channel)?.let { app.notice.value = instead.format(it.channel.title, s.channel.title) }
        stand = s; offered = null
        openLive(s.channel)
    }
    LaunchedEffect(recording?.id) { if (live && streamed != null && recording?.id != tapped) openLive(streamed) }
    val recordable by produceState(false, streamed) { value = !guided && streamed != null && repo.mayShow(streamed) }
    val kid = LocalKid.current
    suspend fun current(c: Item): xyz.marclopez.stream.catalog.Programme? { val now = System.currentTimeMillis(); return repo.profile(c.profileId)?.let { repo.guide(it, c, now, now + 1) }?.firstOrNull { it.start <= now && it.stop > now } }
    /** When the programme ends. Known before the choice opens, so that the remote starts on it. */
    var ends by remember { mutableStateOf<Long?>(null) }
    val taping = rememberTaping(); val elsewhere = rememberPlans().firstOrNull { it.device != null && it.running && it.source == streamed?.profileId && it.key == streamed.key }
    /** Until when, once that is chosen and only the device is still open. */
    var until by remember { mutableStateOf<Long?>(null) }
    fun record(device: String?, until: Long) {
        val c = streamed ?: return
        // It may take a while to answer, and goes on when this screen is left.
        if (device != null) { app.scope.launch { taping.add(device, c, current(c)?.title ?: c.title, System.currentTimeMillis(), until) }; return }
        scope.launch {
            val title = current(c)?.title ?: c.title
            engine.quiet() // the recorder needs the connection
            if (!taping.add(null, c, title, System.currentTimeMillis(), until)) openLive(c)
        }
    }
    /** Not while a recording needs the only connection, unless the film is on this device. */
    suspend fun film(f: Playable, at: Long, words: List<Sub> = emptyList()) {
        if (f.urls.any { it.first.startsWith("http") }) { if (app.keeper.blocks(p, null)) return engine.refuse(Problem.RECORDING); app.keeper.watch(engine, p) }
        engine.open(f.urls, false, at, words)
    }
    DisposableEffect(Unit) { onDispose { app.keeper.unwatch(engine) } }
    fun original() { val r = route as? Route.Channel ?: return; stand = null; offered = null; broken.clear(); down.clear(); scope.launch { openLive(r.channel) } }
    LaunchedEffect(engine.size, engine.opening) { if (live && stand == null && !engine.opening) tall = engine.size.second }
    LaunchedEffect(engine.problem) {
        offered = null; looking = false
        val r = route as? Route.Channel
        val why = engine.problem
        if (why == null || r == null || guided || tapped != null || app.prefs.backup == BackupOrder.OFF || broken.size > MOST_STAND_INS) return@LaunchedEffect
        looking = true
        val now = stand?.channel ?: r.channel
        broken += now.profileId to now.key
        val from = repo.profile(now.profileId)
        // With the whole provider down, or the account full, its other channels would fail just the same.
        if (from != null && (why == Problem.REJECTED || why == Problem.EXPIRED || why == Problem.TOO_MANY || why == Problem.RECORDING || repo.isDown(from))) down += from.id
        val best = repo.standIns(r.channel, app.prefs.backup, tall, mostLines, down).firstOrNull { (it.channel.profileId to it.channel.key) !in broken }
        if (best != null && best.sure) use(best) else offered = best
        looking = false
    }

    fun save() {
        if (guided) return
        if (player.duration <= 0 || player.currentPosition <= 0) return
        val at = if (engine.ended) player.duration else player.currentPosition
        val length = player.duration
        when (val r = route) {
            is Route.Film -> app.scope.launch { repo.saveProgress(p.own, Kind.MOVIE, r.item.key, r.item.key, at, length) }
            is Route.Show -> { val n = next; val done = nextIn(at, length, 1f, lead) != null; app.scope.launch { repo.saveProgress(p.own, Kind.SERIES, r.episode.key, r.series.key, at, length, r.episode, n, done) } }
            else -> Unit
        }
    }
    val saveNow by rememberUpdatedState(::save)

    /** This, for multiview to go on with. */
    fun pick(): Pick? = when (val r = route) {
        is Route.Channel -> Pick(r.channel)
        is Route.Film -> Pick(r.item, null, if (engine.opening) r.startMs else player.currentPosition)
        is Route.Show -> Pick(r.series, r.episode, if (engine.opening) r.startMs else player.currentPosition)
        else -> null
    }
    DisposableEffect(Unit) {
        val s = Showing({ engine.problem == null }, { listOfNotNull(pick()) })
        app.showing = s
        onDispose { if (app.showing === s) app.showing = null }
    }

    /** What a choice of sound or subtitles is remembered for: a series as a whole, and everything else by itself. */
    fun title(): Pair<Kind, String>? = when (val r = route) {
        is Route.Film -> Kind.MOVIE to r.item.key
        is Route.Show -> Kind.SERIES to r.series.key
        is Route.Channel -> Kind.LIVE to r.channel.key
        is Route.Past -> Kind.LIVE to r.channel.key
        else -> null
    }
    val about = remember { arrayOfNulls<Any>(1) }
    LaunchedEffect(route) {
        stand = null; offered = null; tall = 0; broken.clear(); down.clear()
        // Subtitles that are late in one film are not in the next.
        if (about[0] != title()) { about[0] = title(); engine.delaySubs(0) }
        if (route is Route.Channel && playable != null) delay(350)
        engine.prefer(title()?.let { (kind, key) -> repo.dao.chosen(p.own, kind, key) })
        when (val r = route) {
            is Route.Film -> repo.playMovie(p, r.item).let { playable = it; film(it, r.startMs, it.subtitles) }
            is Route.Show -> {
                next = null
                repo.playEpisode(p, r.series, r.episode).let { playable = it; film(it, r.startMs, it.subtitles) }
                val all = repo.dao.episodes(p.id, r.series.key)
                next = all.getOrNull(all.indexOfFirst { it.key == r.episode.key } + 1)?.takeIf { it.key != r.episode.key }
            }
            is Route.Channel -> {
                playable = null
                if (state[0]) { state[0] = false; engine.preview = false; playable = repo.playChannel(p, r.channel) } else openLive(r.channel)
            }
            is Route.File -> Playable(listOf(r.uri to null), r.title, null).let { playable = it; film(it, 0) }
            is Route.Past -> repo.playCatchUp(p, r.channel, r.programme).let { playable = it; film(it, 0) }
            else -> Unit
        }
    }
    // A picture of what is on, for the home screen's card, unless this may not be shown there.
    suspend fun keepFrame(item: Item) {
        if (guided || !app.prefs.homeShelf || engine.soundOnly || !repo.mayShow(item)) return
        val shot = screen?.let { capture(it, 960, 540) }?.takeIf { !blank(it) } ?: return
        withContext(Dispatchers.IO) { try { app.homeArt.keepFrame(shelfId(p.id, item.kind, item.key), shot) } catch (_: java.io.IOException) { } }
    }
    LaunchedEffect(route) {
        var n = 0
        while (true) {
            delay(10_000)
            if (!engine.playing) continue
            val item = when (val r = route) { is Route.Film -> r.item; is Route.Show -> r.series; else -> null }
            if (item != null && n++ % 6 == 0 && repo.dao.detail(p.id, item.kind, item.key)?.backdrop == null) keepFrame(item)
            saveNow()
        }
    }
    // Half a minute on one channel is watching; less is only passing through.
    LaunchedEffect(route, engine.playing) { (route as? Route.Channel)?.let { if (engine.playing && !guided) { delay(30_000); keepFrame(it.channel); repo.sawChannel(p.own, it.channel.key) } } }
    LaunchedEffect(route, engine.playing) { (route as? Route.Channel)?.let { if (engine.playing) { delay(3000); app.watched(it) } } }
    LaunchedEffect(engine.ended) { if (engine.ended) { saveNow(); if (next != null && !enough) { if (pip || panel == Panel.NEXT) next?.let { n -> (route as? Route.Show)?.let { route = Route.Show(it.series, n, 0); panel = Panel.NONE } } else panel = Panel.NEXT } else if (!live) { if (pip) activity.finish(); nav.pop() } } }
    DisposableEffect(Unit) {
        engine.onWorked = { f -> app.scope.launch { repo.dao.liveFormat(streaming().id, f) } }
        engine.onRefused = { app.scope.launch { val why = repo.whyRefused(streaming()); activity.runOnUiThread { if (engine.problem != null) engine.problem = why } } }
        onDispose { engine.onRefused = {}; saveNow(); app.syncSoon(); if (!state[1]) engine.release() }
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) {
            // A station plays on with the screen off, and is found again just like that.
            if (Hand.touch && engine.soundOnly && engine.playing) return@LifecycleEventObserver
            // The small window was closed, or the phone locked: the stream ends, and the window must not stay with the menu in it.
            if (activity.isInPictureInPictureMode) activity.finish()
            nav.pop()
        } }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
    }

    val station = (route as? Route.Channel)?.channel?.takeIf { Hand.touch && engine.soundOnly && !engine.opening }
    DisposableEffect(station?.key) {
        if (station != null) RadioService.play(activity, player, station.title)
        onDispose { if (station != null) RadioService.end(activity) }
    }

    // Position, polled only while something shows it.
    var position by remember { mutableLongStateOf(0) }
    var pendingSeek by remember { mutableStateOf<Long?>(null) }
    var late by remember { mutableLongStateOf(0) }
    LaunchedEffect(panel) { while (panel == Panel.CONTROLS || panel == Panel.SEEK || (live && panel == Panel.INFO)) { position = player.currentPosition; late = engine.behind; delay(400) } }
    val armed = remember { booleanArrayOf(false) }
    LaunchedEffect(pendingSeek) { pendingSeek?.let { delay(450); player.seekTo(it); position = it; pendingSeek = null } }
    // The long ways round, for the ball's hints. A film left again at once was probably only to be looked up.
    LaunchedEffect(Unit) { if (!guided) (initial as? Route.Channel)?.let(app::opening) }
    DisposableEffect(Unit) {
        val since = android.os.SystemClock.elapsedRealtime()
        onDispose { if (!guided && !Hand.touch && (initial is Route.Film || initial is Route.Show) && android.os.SystemClock.elapsedRealtime() - since < 20_000 && nav.stack.lastOrNull()?.route == Route.Main) app.longWay("holdcard") }
    }
    // Which keys there are, once, and none of them is taken.
    var line by remember { mutableStateOf(false) }
    LaunchedEffect(engine.playing) {
        if (engine.playing && !guided && !Hand.touch && app.prefs.hints && "keys" !in app.prefs.hinted) { app.prefs.hinted += "keys"; try { line = true; delay(5000) } finally { line = false } }
    }
    val pointed = helper?.step?.takeIf { guided && it.at.plays }
    LaunchedEffect(pointed) { if (pointed != null) panel = if (pointed.key != null) Panel.CONTROLS else Panel.NONE }
    LaunchedEffect(pointed, engine.problem) { if (pointed != null && engine.problem != null) helper.failed(here) }
    LaunchedEffect(panel, touched, engine.playing) {
        if (pointed?.key == null) if ((panel == Panel.CONTROLS && engine.playing) || panel == Panel.INFO || panel == Panel.SEEK) { delay(if (panel == Panel.SEEK) 2500 else 5000); panel = Panel.NONE }
    }
    fun nudge(direction: Int, repeats: Int) {
        helper?.did(Try.RIGHT)
        val step = if (repeats > 25) 60_000 else if (repeats > 10) 30_000 else 10_000
        val base = pendingSeek ?: player.currentPosition
        pendingSeek = (base + direction * step).coerceIn(0, maxOf(0, player.duration - 2000))
        touched++
        if (panel == Panel.NONE) panel = Panel.SEEK
    }
    fun zap(by: Int) {
        val r = route as? Route.Channel ?: return
        helper?.did(Try.UP_DOWN); if (!guided) app.habits.short("zap")
        if (r.list.isEmpty()) return
        val i = r.list.indexOfFirst { it.key == r.channel.key }
        route = r.copy(channel = r.list[Math.floorMod(i + by, r.list.size)])
        panel = Panel.INFO; touched++
    }
    fun jumpBack() {
        val here = (route as? Route.Channel) ?: return
        helper?.did(Try.HOLD); if (!guided) app.habits.short("last")
        val to = app.lastChannel(here.channel) ?: return
        app.watched(here); app.watched(to)
        route = to; panel = Panel.INFO; touched++
    }
    // A channel's number, typed on the remote. Without numbers of its own a source is counted along the list.
    val numbered by produceState<Boolean?>(null, p.id, live) { if (live && !Hand.touch) value = repo.dao.numbered(p.id) }
    fun numberOf(c: Item): Int? = c.number ?: if (numbered == false) (route as? Route.Channel)?.list?.indexOfFirst { it.key == c.key }?.takeIf { it >= 0 }?.plus(1) else null
    var typed by remember { mutableStateOf(Typed()) }
    var called by remember { mutableStateOf<Item?>(null) }
    var nobody by remember { mutableStateOf(false) }
    LaunchedEffect(typed) {
        nobody = false
        val n = typed.text.toIntOrNull() ?: return@LaunchedEffect
        val r = route as? Route.Channel ?: return@LaunchedEffect
        val found = if (repo.dao.numbered(p.id)) repo.dao.channelsCalled(p.id, n).let { all -> all.firstOrNull { c -> r.list.any { it.key == c.key } } ?: all.firstOrNull() } else r.list.getOrNull(n - 1)
        called = found
        if (!typed.now) delay(DIGIT_WAIT.toLong())
        if (found == null) { nobody = true; delay(DIGIT_WAIT.toLong()) }
        else {
            if (found.key != r.channel.key) route = r.copy(channel = found, list = if (r.list.any { it.key == found.key }) r.list else repo.dao.channels(p.id, found.categoryId))
            panel = Panel.INFO; touched++
        }
        typed = Typed()
    }
    fun playNext() { val r = route as? Route.Show ?: return; next?.let { route = Route.Show(r.series, it, 0); panel = Panel.NONE } }

    // The next episode is offered over the end of this one, and goes away again after a jump back.
    val offering = !guided && next != null && !enough && !pip && !locked && engine.problem == null && !engine.opening
    LaunchedEffect(offering, panel) {
        while (offering && !engine.ended && (panel == Panel.NONE || panel == Panel.NEXT)) {
            val near = nextIn(player.currentPosition, player.duration, engine.speed, lead) != null
            if (near && panel == Panel.NONE && player.playWhenReady) panel = Panel.NEXT else if (!near && panel == Panel.NEXT) panel = Panel.NONE
            delay(400)
        }
    }

    fun leave() {
        val channel = (route as? Route.Channel)?.channel
        if (channel != null && stand == null && app.prefs.livePreview && engine.problem == null && !engine.opening && nav.stack.getOrNull(nav.stack.size - 2)?.route == Route.Main) {
            state[1] = true
            engine.preview = true
            Handover.give(engine, channel.key)
        }
        nav.pop()
    }
    fun back() { if (typed.text.isNotEmpty()) typed = Typed() else if (locked) asked++ else if (panel == Panel.NEXT && !engine.ended) { enough = true; panel = Panel.NONE } else if (panel == Panel.NONE || panel == Panel.NEXT || engine.problem != null) leave() else panel = Panel.NONE }
    BackHandler { back() }

    if (panel != Panel.NONE && !engine.soundOnly && android.os.Build.VERSION.SDK_INT >= 33) screen?.let { LaunchedEffect(it) { behind.follow(it) } }

    val root = remember { FocusRequester() }
    LaunchedEffect(panel, engine.problem) { if (engine.problem == null && (panel == Panel.NONE || panel == Panel.SEEK || panel == Panel.INFO)) { withFrameNanos { }; runCatching { root.requestFocus() } } }
    val size = floatArrayOf(.045f, .058f, .075f)[app.prefs.subSize]

    CompositionLocalProvider(LocalBehind provides behind) { Box(
        Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { e ->
            val down = e.type == KeyEventType.KeyDown
            // Left alone, Compose spends the first Back on moving focus out of the panel.
            if (e.key == Key.Back) { if (!down) back(); return@onPreviewKeyEvent true }
            val center = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
            val digit = if (live && !locked) digit(e.nativeKeyEvent.keyCode) else null
            if (digit != null) { if (down && e.nativeKeyEvent.repeatCount == 0) { panel = Panel.NONE; if (typed.text.isEmpty()) called = null; typed = Typed(typing(if (nobody) "" else typed.text, digit)) }; return@onPreviewKeyEvent true }
            if (typed.text.isNotEmpty() && down) { if (center) { if (!nobody) typed = typed.copy(now = true); return@onPreviewKeyEvent true } else typed = Typed() }
            val media = when (e.key) {
                Key.MediaPlayPause, Key.Spacebar -> { if (down) { if (player.playWhenReady) player.pause() else player.play(); panel = Panel.CONTROLS }; true }
                Key.MediaPlay -> { if (down) player.play(); true }
                Key.MediaPause -> { if (down) player.pause(); true }
                Key.MediaStop -> { if (down) nav.pop(); true }
                Key.MediaFastForward, Key.MediaRewind -> { val by = if (e.key == Key.MediaRewind) -1 else 1; if (down && seekable) nudge(by, e.nativeKeyEvent.repeatCount) else if (down && e.nativeKeyEvent.repeatCount % 8 == 0) { engine.shift(by * 10_000L); panel = Panel.CONTROLS }; true }
                Key.LastChannel -> { if (down) jumpBack(); live }
                Key.ChannelUp -> { if (down) zap(1); live }
                Key.ChannelDown -> { if (down) zap(-1); live }
                else -> false
            }
            if (media) return@onPreviewKeyEvent true
            if (panel == Panel.CONTROLS) touched++
            if (engine.problem != null || (panel != Panel.NONE && panel != Panel.SEEK && panel != Panel.INFO)) return@onPreviewKeyEvent false
            val known = e.key in setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.DirectionCenter, Key.Enter)
            if (!known) return@onPreviewKeyEvent false
            // On a channel OK opens the controls when let go, and held down it returns to the channel before.
            if (live && (e.key == Key.DirectionCenter || e.key == Key.Enter)) {
                if (down && e.nativeKeyEvent.repeatCount == 0) armed[0] = true
                else if (down && e.nativeKeyEvent.isLongPress && armed[0]) { armed[0] = false; jumpBack() }
                else if (!down && armed[0]) { armed[0] = false; panel = Panel.CONTROLS }
                return@onPreviewKeyEvent true
            }
            if (!down) return@onPreviewKeyEvent true
            when (e.key) {
                Key.DirectionUp -> if (live) zap(1) else { position = player.currentPosition; panel = Panel.CONTROLS }
                Key.DirectionDown -> if (live) zap(-1) else panel = Panel.TRACKS
                Key.DirectionLeft -> if (live) { panel = Panel.CHANNELS; helper?.did(Try.LEFT) } else nudge(-1, e.nativeKeyEvent.repeatCount)
                Key.DirectionRight -> if (live) panel = Panel.TRACKS else nudge(1, e.nativeKeyEvent.repeatCount)
                else -> if (e.nativeKeyEvent.repeatCount == 0) { position = player.currentPosition; if (player.playWhenReady) player.pause() else player.play(); panel = Panel.CONTROLS }
            }
            true
        }.focusRequester(root).focusable(),
    ) {
        AndroidView(
            { c ->
                PlayerView(c).apply {
                    useController = false; layoutParams = ViewGroup.LayoutParams(-1, -1); isFocusable = false; descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    this.player = player
                    setKeepContentOnPlayerReset(true)
                    screen = videoSurfaceView as? SurfaceView
                    // A cropped picture reaches beyond the screen, and the subtitles in it must not.
                    val words = subtitleView; val whole = this
                    (words?.parent as? android.view.View)?.addOnLayoutChangeListener { f, _, _, _, _, _, _, _, _ ->
                        val x = maxOf(0, (f.width - whole.width) / 2); val y = maxOf(0, (f.height - whole.height) / 2)
                        if (words.paddingLeft != x || words.paddingTop != y) words.post { words.setPadding(x, y, x, y) }
                    }
                }
            },
            Modifier.fillMaxSize(),
            update = {
                it.subtitleView?.apply {
                    setFractionalTextSize(size)
                    setStyle(CaptionStyleCompat(SUB_COLOURS[app.prefs.subColour].second, 0, 0, CaptionStyleCompat.EDGE_TYPE_OUTLINE, android.graphics.Color.BLACK, null))
                    // A colour that was chosen goes before the file's own.
                    setApplyEmbeddedStyles(app.prefs.subColour == 0)
                }
                it.resizeMode = SHAPES[app.prefs.shape].second
                it.keepScreenOn = engine.playing || engine.buffering
            },
            onRelease = { it.player = null },
        )
        if (Hand.touch) Box(Modifier.fillMaxSize().zIndex(if (engine.problem == null) 0f else -1f).swipes(activity) { if (!locked) { level = it; helper?.did(Try.SLIDE) } }.taps({
            if (locked) { asked++; return@taps }
            touched++
            if (panel == Panel.NONE || panel == Panel.SEEK || panel == Panel.INFO || (panel == Panel.NEXT && !engine.ended)) { position = player.currentPosition; panel = Panel.CONTROLS } else if (panel != Panel.NEXT) panel = Panel.NONE
        }) { side -> helper?.did(Try.TWICE); if (locked) asked++ else if (panel != Panel.NEXT) { if (seekable) nudge(side, 0) else { engine.shift(side * 10_000L); panel = Panel.CONTROLS; touched++ } } })
        if (engine.soundOnly && !engine.opening) (route as? Route.Channel)?.let { r ->
            Appear(r.channel.key, modifier = Modifier.fillMaxSize()) { Radio(r.channel, engine.playing) }
        }
        AnimatedVisibility(engine.opening && engine.problem == null, Modifier.fillMaxSize(), enter = fadeIn(tween(120)), exit = fadeOut(tween(420))) {
            Opening(route, playable, titled = panel != Panel.INFO)
        }
        if (engine.buffering && !engine.opening && engine.problem == null) Loader(wait = 450)

        val shown = playable
        val problem = engine.problem.takeIf { !looking }
        if (looking) Loader()
        if (problem != null) Appear(Unit, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().background(Color(0xB3000000)), Arrangement.Center, Alignment.CenterHorizontally) {
                shown?.let { Text(it.title, style = Type.title) }
                Spacer(Modifier.height(10.dp))
                Text(problemText(problem, p.login), Modifier.widthIn(max = 520.dp), style = Type.row, color = Ink.soft)
                Spacer(Modifier.height(22.dp))
                val em = remember(problem) { ScreenMemory() }
                Buttons(gap = 12.dp) {
                    offered?.let { s -> Pill(em, "instead", stringResource(R.string.backup_offer, s.channel.title), { scope.launch { use(s) } }, icon = Ph.Swap) }
                    Pill(em, "retry", stringResource(R.string.retry), { broken.clear(); down.clear(); engine.retry() }, initial = true)
                    if (live) Pill(em, "next", stringResource(R.string.next), { zap(1) }, icon = Ph.Next)
                    Pill(em, "back", stringResource(R.string.back), { nav.pop() })
                }
            }
        }
        // Each opening gets its own number, so a panel reopened while it is still leaving starts afresh, focus included.
        val count = remember { intArrayOf(0) }
        val state = remember(panel, problem == null, pip) { Open(if (problem == null && !pip) panel else Panel.NONE, ++count[0]) }
        AnimatedContent(state, if (Hand.touch) Modifier.fillMaxSize().displayCutoutPadding() else Modifier.fillMaxSize(), transitionSpec = { (enterFor(targetState.panel) togetherWith exitFor(initialState.panel)).using(null) }, label = "panel") { open ->
        val m = remember { ScreenMemory() }
        OnGlass { when (open.panel) {
            Panel.NONE -> Unit
            Panel.CONTROLS, Panel.SEEK -> if (live) (route as? Route.Channel)?.channel?.let { c ->
                Column(Modifier.align(Alignment.BottomCenter).padding(horizontal = Side, vertical = Low).fillMaxWidth().glass(if (Hand.phone) 20.dp else 26.dp, .42f).padding(if (Hand.phone) 12.dp else 20.dp)) {
                    LiveInfo(m, c, late, numberOf(c))
                    Row(Modifier.padding(top = if (Hand.phone) 6.dp else 14.dp).horizontalScroll(rememberScrollState()).padding(if (Hand.phone) 2.dp else 4.dp), Arrangement.spacedBy(if (Hand.phone) 8.dp else 10.dp)) {
                        val running = engine.generation >= 0 && (engine.playing || engine.buffering) && player.playWhenReady
                        Key(m, "toggle", "", { if (player.playWhenReady) player.pause() else player.play(); touched++ }, icon = if (running) Ph.Pause else Ph.Play, initial = true)
                        val gone = late > AT_LIVE || !player.playWhenReady
                        if (Hand.touch && gone) Pill(m, "live", stringResource(R.string.back_to_live), { engine.toLive(); touched++ }, icon = Ph.Next)
                        Key(m, "back10", span(10), { engine.shift(-10_000) }, icon = Ph.Rewind)
                        Key(m, "on10", span(10), { engine.shift(10_000) }, icon = Ph.Skip)
                        if (!Hand.touch && gone) Key(m, "live", stringResource(R.string.back_to_live), { engine.toLive() }, icon = Ph.Next)
                        if (stand != null) Pill(m, "original", stringResource(R.string.backup_return, c.title), { original(); touched++ }, icon = Ph.Again)
                        app.lastChannel(c)?.let { Key(m, "last", stringResource(R.string.last_channel), ::jumpBack, icon = Ph.Swap) }
                        Key(m, "multi", stringResource(R.string.multiview), { nav.replaceTop(Route.Multi(listOf(Pick(c)))) }, icon = Ph.Grid)
                        if (Hand.touch) {
                            if (((route as? Route.Channel)?.list?.size ?: 0) > 1) Key(m, "channels", stringResource(R.string.channels), { panel = Panel.CHANNELS }, icon = Ph.List)
                            Key(m, "tracks", stringResource(R.string.audio_and_subtitles), { panel = Panel.TRACKS }, icon = Ph.Subtitles)
                        }
                        if (recording != null) Key(m, "record", stringResource(R.string.record_stop), { app.scope.launch { app.keeper.end(recording) }; touched++ }, icon = Ph.Stop)
                        else if (elsewhere != null) Key(m, "record", stringResource(R.string.record_stop), { taping.cancel(elsewhere); touched++ }, icon = Ph.Stop)
                        else if (recordable && !kid && !engine.soundOnly && !engine.opening) Key(m, "record", stringResource(R.string.record), { scope.launch { ends = streamed?.let { kotlinx.coroutines.withTimeoutOrNull(1500) { current(it) } }?.stop; until = null; panel = Panel.RECORD } }, icon = Ph.Record)
                        ShapePill(m) { touched++ }
                        if (Hand.touch) Key(m, "share", stringResource(R.string.play_on_tv), { panel = Panel.SHARE }, icon = Ph.Cast)
                        SleepPill(m)
                    }
                }
            } else if (shown != null) Column(Modifier.align(Alignment.BottomCenter).padding(horizontal = Side, vertical = Low).fillMaxWidth().glass(if (Hand.phone) 20.dp else 26.dp, .42f).padding(horizontal = if (Hand.phone) 14.dp else 24.dp, vertical = if (Hand.phone) 10.dp else 18.dp)) {
                val at = pendingSeek ?: position
                val total = maxOf(0, player.duration)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(shown.title, Modifier.weight(1f), style = if (Hand.phone) Type.row else Type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(meta(subtitle(route, shown), if (total > at) stringResource(R.string.ends_at, clock(minuteClock() + ((total - at) / engine.speed).toLong())) else null), style = Type.label, maxLines = 1)
                }
                Spacer(Modifier.height(if (Hand.phone) 2.dp else 12.dp))
                SeekBar(if (total > 0) at.toFloat() / total else 0f) { if (total > 0) { pendingSeek = (it * total).toLong().coerceIn(0, maxOf(0, total - 2000)); touched++ } }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween) { Text(time(at), style = Type.small); Text("-" + time(total - at), style = Type.small, color = Ink.soft) }
                if (open.panel == Panel.CONTROLS) Row(Modifier.padding(top = if (Hand.phone) 4.dp else 10.dp).horizontalScroll(rememberScrollState()).padding(if (Hand.phone) 2.dp else 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val running = player.playWhenReady && engine.generation >= 0 && (engine.playing || engine.buffering)
                    Key(m, "toggle", "", { if (player.playWhenReady) player.pause() else player.play(); touched++ }, icon = if (running) Ph.Pause else Ph.Play, initial = true)
                    Key(m, "back10", span(10), { nudge(-1, 0) }, icon = Ph.Rewind)
                    Key(m, "on10", span(10), { nudge(1, 0) }, icon = Ph.Skip)
                    Key(m, "restart", stringResource(R.string.start_over), { player.seekTo(0); position = 0 }, icon = Ph.Again)
                    Key(m, "tracks", stringResource(R.string.audio_and_subtitles), { panel = Panel.TRACKS }, icon = Ph.Subtitles)
                    ShapePill(m) { touched++ }
                    val speedName = stringResource(R.string.speed)
                    val pace = NumberFormat.getInstance().format(engine.speed) + "×"
                    Pill(m, "speed", pace, { engine.pace(SPEEDS[(SPEEDS.indexOf(engine.speed) + 1) % SPEEDS.size]); touched++ }, Modifier.semantics { contentDescription = "$speedName $pace" }, icon = Ph.Speed)
                    if (route is Route.Film || route is Route.Show) Key(m, "multi", stringResource(R.string.multiview), { nav.replaceTop(Route.Multi(listOfNotNull(pick()))) }, icon = Ph.Grid)
                    if (Hand.touch && route.handed(0) != null) Key(m, "share", stringResource(R.string.play_on_tv), { panel = Panel.SHARE }, icon = Ph.Cast)
                    SleepPill(m)
                    if (next != null) Key(m, "next", stringResource(R.string.next_episode), { saveNow(); playNext() }, icon = Ph.Next)
                }
            }
            Panel.TRACKS -> TracksPanel(m, engine, Modifier.align(Alignment.CenterEnd)) { type, t ->
                engine.select(type, t)
                panel = Panel.NONE
                title()?.let { (kind, key) -> app.scope.launch {
                    val c = if (type == C.TRACK_TYPE_AUDIO) repo.choose(p.own, kind, key, audio = t?.id) else repo.choose(p.own, kind, key, subs = t?.id.orEmpty())
                    activity.runOnUiThread { if (title() == kind to key) engine.keep(c) }
                } }
            }
            Panel.SHARE -> {
                val playing = stringResource(R.string.playing_on)
                SharePanel(m, Modifier.align(Alignment.CenterEnd), { route.handed(player.currentPosition) }) { tv -> app.notice.value = playing.format(tv); nav.pop() }
            }
            Panel.RECORD -> streamed?.let {
                val now = remember { System.currentTimeMillis() }
                Column(Modifier.align(Alignment.CenterEnd).padding(26.dp).width(320.dp).glass(tone = .42f).verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(5.dp)) {
                    val others by produceState(streamed?.let { app.plans.others(it.profileId) }.orEmpty()) { streamed?.let { value = app.plans.othersNow(it.profileId) } }
                    fun pick(t: Long) { if (others.isEmpty()) { panel = Panel.NONE; record(null, t) } else until = t }
                    val chosen = until
                    Text(stringResource(if (chosen == null) R.string.record else R.string.record_where), Modifier.padding(bottom = 6.dp), style = Type.row)
                    if (chosen != null) {
                        TrackRow(m, "here", stringResource(R.string.place_this), false, true) { panel = Panel.NONE; record(null, chosen) }
                        for (o in others) TrackRow(m, "on/${o.id}", o.name, false, false) { panel = Panel.NONE; record(o.id, chosen) }
                        return@Column
                    }
                    val end = ends
                    if (end != null) TrackRow(m, "end", stringResource(R.string.record_until, clock(end)), false, true) { pick(end + LATER) }
                    for (n in listOf(30, 60, 120, 180)) TrackRow(m, "r$n", minutes(n), false, end == null && n == 30) { pick(now + n * 60_000L) }
                }
            }
            Panel.CHANNELS -> (route as? Route.Channel)?.let { r ->
                Box(Modifier.fillMaxHeight().padding(start = 26.dp, top = 26.dp, bottom = 26.dp).width(370.dp).glass(tone = .42f).padding(horizontal = 4.dp)) {
                    val state = m.list("channels")
                    val at = r.list.indexOfFirst { it.key == r.channel.key }
                    remember(m) { state.requestScrollToItem(maxOf(0, at - 3)) }
                    Pivoted(.35f) {
                        LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            itemsIndexed(r.list, key = { _, c -> c.key }) { n, c -> ChannelRow(m, c.key, c, false, { if (!guided) app.habits.short("zap"); route = r.copy(channel = c); panel = Panel.INFO }, null, initial = n == at, number = numberOf(c)) }
                        }
                    }
                }
            }
            Panel.INFO -> (route as? Route.Channel)?.channel?.let { c ->
                Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = Side, vertical = Low).fillMaxWidth().glass(if (Hand.phone) 20.dp else 26.dp, .42f).padding(if (Hand.phone) 12.dp else 20.dp)) { LiveInfo(m, c, late, numberOf(c)) }
            }
            Panel.NEXT -> next?.let { e ->
                var left by remember { mutableIntStateOf(10) }
                // Over the running end it counts what is left of it, and the end itself starts the next one. After the end it counts by itself.
                val over = remember { engine.ended }
                LaunchedEffect(Unit) {
                    if (over) { while (left > 0) { delay(1000); left-- }; playNext() }
                    else while (true) { left = nextIn(player.currentPosition, player.duration, engine.speed, lead) ?: left; delay(200) }
                }
                Column(Modifier.align(Alignment.BottomEnd).padding(horizontal = Side, vertical = 26.dp).width(330.dp).glass(tone = .42f).padding(20.dp)) {
                    Text(stringResource(R.string.next_in, left), style = Type.label, color = Ink.soft)
                    Text(stringResource(R.string.season_episode, e.season, e.number) + "  " + TitleCleaner.episode(e.title), Modifier.padding(vertical = 8.dp), style = Type.row, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Pill(m, "go", stringResource(R.string.play), { saveNow(); playNext() }, icon = Ph.Play, initial = true)
                        Pill(m, "stop", stringResource(R.string.cancel), { if (engine.ended) nav.pop() else { enough = true; panel = Panel.NONE } })
                    }
                }
            }
        } }
        }
        if (Hand.touch && !pip && problem == null && (panel == Panel.CONTROLS || panel == Panel.INFO || engine.opening)) Row(Modifier.displayCutoutPadding().padding(16.dp), Arrangement.spacedBy(10.dp)) {
            val om = remember { ScreenMemory() }
            RoundButton(om, "leave", Ph.Back, stringResource(R.string.back)) { leave() }
            if (!engine.opening) RoundButton(om, "lock", Ph.Unlock, stringResource(R.string.lock)) { panel = Panel.NONE; locked = true; asked++ }
        }
        if (locked && !pip) {
            // Swallows every touch, so that nothing below it reacts.
            Box(Modifier.fillMaxSize().taps({ asked++ }) { asked++ })
            AnimatedVisibility(asked > 0, Modifier.displayCutoutPadding().padding(16.dp), enter = fadeIn(), exit = fadeOut()) {
                Pill(remember { ScreenMemory() }, "unlock", stringResource(R.string.unlock), { locked = false; asked = 0; panel = Panel.CONTROLS }, icon = Ph.Lock)
            }
        }
        AnimatedVisibility(line && panel == Panel.NONE && problem == null && !pip, Modifier.align(Alignment.BottomCenter).padding(bottom = 30.dp), enter = fadeIn(), exit = fadeOut()) {
            Text(stringResource(if (live) R.string.keys_live else R.string.keys_film), Modifier.clip(CircleShape).background(Color(0xB3000000)).padding(horizontal = 20.dp, vertical = 10.dp), style = Type.label)
        }
        AnimatedVisibility(typed.text.isNotEmpty() && !pip, Modifier.align(Alignment.TopEnd).padding(26.dp), enter = fadeIn(tween(120)), exit = fadeOut(tween(160))) {
            val last = remember { arrayOf("") }; if (typed.text.isNotEmpty()) last[0] = typed.text
            NumberCard(last[0], if (nobody) stringResource(R.string.no_channel, last[0].toIntOrNull() ?: 0) else called?.title, !nobody && !typed.now)
        }
        level?.let { LevelCard(it, Modifier.align(Alignment.TopCenter).displayCutoutPadding().padding(top = 18.dp)) }
        if (panel == Panel.CONTROLS || panel == Panel.INFO) Clock(Modifier.align(Alignment.TopEnd))
        if (engine.silent && problem == null) Toast(stringResource(R.string.audio_unsupported), Modifier.align(Alignment.TopCenter).padding(top = 40.dp))
    } }
}

@Composable
private fun subtitle(route: Route, playable: Playable?): String? =
    if (route is Route.Show) stringResource(R.string.season_episode, route.episode.season, route.episode.number) else playable?.subtitle

/** What a station looks like while it plays. */
@Composable
private fun Radio(item: Item, playing: Boolean) = Box(Modifier.fillMaxSize().background(Color.Black)) {
    SoftBackdrop(item.poster, Modifier.fillMaxSize())
    Column(Modifier.align(Alignment.Center).padding(bottom = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Logo(item, Modifier.size(176.dp).clip(corner(22.dp)))
        Spacer(Modifier.height(24.dp))
        Text(item.title, Modifier.widthIn(max = 620.dp), style = Type.title, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(16.dp))
        val beat = rememberInfiniteTransition(label = "beat")
        Row(Modifier.height(22.dp), Arrangement.spacedBy(5.dp), Alignment.Bottom) {
            for (ms in listOf(520, 380, 610, 450)) {
                val level = beat.animateFloat(.25f, 1f, infiniteRepeatable(tween(ms), RepeatMode.Reverse), label = "bar")
                Box(Modifier.size(5.dp, 22.dp).graphicsLayer { scaleY = if (playing) level.value else .2f; transformOrigin = TransformOrigin(.5f, 1f) }.clip(corner(2.dp)).background(Ink.soft))
            }
        }
    }
}

/** What is on, what follows, and how far behind the broadcast this is. */
@Composable
private fun LiveInfo(m: ScreenMemory, c: Item, behind: Long, number: Int?) = Row(verticalAlignment = Alignment.CenterVertically) {
    Logo(c, (if (Hand.phone) Modifier.size(60.dp, 42.dp) else Modifier.size(92.dp, 62.dp)).clip(corner(10.dp)))
    Spacer(Modifier.width(if (Hand.phone) 12.dp else 18.dp))
    key(c.key) {
        val guide = rememberGuide(m, c, 100)
        val now = minuteClock()
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (number != null) Text("$number", Modifier.padding(end = 10.dp), style = Type.row, color = Ink.soft)
                Text(c.title, Modifier.weight(1f), style = Type.row, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (behind > AT_LIVE) Text("−" + time(behind), style = Type.label)
                else { Box(Modifier.size(7.dp).clip(CircleShape).background(Ink.live)); Text(stringResource(R.string.live), Modifier.padding(start = 7.dp), style = Type.small) }
            }
            val on = guide.firstOrNull { it.start <= now }
            if (on == null) Text(stringResource(R.string.no_guide), style = Type.small, color = Ink.soft) else {
                Text(clock(on.start) + " – " + clock(on.stop) + "   " + on.title, style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                Bar((now - on.start).toFloat() / (on.stop - on.start), Modifier.fillMaxWidth(), color = Ink.live)
            }
            guide.firstOrNull { it.start > now }?.let { Spacer(Modifier.height(6.dp)); Text(stringResource(R.string.next) + "   " + clock(it.start) + "  " + it.title, style = Type.small, color = Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** The number typed so far and whose it is. The line below runs out with the wait for another digit. */
@Composable
private fun NumberCard(text: String, name: String?, waiting: Boolean) {
    val left = remember(text) { Animatable(1f) }
    LaunchedEffect(text) { left.animateTo(0f, tween(DIGIT_WAIT, easing = LinearEasing)) }
    val start = LocalLayoutDirection.current == LayoutDirection.Ltr
    Column(
        Modifier.glass(22.dp, .42f).clip(corner(22.dp))
            .drawWithContent { drawContent(); if (waiting) { val w = size.width * left.value; drawRect(Color.White, Offset(if (start) 0f else size.width - w, size.height - 3.dp.toPx()), Size(w, 3.dp.toPx())) } }
            .animateContentSize(spring(1f, 420f)).widthIn(min = 120.dp, max = 420.dp).padding(horizontal = 22.dp, vertical = 15.dp),
    ) {
        Text(text, style = Type.display(44), maxLines = 1)
        if (name != null) Text(name, Modifier.padding(top = 3.dp), style = Type.row, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private val Low get() = if (Hand.phone) 12.dp else 26.dp

/** A button of the player. A phone shows only its picture, to leave room for the video. */
@Composable
private fun Key(m: ScreenMemory, key: String, text: String, onClick: () -> Unit, icon: ImageVector, initial: Boolean = false) =
    if (Hand.phone) RoundButton(m, key, icon, text, onClick = onClick) else Pill(m, key, text, onClick, icon = icon, initial = initial)

/** Goes round the ways to fill the screen. It says which one is on. */
@Composable
private fun ShapePill(m: ScreenMemory, onPress: () -> Unit) {
    val prefs = LocalApp.current.prefs
    val name = stringResource(R.string.picture_shape); val now = stringResource(SHAPES[prefs.shape].first)
    Pill(m, "shape", now, { prefs.shape = (prefs.shape + 1) % SHAPES.size; onPress() }, Modifier.semantics { contentDescription = "$name $now" }, icon = Ph.Frame)
}

/** Each press asks for a longer time; after the longest it is off again. */
@Composable
private fun SleepPill(m: ScreenMemory) {
    val app = LocalApp.current
    val at = app.sleepAt
    val left = if (at == null) 0 else ((at - System.currentTimeMillis() + 59_000) / 60_000).toInt().coerceAtLeast(1)
    val press = { app.sleepAt = nextSleep(left).takeIf { it > 0 }?.let { System.currentTimeMillis() + it * 60_000L } }
    // On a TV it stays one and the same button, so that it keeps the focus while its text changes.
    if (Hand.phone && at == null) RoundButton(m, "sleep", Ph.Moon, stringResource(R.string.sleep_timer), onClick = press)
    else Pill(m, "sleep", if (at == null) stringResource(R.string.sleep_timer) else minutes(left), press, icon = Ph.Moon)
}

private data class Open(val panel: Panel, val number: Int)

/** Panels come from the edge they sit on and leave the same way, a little faster. */
private fun enterFor(p: Panel): EnterTransition = when (p) {
    Panel.CHANNELS -> slideInHorizontally(tween(260, easing = Settle)) { -it / 5 }
    Panel.TRACKS, Panel.SHARE, Panel.RECORD -> slideInHorizontally(tween(260, easing = Settle)) { it / 5 }
    else -> slideInVertically(tween(260, easing = Settle)) { it / 12 }
} + fadeIn(tween(180))

private fun exitFor(p: Panel): ExitTransition = when (p) {
    Panel.CHANNELS -> slideOutHorizontally(tween(180)) { -it / 5 }
    Panel.TRACKS, Panel.SHARE, Panel.RECORD -> slideOutHorizontally(tween(180)) { it / 5 }
    else -> slideOutVertically(tween(180)) { it / 12 }
} + fadeOut(tween(160))

/** Shown from the moment something is chosen until its first picture. */
@Composable
private fun Opening(route: Route, playable: Playable?, titled: Boolean) {
    val repo = LocalApp.current.repo
    val p = LocalProfile.current
    val item = when (route) { is Route.Film -> route.item; is Route.Show -> route.series; is Route.Channel -> route.channel; is Route.Past -> route.channel; else -> return }
    val art by produceState<String?>(null, item.key) { if (item.kind != Kind.LIVE) value = repo.dao.detail(p.id, item.kind, item.key)?.backdrop ?: item.poster }
    Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
        AsyncImage(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = .28f)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (titled) {
                if (item.kind == Kind.LIVE && item.poster != null) { Logo(item, Modifier.size(112.dp, 74.dp).clip(corner(12.dp))); Spacer(Modifier.height(16.dp)) }
                Text(playable?.title ?: item.title, Modifier.widthIn(max = 620.dp), style = Type.title, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                subtitle(route, playable)?.let { Spacer(Modifier.height(6.dp)); Text(it, style = Type.label, color = Ink.soft) }
                Spacer(Modifier.height(26.dp))
            }
            Spinner()
        }
    }
}

@Composable
private fun TracksPanel(m: ScreenMemory, engine: Engine, modifier: Modifier, onPick: (Int, Track?) -> Unit) {
    val prefs = LocalApp.current.prefs
    var changes by remember { mutableIntStateOf(0) }
    val audio = remember(changes, engine.buffering) { engine.tracks(C.TRACK_TYPE_AUDIO) }
    val subs = remember(changes, engine.buffering) { engine.tracks(C.TRACK_TYPE_TEXT) }
    Column(modifier.padding(26.dp).fillMaxHeight().width(320.dp).glass(tone = .42f)) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            item { Text(stringResource(R.string.audio), Modifier.padding(bottom = 6.dp), style = Type.row) }
            itemsIndexed(audio) { n, t -> TrackRow(m, "a$n", t.name ?: stringResource(R.string.track, n + 1), t.selected, t.selected || (n == 0 && audio.none { it.selected })) { onPick(C.TRACK_TYPE_AUDIO, t) } }
            if (audio.isNotEmpty()) item { DelayRow(m, "soundDelay", stringResource(R.string.audio_delay), 50, { engine.soundDelay }, engine::delaySound) }
            item { Text(stringResource(R.string.subtitles), Modifier.padding(top = 20.dp, bottom = 6.dp), style = Type.row) }
            item { TrackRow(m, "off", stringResource(R.string.off), subs.none(Track::selected), audio.isEmpty()) { onPick(C.TRACK_TYPE_TEXT, null) } }
            itemsIndexed(subs) { n, t -> TrackRow(m, "s$n", t.name ?: stringResource(R.string.track, n + 1), t.selected, false) { onPick(C.TRACK_TYPE_TEXT, t) } }
            if (subs.isNotEmpty()) {
                item { DelayRow(m, "subsDelay", stringResource(R.string.subtitle_delay), 100, { engine.subsDelay }, engine::delaySubs) }
                item { ValueRow(m, "subsSize", stringResource(R.string.subtitle_size), stringResource(listOf(R.string.small, R.string.medium, R.string.large)[prefs.subSize])) { prefs.subSize = (prefs.subSize + 1) % 3 } }
                item { ValueRow(m, "subsColour", stringResource(R.string.subtitle_colour), stringResource(SUB_COLOURS[prefs.subColour].first)) { prefs.subColour = (prefs.subColour + 1) % SUB_COLOURS.size } }
            }
        }
    }
    LaunchedEffect(Unit) { delay(300); changes++ }
}

/** "+0.3 s", or "0 s". */
fun delayText(ms: Int): String = (if (ms > 0) "+" else if (ms < 0) "−" else "") + NumberFormat.getInstance().format(Math.abs(ms) / 1000.0) + " s"

@Composable
private fun ValueRow(m: ScreenMemory, key: String, name: String, value: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Focusable(m, key, onClick, modifier, scale = 1.03f, ring = false) { focused ->
        Row(Modifier.fillMaxWidth().background(if (focused) Ink.hi else Color.Transparent).padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(10.dp)) {
            Text(name, Modifier.weight(1f), style = Type.label, color = if (focused) Ink.onHi else Ink.text)
            Text(value, style = Type.label, color = if (focused) Ink.onHi else Ink.soft)
        }
    }

/** Left and Right, or the two buttons on a phone, move it by [step] milliseconds from what it is at that moment, since presses may come faster than the screen is drawn. OK, or a tap, sets it back to nothing. */
@Composable
private fun DelayRow(m: ScreenMemory, key: String, name: String, step: Int, get: () -> Int, set: (Int) -> Unit) {
    val ms = get()
    if (Hand.touch) return Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        ValueRow(m, key, name, delayText(ms), Modifier.weight(1f)) { set(0) }
        Pill(m, "$key-", "−", { set(get() - step) }, Modifier.semantics { contentDescription = "$name −" }, small = true)
        Pill(m, "$key+", "+", { set(get() + step) }, Modifier.semantics { contentDescription = "$name +" }, small = true)
    }
    val more = if (LocalLayoutDirection.current == LayoutDirection.Rtl) Key.DirectionLeft else Key.DirectionRight
    ValueRow(m, key, name, "‹  ${delayText(ms)}  ›", Modifier.onPreviewKeyEvent { e ->
        if (e.key != Key.DirectionLeft && e.key != Key.DirectionRight) return@onPreviewKeyEvent false
        if (e.type == KeyEventType.KeyDown) set(get() + (if (e.key == more) step else -step) * (if (e.nativeKeyEvent.repeatCount > 12) 5 else 1))
        true
    }) { set(0) }
}

@Composable
private fun TrackRow(m: ScreenMemory, key: String, name: String, on: Boolean, initial: Boolean, onClick: () -> Unit) =
    Focusable(m, key, onClick, scale = 1.03f, ring = false, initial = initial) { focused ->
        Row(Modifier.fillMaxWidth().background(if (focused) Ink.hi else Color.Transparent).padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.SpaceBetween) {
            Text(name, Modifier.weight(1f), style = Type.label, color = if (focused) Ink.onHi else Ink.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (on) Text("✓", style = Type.label, color = if (focused) Ink.onHi else Ink.text)
        }
    }
