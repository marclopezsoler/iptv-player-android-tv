@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.finestra.tv.ui

import app.finestra.tv.catalog.Item
import app.finestra.tv.catalog.shelfId
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import android.view.SurfaceView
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import app.finestra.tv.R
import app.finestra.tv.catalog.*
import app.finestra.tv.player.Engine
import app.finestra.tv.player.Track
import app.finestra.tv.source.Kind
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Panel { NONE, SEEK, CONTROLS, TRACKS, CHANNELS, INFO, NEXT }

private fun time(ms: Long): String {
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
    val engine = remember { taken ?: Engine(activity, app.http, app.prefs) }
    val state = remember { booleanArrayOf(taken != null, false) }
    val player = engine.player
    var route by remember { mutableStateOf(initial) }
    var playable by remember { mutableStateOf<Playable?>(null) }
    var next by remember { mutableStateOf<Episode?>(null) }
    var panel by remember { mutableStateOf(Panel.NONE) }
    var touched by remember { mutableIntStateOf(0) }
    val live = route is Route.Channel
    val behind = remember { Behind() }
    var screen by remember { mutableStateOf<SurfaceView?>(null) }
    val seekable = !live

    fun save() {
        if (player.duration <= 0 || player.currentPosition <= 0) return
        val at = if (engine.ended) player.duration else player.currentPosition
        val length = player.duration
        when (val r = route) {
            is Route.Film -> app.scope.launch { repo.saveProgress(p.id, Kind.MOVIE, r.item.key, r.item.key, at, length) }
            is Route.Show -> { val n = next; app.scope.launch { repo.saveProgress(p.id, Kind.SERIES, r.episode.key, r.series.key, at, length, r.episode, n) } }
            else -> Unit
        }
    }
    val saveNow by rememberUpdatedState(::save)

    LaunchedEffect(route) {
        when (val r = route) {
            is Route.Film -> repo.playMovie(p, r.item).let { playable = it; engine.open(it.urls, false, r.startMs) }
            is Route.Show -> {
                next = null
                repo.playEpisode(p, r.series, r.episode).let { playable = it; engine.open(it.urls, false, r.startMs) }
                val all = repo.dao.episodes(p.id, r.series.key)
                next = all.getOrNull(all.indexOfFirst { it.key == r.episode.key } + 1)?.takeIf { it.key != r.episode.key }
            }
            is Route.Channel -> {
                delay(if (playable == null) 0 else 350)
                val stream = repo.playChannel(p, r.channel)
                playable = stream
                if (state[0]) { state[0] = false; engine.preview = false } else engine.open(stream.urls, true, 0)
            }
            is Route.Past -> repo.playCatchUp(p, r.channel, r.programme).let { playable = it; engine.open(it.urls, false, 0) }
            else -> Unit
        }
    }
    // A picture of what is on, for the home screen's card, unless this may not be shown there.
    suspend fun keepFrame(item: Item) {
        if (!app.prefs.homeShelf || engine.soundOnly || !repo.mayShow(item)) return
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
    LaunchedEffect(route, engine.playing) { (route as? Route.Channel)?.let { if (engine.playing) { delay(30_000); keepFrame(it.channel); repo.sawChannel(p.id, it.channel.key) } } }
    LaunchedEffect(engine.ended) { if (engine.ended) { saveNow(); if (next != null) panel = Panel.NEXT else if (!live) nav.pop() } }
    DisposableEffect(Unit) {
        engine.onWorked = { f -> app.scope.launch { repo.dao.liveFormat(p.id, f) } }
        engine.onRefused = { app.scope.launch { val why = repo.whyRefused(p); activity.runOnUiThread { if (engine.problem != null) engine.problem = why } } }
        onDispose { engine.onRefused = {}; saveNow(); if (!state[1]) engine.release() }
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) nav.pop() }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
    }

    // Position, polled only while something shows it.
    var position by remember { mutableLongStateOf(0) }
    var pendingSeek by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(panel) { while (panel == Panel.CONTROLS || panel == Panel.SEEK) { position = player.currentPosition; delay(400) } }
    LaunchedEffect(pendingSeek) { pendingSeek?.let { delay(450); player.seekTo(it); position = it; pendingSeek = null } }
    LaunchedEffect(panel, touched, engine.playing) {
        if ((panel == Panel.CONTROLS && engine.playing) || panel == Panel.INFO || panel == Panel.SEEK) { delay(if (panel == Panel.SEEK) 2500 else 5000); panel = Panel.NONE }
    }
    fun nudge(direction: Int, repeats: Int) {
        val step = if (repeats > 25) 60_000 else if (repeats > 10) 30_000 else 10_000
        val base = pendingSeek ?: player.currentPosition
        pendingSeek = (base + direction * step).coerceIn(0, maxOf(0, player.duration - 2000))
        touched++
        if (panel == Panel.NONE) panel = Panel.SEEK
    }
    fun zap(by: Int) {
        val r = route as? Route.Channel ?: return
        if (r.list.isEmpty()) return
        val i = r.list.indexOfFirst { it.key == r.channel.key }
        route = r.copy(channel = r.list[Math.floorMod(i + by, r.list.size)])
        panel = Panel.INFO; touched++
    }
    fun playNext() { val r = route as? Route.Show ?: return; next?.let { route = Route.Show(r.series, it, 0); panel = Panel.NONE } }

    fun leave() {
        val channel = (route as? Route.Channel)?.channel
        if (channel != null && app.prefs.livePreview && engine.problem == null && !engine.opening && nav.stack.getOrNull(nav.stack.size - 2)?.route == Route.Main) {
            state[1] = true
            engine.preview = true
            Handover.give(engine, channel.key)
        }
        nav.pop()
    }
    fun back() { if (panel == Panel.NONE || panel == Panel.NEXT || engine.problem != null) leave() else panel = Panel.NONE }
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
            val media = when (e.key) {
                Key.MediaPlayPause, Key.Spacebar -> { if (down) { if (player.playWhenReady) player.pause() else player.play(); if (seekable) panel = Panel.CONTROLS }; true }
                Key.MediaPlay -> { if (down) player.play(); true }
                Key.MediaPause -> { if (down) player.pause(); true }
                Key.MediaStop -> { if (down) nav.pop(); true }
                Key.MediaFastForward, Key.MediaRewind -> { if (down && seekable) nudge(if (e.key == Key.MediaRewind) -1 else 1, e.nativeKeyEvent.repeatCount); true }
                Key.ChannelUp -> { if (down) zap(1); live }
                Key.ChannelDown -> { if (down) zap(-1); live }
                else -> false
            }
            if (media) return@onPreviewKeyEvent true
            if (panel == Panel.CONTROLS) touched++
            if (engine.problem != null || (panel != Panel.NONE && panel != Panel.SEEK && panel != Panel.INFO)) return@onPreviewKeyEvent false
            val known = e.key in setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.DirectionCenter, Key.Enter)
            if (!known) return@onPreviewKeyEvent false
            if (!down) return@onPreviewKeyEvent true
            when (e.key) {
                Key.DirectionUp -> if (live) zap(1) else { position = player.currentPosition; panel = Panel.CONTROLS }
                Key.DirectionDown -> if (live) zap(-1) else panel = Panel.TRACKS
                Key.DirectionLeft -> if (live) panel = Panel.CHANNELS else nudge(-1, e.nativeKeyEvent.repeatCount)
                Key.DirectionRight -> if (live) panel = Panel.TRACKS else nudge(1, e.nativeKeyEvent.repeatCount)
                else -> if (live) panel = if (panel == Panel.INFO) Panel.NONE else Panel.INFO
                else if (e.nativeKeyEvent.repeatCount == 0) { position = player.currentPosition; if (player.playWhenReady) player.pause() else player.play(); panel = Panel.CONTROLS }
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
                    screen = videoSurfaceView as? SurfaceView
                    subtitleView?.setStyle(CaptionStyleCompat(android.graphics.Color.WHITE, 0, 0, CaptionStyleCompat.EDGE_TYPE_OUTLINE, android.graphics.Color.BLACK, null))
                }
            },
            Modifier.fillMaxSize(),
            update = { it.subtitleView?.setFractionalTextSize(size); it.keepScreenOn = engine.playing || engine.buffering },
            onRelease = { it.player = null },
        )
        if (engine.soundOnly && !engine.opening) (route as? Route.Channel)?.let { r ->
            Appear(r.channel.key, modifier = Modifier.fillMaxSize()) { Radio(r.channel, engine.playing) }
        }
        AnimatedVisibility(engine.opening && engine.problem == null, Modifier.fillMaxSize(), enter = fadeIn(tween(120)), exit = fadeOut(tween(420))) {
            Opening(route, playable, titled = panel != Panel.INFO)
        }
        if (engine.buffering && !engine.opening && engine.problem == null) Loader(wait = 450)

        val shown = playable
        val problem = engine.problem
        if (problem != null) Appear(Unit, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().background(Color(0xB3000000)), Arrangement.Center, Alignment.CenterHorizontally) {
                shown?.let { Text(it.title, style = Type.title) }
                Spacer(Modifier.height(10.dp))
                Text(problemText(problem), Modifier.widthIn(max = 520.dp), style = Type.row, color = Ink.soft)
                Spacer(Modifier.height(22.dp))
                val em = remember(problem) { ScreenMemory() }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Pill(em, "retry", stringResource(R.string.retry), { engine.retry() }, initial = true)
                    if (live) Pill(em, "next", stringResource(R.string.next), { zap(1) }, icon = Icons.Rounded.SkipNext)
                    Pill(em, "back", stringResource(R.string.back), { nav.pop() })
                }
            }
        }
        // Each opening gets its own number, so a panel reopened while it is still leaving starts afresh, focus included.
        val count = remember { intArrayOf(0) }
        val state = remember(panel, problem == null) { Open(if (problem == null) panel else Panel.NONE, ++count[0]) }
        AnimatedContent(state, Modifier.fillMaxSize(), transitionSpec = { (enterFor(targetState.panel) togetherWith exitFor(initialState.panel)).using(null) }, label = "panel") { open ->
        val m = remember { ScreenMemory() }
        Box(Modifier.fillMaxSize()) { when (open.panel) {
            Panel.NONE -> Unit
            Panel.CONTROLS, Panel.SEEK -> if (shown != null) Column(Modifier.align(Alignment.BottomCenter).padding(horizontal = Side, vertical = 26.dp).fillMaxWidth().glass(tone = .42f).padding(horizontal = 24.dp, vertical = 18.dp)) {
                val at = pendingSeek ?: position
                val total = maxOf(0, player.duration)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(shown.title, Modifier.weight(1f), style = Type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(meta(subtitle(route, shown), if (total > at) stringResource(R.string.ends_at, clock(minuteClock() + total - at)) else null), style = Type.label, maxLines = 1)
                }
                Spacer(Modifier.height(12.dp))
                Bar(if (total > 0) at.toFloat() / total else 0f, Modifier.fillMaxWidth(), 6.dp)
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween) { Text(time(at), style = Type.small); Text("-" + time(total - at), style = Type.small, color = Ink.soft) }
                if (open.panel == Panel.CONTROLS) Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val running = player.playWhenReady && engine.generation >= 0 && (engine.playing || engine.buffering)
                    Pill(m, "toggle", "", { if (player.playWhenReady) player.pause() else player.play(); touched++ }, icon = if (running) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, initial = true)
                    Pill(m, "back10", "", { nudge(-1, 0) }, icon = Icons.Rounded.Replay10)
                    Pill(m, "on10", "", { nudge(1, 0) }, icon = Icons.Rounded.Forward10)
                    Pill(m, "restart", stringResource(R.string.start_over), { player.seekTo(0); position = 0 }, icon = Icons.Rounded.Replay)
                    Pill(m, "tracks", stringResource(R.string.audio_and_subtitles), { panel = Panel.TRACKS }, icon = Icons.Rounded.Subtitles)
                    if (next != null) Pill(m, "next", stringResource(R.string.next_episode), { saveNow(); playNext() }, icon = Icons.Rounded.SkipNext)
                }
            }
            Panel.TRACKS -> TracksPanel(m, engine, Modifier.align(Alignment.CenterEnd)) { panel = Panel.NONE }
            Panel.CHANNELS -> (route as? Route.Channel)?.let { r ->
                Box(Modifier.fillMaxHeight().padding(start = 26.dp, top = 26.dp, bottom = 26.dp).width(370.dp).glass(tone = .42f).padding(horizontal = 4.dp)) {
                    val state = m.list("channels")
                    val at = r.list.indexOfFirst { it.key == r.channel.key }
                    remember(m) { state.requestScrollToItem(maxOf(0, at - 3)) }
                    Pivoted(.35f) {
                        LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            itemsIndexed(r.list, key = { _, c -> c.key }) { n, c -> ChannelRow(m, c.key, c, false, { route = r.copy(channel = c); panel = Panel.INFO }, null, initial = n == at) }
                        }
                    }
                }
            }
            Panel.INFO -> (route as? Route.Channel)?.channel?.let { c ->
                Row(Modifier.align(Alignment.BottomCenter).padding(horizontal = Side, vertical = 26.dp).fillMaxWidth().glass(tone = .42f).padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Logo(c, Modifier.size(92.dp, 62.dp).clip(RoundedCornerShape(10.dp)))
                    Spacer(Modifier.width(18.dp))
                    key(c.key) {
                        val guide = rememberGuide(m, c, 100)
                        val now = minuteClock()
                        Column(Modifier.weight(1f)) {
                            Text(c.title, style = Type.row)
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
            }
            Panel.NEXT -> next?.let { e ->
                var left by remember { mutableIntStateOf(10) }
                LaunchedEffect(Unit) { while (left > 0) { delay(1000); left-- }; playNext() }
                Column(Modifier.align(Alignment.BottomEnd).padding(horizontal = Side, vertical = 26.dp).width(330.dp).glass(tone = .42f).padding(20.dp)) {
                    Text(stringResource(R.string.next_in, left), style = Type.label, color = Ink.soft)
                    Text(stringResource(R.string.season_episode, e.season, e.number) + "  " + TitleCleaner.episode(e.title), Modifier.padding(vertical = 8.dp), style = Type.row, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Pill(m, "go", stringResource(R.string.play), { playNext() }, icon = Icons.Rounded.PlayArrow, initial = true)
                        Pill(m, "stop", stringResource(R.string.cancel), { nav.pop() })
                    }
                }
            }
        } }
        }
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
        Logo(item, Modifier.size(176.dp).clip(RoundedCornerShape(22.dp)))
        Spacer(Modifier.height(24.dp))
        Text(item.title, Modifier.widthIn(max = 620.dp), style = Type.title, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(16.dp))
        val beat = rememberInfiniteTransition(label = "beat")
        Row(Modifier.height(22.dp), Arrangement.spacedBy(5.dp), Alignment.Bottom) {
            for (ms in listOf(520, 380, 610, 450)) {
                val level = beat.animateFloat(.25f, 1f, infiniteRepeatable(tween(ms), RepeatMode.Reverse), label = "bar")
                Box(Modifier.size(5.dp, 22.dp).graphicsLayer { scaleY = if (playing) level.value else .2f; transformOrigin = TransformOrigin(.5f, 1f) }.clip(RoundedCornerShape(2.dp)).background(Ink.soft))
            }
        }
    }
}

