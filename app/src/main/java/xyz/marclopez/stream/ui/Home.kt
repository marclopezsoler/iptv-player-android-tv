package xyz.marclopez.stream.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.source.Kind
import xyz.marclopez.stream.source.SourceException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.text.NumberFormat

@Composable
fun ReportTop(state: LazyListState, report: (Boolean) -> Unit) {
    val top by remember { derivedStateOf { state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset < 60 } }
    LaunchedEffect(top) { report(top) }
}

/** One thing in the dock and what the screen says about it while it is chosen. */
class DockItem(val item: Item, val progress: Progress?, val wide: String?, val frame: java.io.File? = null) { val key get() = "${item.kind}${item.key}" }

@Composable
fun HomeScreen(m: ScreenMemory, toTabs: () -> Unit, go: (Tab) -> Unit) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val p = LocalProfile.current
    val repo = app.repo
    val dao = repo.dao
    val scope = rememberCoroutineScope()
    val refresh by repo.refresh.collectAsState()

    val progress by remember(p.id) { combine(dao.continuing(p.id), dao.recentChannels(p.id)) { a, b -> (a + b.take(4)).sortedByDescending { it.updatedAt } } }.kept(m, "progress")
    val resumable by loaded(m, "resumable", progress, refresh.version) {
        progress?.mapNotNull { x -> dao.item(p.id, x.kind, x.group)?.let { DockItem(it, x, dao.detail(p.id, x.kind, x.group)?.backdrop, app.homeArt.frameOf(shelfId(p.id, x.kind, x.group))) } }
    }
    val favFilms by remember(p.id) { dao.favourites(p.id, Kind.MOVIE) }.kept(m, "favFilms")
    val favSeries by remember(p.id) { dao.favourites(p.id, Kind.SERIES) }.kept(m, "favSeries")
    val favChannels by remember(p.id) { dao.favourites(p.id, Kind.LIVE) }.kept(m, "favChannels")
    val films by loaded(m, "films", refresh.version) { dao.recent(p.id, Kind.MOVIE, 30) }
    val series by loaded(m, "series", refresh.version) { dao.recent(p.id, Kind.SERIES, 30) }

    val resume = resumable ?: return Loader()
    val recent = films ?: return Loader()
    if (favFilms == null || favSeries == null || favChannels == null || series == null) return Loader()
    val rows = remember(resume, recent, favFilms, favSeries, favChannels, series) {
        fun plain(l: List<Item>?) = l.orEmpty().map { DockItem(it, null, null) }
        listOf(R.string.continue_watching to resume, R.string.favourites to plain(favFilms) + plain(favSeries), R.string.favourite_channels to plain(favChannels), R.string.recent_films to plain(recent), R.string.recent_series to plain(series))
            .filter { it.second.isNotEmpty() }
    }
    if (Look.view == View.TILES && !Hand.phone) return HomeTiles(m, rows.find { it.first == R.string.continue_watching }?.second.orEmpty(), favChannels.orEmpty(), go)
    if (rows.isEmpty()) {
        val problem = refresh.problems.values.firstOrNull()
        if (problem != null && refresh.busy.isEmpty()) Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            Text(problemText(problem), Modifier.widthIn(max = 520.dp), style = Type.row, color = Ink.soft)
            Spacer(Modifier.height(20.dp))
            Pill(m, "retry", stringResource(R.string.retry), { app.refresh(p.id, force = true) }, initial = true)
        } else if (refresh.busy.isEmpty() && (refresh.version > 0 || p.moviesAt > 0)) Message(stringResource(R.string.empty_section)) else Loader(text = stringResource(R.string.loading_catalogue))
        return
    }

    if (Hand.phone) return PhoneHome(m, rows, favChannels.orEmpty())
    if (Look.view == View.ROWS) return HomeRows(m, rows, favChannels.orEmpty(), toTabs)

    var chosen by remember { mutableStateOf(m.values["row"] as Int? ?: rows.first().first) }
    val row = rows.find { it.first == chosen } ?: rows.first()
    var nowKey by remember { mutableStateOf(m.values["now"] as String?) }
    val now = row.second.find { it.key == nowKey } ?: row.second[(m.values["dock/${row.first}"] as Int? ?: 0).coerceIn(row.second.indices)]
    val calm = settled(now)
    val detail by loaded(m, "detail/${calm.key}") { if (calm.item.kind == Kind.LIVE) null else try { repo.detail(p, calm.item) } catch (_: SourceException) { null } }
    val preview = rememberPreview(calm.item.takeIf { it.kind == Kind.LIVE })
    fun open(d: DockItem) = scope.launch {
        val back = if (d.progress != null) dao.resume(d.item) else null
        if (d.item.kind == Kind.LIVE) preview.handOver(d.item.key)
        if (back != null) nav.push(back)
        else if (d.item.kind == Kind.LIVE) nav.push(Route.Channel(d.item, if (row.first == R.string.favourite_channels) favChannels.orEmpty() else listOf(d.item)))
        else nav.push(Route.Details(d.item))
    }

    val enter = remember { FocusRequester() }
    val chip = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().focusRestorer(enter).focusGroup()) {
        // The app's own style starts everything at the left edge; the others are centred, like the TV's home screen.
        val own = Look.style == Style.STREAM
        val mid = if (own) Alignment.CenterStart else Alignment.Center
        Stage(detail?.backdrop ?: calm.wide ?: calm.frame, calm.item.poster, left = own, preview = preview)
        Clock(Modifier.align(Alignment.TopEnd))
        // The words change once the card has finished moving: laying out large type takes longer than a frame.
        val shown = settled(now, 180)
        Column(Modifier.align(if (own) Alignment.TopStart else Alignment.TopCenter).padding(top = 58.dp, start = if (own) Side else 0.dp).height(230.dp), if (own) Arrangement.Bottom else Arrangement.Center, if (own) Alignment.Start else Alignment.CenterHorizontally) {
            val x = shown.progress
            val live = shown.item.kind == Kind.LIVE
            val left = x?.takeIf { it.durationMs > it.positionMs && it.positionMs > 0 }?.let { it.durationMs - it.positionMs }
            val clockNow = minuteClock()
            val top = when {
                live -> stringResource(R.string.live)
                left != null -> meta(length((left / 1000).toInt())?.let { "−$it" }, stringResource(R.string.ends_at, clock(clockNow + left)))
                else -> stringResource(row.first)
            }
            Swap(top, align = mid) { Text(it, style = Type.label) }
            Spacer(Modifier.height(6.dp))
            Swap(shown.item.title, align = mid) { BigTitle(it, if (own) 640.dp else 840.dp, center = !own) }
            Spacer(Modifier.height(8.dp))
            val d = detail.takeIf { calm === shown }
            val about = if (live) rememberGuide(m, shown.item, 300).firstOrNull { it.start <= clockNow }?.title else {
                val episode = x?.takeIf { it.kind == Kind.SERIES }?.let { stringResource(R.string.season_episode, it.season, it.number) }
                meta(episode, (d?.year ?: shown.item.year)?.toString(), d?.genre, length(d?.durationSecs ?: 0), shown.item.quality)
            }
            Swap(about.orEmpty(), align = mid) { Text(it, Modifier.widthIn(max = 700.dp), style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.stay(down = chip).focusGroup()) {
                val under = x != null && !live
                Pill(m, "play", stringResource(if (under) R.string.resume else R.string.play), {
                    if (under || shown.item.kind != Kind.MOVIE) open(shown) else nav.push(Route.Film(shown.item, 0))
                }, icon = Icons.Rounded.PlayArrow)
                AnimatedVisibility(!live, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
                    Box(Modifier.padding(start = 9.dp)) { Pill(m, "more", stringResource(R.string.details), { nav.push(Route.Details(shown.item)) }, icon = Icons.Rounded.Info) }
                }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).padding(bottom = MenuSpace + 8.dp)) {
            Chips(m, rows.map { "${it.first}" }, "${row.first}", chip, { stringResource(it.toInt()) }, { chosen = it.toInt(); m.values["row"] = chosen }, Modifier.padding(bottom = 7.dp))
            Dock(m, "${row.first}", row.second, { it.key }, enter = enter, above = chip) { d, k, onFocus ->
                val focus = { onFocus(); nowKey = d.key; m.values["now"] = d.key }
                val hold = if (d.item.kind == Kind.LIVE) null else ({ nav.push(Route.Details(d.item)) })
                DockCard(
                    m, k, d.frame ?: d.item.poster, if (d === calm) detail?.backdrop ?: d.wide else d.wide, d.item.title, { open(d) }, focus,
                    d.progress?.fraction.takeIf { d.item.kind != Kind.LIVE }, tall = d.item.kind != Kind.LIVE && d.wide == null && d.frame == null, onLongClick = hold, initial = d === row.second.first(),
                    content = if (d.item.kind == Kind.LIVE && d.frame == null) ({ Logo(d.item, Modifier.fillMaxSize(), 14.dp) }) else null,
                )
            }
        }
    }
}