private data class Open(val panel: Panel, val number: Int)

/** Panels come from the edge they sit on and leave the same way, a little faster. */
private fun enterFor(p: Panel): EnterTransition = when (p) {
    Panel.CHANNELS -> slideInHorizontally(tween(260, easing = Settle)) { -it / 5 }
    Panel.TRACKS -> slideInHorizontally(tween(260, easing = Settle)) { it / 5 }
    else -> slideInVertically(tween(260, easing = Settle)) { it / 12 }
} + fadeIn(tween(180))

private fun exitFor(p: Panel): ExitTransition = when (p) {
    Panel.CHANNELS -> slideOutHorizontally(tween(180)) { -it / 5 }
    Panel.TRACKS -> slideOutHorizontally(tween(180)) { it / 5 }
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
                if (item.kind == Kind.LIVE && item.poster != null) { Logo(item, Modifier.size(112.dp, 74.dp).clip(RoundedCornerShape(12.dp))); Spacer(Modifier.height(16.dp)) }
                Text(playable?.title ?: item.title, Modifier.widthIn(max = 620.dp), style = Type.title, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                subtitle(route, playable)?.let { Spacer(Modifier.height(6.dp)); Text(it, style = Type.label, color = Ink.soft) }
                Spacer(Modifier.height(26.dp))
            }
            Spinner()
        }
    }
}

@Composable
private fun TracksPanel(m: ScreenMemory, engine: Engine, modifier: Modifier, onDone: () -> Unit) {
    var changes by remember { mutableIntStateOf(0) }
    val audio = remember(changes, engine.buffering) { engine.tracks(C.TRACK_TYPE_AUDIO) }
    val subs = remember(changes, engine.buffering) { engine.tracks(C.TRACK_TYPE_TEXT) }
    Column(modifier.padding(26.dp).fillMaxHeight().width(320.dp).glass(tone = .42f)) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            item { Text(stringResource(R.string.audio), Modifier.padding(bottom = 6.dp), style = Type.row) }
            itemsIndexed(audio) { n, t -> TrackRow(m, "a$n", t.name ?: stringResource(R.string.track, n + 1), t.selected, t.selected || (n == 0 && audio.none { it.selected })) { engine.select(C.TRACK_TYPE_AUDIO, t); onDone() } }
            item { Text(stringResource(R.string.subtitles), Modifier.padding(top = 20.dp, bottom = 6.dp), style = Type.row) }
            item { TrackRow(m, "off", stringResource(R.string.off), subs.none(Track::selected), audio.isEmpty()) { engine.select(C.TRACK_TYPE_TEXT, null); onDone() } }
            itemsIndexed(subs) { n, t -> TrackRow(m, "s$n", t.name ?: stringResource(R.string.track, n + 1), t.selected, false) { engine.select(C.TRACK_TYPE_TEXT, t); onDone() } }
        }
    }
    LaunchedEffect(Unit) { delay(300); changes++ }
}

@Composable
private fun TrackRow(m: ScreenMemory, key: String, name: String, on: Boolean, initial: Boolean, onClick: () -> Unit) =
    Focusable(m, key, onClick, scale = 1.03f, ring = false, initial = initial) { focused ->
        Row(Modifier.fillMaxWidth().background(if (focused) Color.White else Color.Transparent).padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.SpaceBetween) {
            Text(name, Modifier.weight(1f), style = Type.label, color = if (focused) Color.Black else Ink.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (on) Text("✓", style = Type.label, color = if (focused) Color.Black else Ink.text)
        }
    }