fun CoroutineScope.start(d: DockItem, app: xyz.marclopez.stream.StreamApp, nav: Navigator, channels: List<Item>, preview: Preview?) = launch {
    val back = if (d.progress != null) app.repo.dao.resume(d.item) else null
    if (d.item.kind == Kind.LIVE) preview?.handOver(d.item.key)
    nav.push(back ?: if (d.item.kind == Kind.LIVE) Route.Channel(d.item, channels.takeIf { d.item in it } ?: listOf(d.item)) else Route.Details(d.item))
}

/** One card in a plain row: wide for what was being watched and for channels, tall for the rest. */
@Composable
fun HomeCard(m: ScreenMemory, k: String, d: DockItem, wide: Boolean, onClick: () -> Unit, onFocus: () -> Unit = {}, initial: Boolean = false) {
    val nav = LocalNav.current
    if (wide) WideCard(m, k, (d.wide ?: d.frame?.path ?: d.item.poster), d.item.title, null, d.progress?.fraction.takeIf { d.item.kind != Kind.LIVE }, onClick, initial, onFocus, if (d.item.kind == Kind.LIVE) null else ({ nav.push(Route.Details(d.item)) }))
    else PosterCard(m, k, d.item, onClick, initial = initial, onFocus = onFocus)
}

/** Rows one under the other, with the chosen title above them. */
@Composable
private fun HomeRows(m: ScreenMemory, rows: List<Pair<Int, List<DockItem>>>, channels: List<Item>, toTabs: () -> Unit) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val p = LocalProfile.current
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf(m.values["rows/now"] as String?) }
    val now = rows.firstNotNullOfOrNull { r -> r.second.find { "${r.first}/${it.key}" == key } } ?: rows.first().second.first()
    val calm = settled(now)
    val detail by loaded(m, "detail/${calm.key}") { if (calm.item.kind == Kind.LIVE) null else try { app.repo.detail(p, calm.item) } catch (_: SourceException) { null } }
    val preview = rememberPreview(calm.item.takeIf { it.kind == Kind.LIVE })
    val first = remember { FocusRequester() }
    Box(Modifier.fillMaxSize()) {
        Stage(detail?.backdrop ?: calm.wide ?: calm.frame, calm.item.poster, left = true, preview = preview)
        Clock(Modifier.align(Alignment.TopEnd))
        val shown = settled(now, 180)
        Column(Modifier.padding(start = Side, top = 62.dp).height(178.dp).widthIn(max = 620.dp), Arrangement.Center) {
            Swap(shown.item.title) { BigTitle(it, 600.dp, largest = 46) }
            Spacer(Modifier.height(8.dp))
            val d = detail.takeIf { calm === shown }
            val live = shown.item.kind == Kind.LIVE
            val about = if (live) rememberGuide(m, shown.item, 300).firstOrNull { it.start <= System.currentTimeMillis() }?.title ?: stringResource(R.string.live)
                else meta((d?.year ?: shown.item.year)?.toString(), d?.genre, length(d?.durationSecs ?: 0), shown.item.quality)
            Swap(about) { Text(it, style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Swap(d?.plot) { if (!it.isNullOrBlank()) Text(it, Modifier.padding(top = 8.dp), style = Type.body, maxLines = 3, overflow = TextOverflow.Ellipsis) }
        }
        Pivoted(.17f) {
            LazyColumn(
                Modifier.fillMaxSize().padding(top = 246.dp).focusProperties { onExit = { if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down) toTabs() } }.focusRestorer(first).focusGroup(),
                m.list("home"), contentPadding = PaddingValues(bottom = 60.dp),
            ) {
                items(rows, key = { it.first }) { (id, list) ->
                    val wide = id == R.string.continue_watching || id == R.string.favourite_channels
                    CardRow(m, "$id", stringResource(id), list, { it.key }, enter = first.takeIf { id == rows.first().first }) { d, k ->
                        HomeCard(m, k, d, wide, { scope.start(d, app, nav, channels, preview) }, { key = k; m.values["rows/now"] = k }, initial = d === rows.first().second.first())
                    }
                }
            }
        }
    }
}

/** Large doors to each section, and what was being watched below them. Back always leads here. */
@Composable
private fun HomeTiles(m: ScreenMemory, resume: List<DockItem>, channels: List<Item>, go: (Tab) -> Unit) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val p = LocalProfile.current
    val scope = rememberCoroutineScope()
    val refresh by app.repo.refresh.collectAsState()
    Box(Modifier.fillMaxSize()) {
        Stage(resume.firstOrNull()?.let { it.wide ?: it.frame }, resume.firstOrNull()?.item?.poster)
        Clock(Modifier.align(Alignment.TopEnd))
        Column(Modifier.fillMaxSize().padding(top = 66.dp)) {
            Row(Modifier.padding(horizontal = Side), Arrangement.spacedBy(16.dp)) {
                for ((tab, name, icon, kind) in listOf(
                    Door(Tab.LIVE, R.string.live, Icons.Rounded.LiveTv, Kind.LIVE), Door(Tab.FILMS, R.string.films, Icons.Rounded.Movie, Kind.MOVIE), Door(Tab.SERIES, R.string.series, Icons.Rounded.VideoLibrary, Kind.SERIES),
                )) {
                    val count by loaded(m, "count/$kind", refresh.version) { app.repo.dao.count(p.id, kind) }
                    Tile(m, "tile/$tab", { go(tab) }, Modifier.weight(1f).height(158.dp), initial = tab == Tab.LIVE) { f ->
                        Sign(icon, null, 44.dp, if (f) Ink.onHi else Ink.text)
                        Spacer(Modifier.weight(1f))
                        Words(stringResource(name), style = Type.title, color = if (f) Ink.onHi else Ink.text)
                        Words(count?.takeIf { it > 0 }?.let { NumberFormat.getIntegerInstance().format(it) } ?: " ", style = Type.label, color = if (f) Ink.onHi else Ink.soft)
                    }
                }
            }
            Row(Modifier.padding(start = Side, end = Side, top = 16.dp), Arrangement.spacedBy(16.dp)) {
                for ((key, name, icon, act) in listOf<Four>(
                    Four("guide", R.string.guide, Icons.Rounded.CalendarViewDay) { nav.push(Route.Guide(null)) },
                    Four("search", R.string.search, Icons.Rounded.Search) { go(Tab.SEARCH) },
                    Four("settings", R.string.settings, Icons.Rounded.Settings) { nav.push(Route.Settings) },
                )) Tile(m, "tile/$key", act, Modifier.weight(1f).height(56.dp)) { f ->
                    Row(Modifier.fillMaxHeight(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Sign(icon, null, 21.dp, if (f) Ink.onHi else Ink.text); Words(stringResource(name), style = Type.label, color = if (f) Ink.onHi else Ink.text)
                    }
                }
            }
            if (resume.isNotEmpty()) Box(Modifier.padding(top = 8.dp)) {
                CardRow(m, "again", stringResource(R.string.continue_watching), resume, { it.key }) { d, k -> HomeCard(m, k, d, true, { scope.start(d, app, nav, channels, null) }) }
            }
        }
    }
}

private data class Door(val tab: Tab, val name: Int, val icon: androidx.compose.ui.graphics.vector.ImageVector, val kind: Kind)
private data class Four(val key: String, val name: Int, val icon: androidx.compose.ui.graphics.vector.ImageVector, val act: () -> Unit)

@Composable
private fun Tile(m: ScreenMemory, key: String, onClick: () -> Unit, modifier: Modifier, initial: Boolean = false, content: @Composable ColumnScope.(Boolean) -> Unit) =
    Focusable(m, key, onClick, modifier, initial = initial, scale = 1.03f, shape = corner(20.dp), ring = false) { f ->
        Column(Modifier.fillMaxSize().glass(20.dp).wash(if (f) Ink.hi else Color(0x00FFFFFF)).padding(horizontal = 20.dp, vertical = if (key == "tile/guide" || key == "tile/search" || key == "tile/settings") 0.dp else 18.dp)) { content(f) }
    }
