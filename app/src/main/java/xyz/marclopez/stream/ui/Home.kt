package xyz.marclopez.stream.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
class DockItem(val item: Item, val progress: Progress?, val wide: String?, val frame: java.io.File? = null, /** The name of the viewer's own list this stands in. */ val of: String? = null) { val key get() = "${item.kind}${item.key}" }

@Composable
fun HomeScreen(m: ScreenMemory, toTabs: () -> Unit, go: (Tab) -> Unit) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val p = LocalProfile.current
    val repo = app.repo
    val dao = repo.dao
    val scope = rememberCoroutineScope()
    val refresh by repo.refresh.collectAsState()

    val progress by remember(p.own) { combine(dao.continuing(p.own), dao.recentChannels(p.own)) { a, b -> (a + b.take(4)).sortedByDescending { it.updatedAt } } }.kept(m, "progress")
    val resumable by loaded(m, "resumable", progress, refresh.version) {
        progress?.mapNotNull { x -> dao.item(p.id, x.kind, x.group)?.let { DockItem(it, x, dao.detail(p.id, x.kind, x.group)?.backdrop, app.homeArt.frameOf(shelfId(p.id, x.kind, x.group))) } }
    }
    val favFilms by remember(p.own) { dao.favourites(p.own, Kind.MOVIE) }.kept(m, "favFilms")
    val favSeries by remember(p.own) { dao.favourites(p.own, Kind.SERIES) }.kept(m, "favSeries")
    val favChannels by remember(p.own) { dao.favourites(p.own, Kind.LIVE) }.kept(m, "favChannels")
    val mine by remember(p.own) { dao.mostWatched(p.own) }.kept(m, "mine")
    val lists by remember(p.own) { combine(dao.lists(p.own), dao.listed(p.own)) { l, all -> l.map { x -> x to all.filter { it.listId == x.id }.map { it.item } } } }.kept(m, "lists")
    val films by loaded(m, "films", refresh.version) { dao.recent(p.id, Kind.MOVIE, 30) }
    val series by loaded(m, "series", refresh.version) { dao.recent(p.id, Kind.SERIES, 30) }
    val yearFilms by loaded(m, "yearFilms", refresh.version) { repo.ofTheYear(p.id, Kind.MOVIE, java.time.Year.now().value, 30) }
    val yearSeries by loaded(m, "yearSeries", refresh.version) { repo.ofTheYear(p.id, Kind.SERIES, java.time.Year.now().value, 30) }

    val resume = resumable ?: return Loader()
    val recent = films ?: return Loader()
    if (favFilms == null || favSeries == null || favChannels == null || mine == null || lists == null || series == null || yearFilms == null || yearSeries == null) return Loader()
    val rows = remember(resume, recent, favFilms, favSeries, favChannels, mine, lists, series, yearFilms, yearSeries) {
        fun plain(l: List<Item>?) = l.orEmpty().map { DockItem(it, null, null) }
        listOf(R.string.favourites to plain(favFilms) + plain(favSeries), R.string.continue_watching to resume, R.string.favourite_channels to plain(favChannels), R.string.your_channels to plain(mine).takeIf { it.size > 1 }.orEmpty(), *lists.orEmpty().map { (l, all) -> -l.id.toInt() to all.map { DockItem(it, null, null, of = l.name) } }.toTypedArray(), R.string.recent_films to plain(recent), R.string.films to plain(yearFilms), R.string.recent_series to plain(series), R.string.series to plain(yearSeries))
            .filter { it.second.isNotEmpty() }
    }
    if (Look.view == View.TILES && !Hand.phone) return HomeTiles(m, rows.find { it.first == R.string.continue_watching }?.second.orEmpty(), favChannels.orEmpty(), go)
    if (rows.isEmpty() && p.login == Login.FILES && refresh.busy.isEmpty()) return NoFiles(m, p)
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
        val back = if (d.progress != null) dao.resume(d.item, p.viewer) else null
        if (d.item.kind == Kind.LIVE) preview.handOver(d.item.key)
        if (back != null) nav.push(back)
        else if (d.item.kind == Kind.LIVE) nav.push(Route.Channel(d.item, row.channels(listOf(d.item))))
        else nav.push(Route.Details(d.item))
    }

    val enter = remember { FocusRequester() }
    val chip = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().focusRestorer(enter).focusGroup()) {
        Stage(detail?.backdrop ?: calm.wide ?: calm.frame, calm.item.poster, left = true, preview = preview)
        Clock(Modifier.align(Alignment.TopEnd))
        // The words change once the card has finished moving: laying out large type takes longer than a frame.
        val shown = settled(now, 180)
        Column(Modifier.padding(top = 58.dp, start = Side).height(258.dp), Arrangement.Bottom) {
            val x = shown.progress
            val live = shown.item.kind == Kind.LIVE
            val left = x?.takeIf { it.durationMs > it.positionMs && it.positionMs > 0 }?.let { it.durationMs - it.positionMs }
            val clockNow = minuteClock()
            val top = when {
                live -> stringResource(R.string.live)
                left != null -> meta(length((left / 1000).toInt())?.let { "−$it" }, stringResource(R.string.ends_at, clock(clockNow + left)))
                else -> rowName(row.first, row.second)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (live) Box(Modifier.padding(end = 8.dp).size(8.dp).background(Ink.live, CircleShape))
                Swap(top) { Text(it, style = Type.label) }
            }
            Spacer(Modifier.height(6.dp))
            Swap(shown.item.title) { BigTitle(it, 640.dp) }
            Spacer(Modifier.height(8.dp))
            val d = detail.takeIf { calm === shown }
            val about = if (live) rememberGuide(m, shown.item, 300).firstOrNull { it.start <= clockNow }?.title else {
                val episode = x?.takeIf { it.kind == Kind.SERIES }?.let { stringResource(R.string.season_episode, it.season, it.number) }
                meta(episode, (d?.year ?: shown.item.year)?.toString(), d?.genre, length(d?.durationSecs ?: 0), shown.item.quality)
            }
            Swap(about.orEmpty()) { Text(it, Modifier.widthIn(max = 700.dp), style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.stay(down = chip).focusGroup()) {
                val under = x != null && !live
                Pill(m, "play", stringResource(if (under) R.string.resume else R.string.play), {
                    if (under || shown.item.kind != Kind.MOVIE) open(shown) else nav.push(Route.Film(shown.item, 0))
                }, icon = Ph.Play)
                AnimatedVisibility(!live, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
                    Box(Modifier.padding(start = 9.dp)) { Pill(m, "more", stringResource(R.string.details), { nav.push(Route.Details(shown.item)) }, icon = Ph.Info) }
                }
                val whole = wholeOf(row.first, row.second, rowName(row.first, row.second)).takeIf { it is Route.All || row.second.size > 6 }
                AnimatedVisibility(whole != null, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
                    Box(Modifier.padding(start = 9.dp)) { Pill(m, "whole", stringResource(R.string.see_all), { if (whole != null) nav.push(whole) }, icon = Ph.Grid) }
                }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).padding(bottom = MenuSpace + 8.dp)) {
            Chips(m, rows.map { "${it.first}" }, "${row.first}", chip, { id -> rows.find { "${it.first}" == id }?.let { rowName(it.first, it.second) }.orEmpty() }, { chosen = it.toInt(); m.values["row"] = chosen }, Modifier.padding(bottom = 7.dp))
            Dock(m, "${row.first}", row.second, { it.key }, enter = enter, above = chip) { d, k, onFocus ->
                val focus = { onFocus(); nowKey = d.key; m.values["now"] = d.key }
                val hold = { app.habits.short("holdcard"); nav.push(if (d.item.kind == Kind.LIVE) Route.Station(d.item, row.channels(emptyList())) else Route.Details(d.item)) }
                DockCard(
                    m, k, d.frame ?: d.item.poster, if (d === calm) detail?.backdrop ?: d.wide else d.wide, d.item.title, { open(d) }, focus,
                    d.progress?.fraction.takeIf { d.item.kind != Kind.LIVE }, tall = d.item.kind != Kind.LIVE && d.wide == null && d.frame == null, onLongClick = hold, initial = d === row.second.first(),
                    content = if (d.item.kind == Kind.LIVE && d.frame == null) ({ Logo(d.item, Modifier.fillMaxSize(), 14.dp) }) else null,
                )
            }
        }
    }
}

/** The channels of a row, to go through one after another. What was being watched is no such row. */
fun Pair<Int, List<DockItem>>.channels(otherwise: List<Item>) = if (first == R.string.continue_watching) otherwise else second.map { it.item }.filter { it.kind == Kind.LIVE }

/** The rows of one year say which, and the viewer's own lists have names. */
@Composable
fun rowName(id: Int, list: List<DockItem>) = list.firstOrNull()?.of ?: stringResource(id) + if (id == R.string.films || id == R.string.series) " ${list.first().item.year}" else ""

/** The whole of a row: endless for the catalogue, the same titles in a grid for the rest. */
fun wholeOf(id: Int, list: List<DockItem>, name: String): Route = when (id) {
    R.string.recent_films -> Route.All(Kind.MOVIE, null)
    R.string.recent_series -> Route.All(Kind.SERIES, null)
    R.string.films -> Route.All(Kind.MOVIE, null, list.first().item.year)
    R.string.series -> Route.All(Kind.SERIES, null, list.first().item.year)
    else -> Route.Some(name, list.map { it.item }, id == R.string.continue_watching)
}

fun CoroutineScope.start(d: DockItem, app: xyz.marclopez.stream.StreamApp, nav: Navigator, channels: List<Item>, preview: Preview?) = launch {
    val back = if (d.progress != null) app.repo.dao.resume(d.item, viewerOf(d.progress.profileId)) else null
    if (d.item.kind == Kind.LIVE) preview?.handOver(d.item.key)
    nav.push(back ?: if (d.item.kind == Kind.LIVE) Route.Channel(d.item, channels.takeIf { d.item in it } ?: listOf(d.item)) else Route.Details(d.item))
}

/** One card in a plain row: wide for what was being watched and for channels, tall for the rest. */
@Composable
fun HomeCard(m: ScreenMemory, k: String, d: DockItem, wide: Boolean, onClick: () -> Unit, onFocus: () -> Unit = {}, initial: Boolean = false) {
    val nav = LocalNav.current; val app = LocalApp.current
    if (wide || d.item.kind == Kind.LIVE) WideCard(m, k, (d.wide ?: d.frame?.path ?: d.item.poster), d.item.title, null, d.progress?.fraction.takeIf { d.item.kind != Kind.LIVE }, onClick, initial, onFocus, { app.habits.short("holdcard"); nav.push(if (d.item.kind == Kind.LIVE) Route.Station(d.item) else Route.Details(d.item)) })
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
        Column(Modifier.padding(start = Side, top = 62.dp).height(178.dp).widthIn(max = 620.dp), Arrangement.Bottom) {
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
                    val wide = id == R.string.continue_watching || id == R.string.favourite_channels || id == R.string.your_channels
                    val rowTitle = rowName(id, list)
                    val whole = wholeOf(id, list, rowTitle).takeIf { it is Route.All || list.size > 6 }
                    CardRow(m, "$id", rowName(id, list), list, { it.key }, enter = first.takeIf { id == rows.first().first }, more = if (whole == null) null else ({
                        Focusable(m, "$id/more", { nav.push(whole) }, lift = false) { SeeAll(list.last().item.poster, it) }
                    }), all = { nav.push(wholeOf(id, list, rowTitle)) }) { d, k ->
                        HomeCard(m, k, d, wide, { scope.start(d, app, nav, (id to list).channels(channels), preview) }, { key = k; m.values["rows/now"] = k }, initial = d === rows.first().second.first())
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
            Row(Modifier.padding(horizontal = Side).pointedAt(MENU, false), Arrangement.spacedBy(16.dp)) {
                for ((tab, name, icon, kind) in listOf(
                    Door(Tab.LIVE, R.string.live, Ph.Tv, Kind.LIVE), Door(Tab.FILMS, R.string.films, Ph.Film, Kind.MOVIE), Door(Tab.SERIES, R.string.series, Ph.Series, Kind.SERIES),
                ).filter { it.tab in p.tabs }) {
                    val count by loaded(m, "count/$kind", refresh.version) { app.repo.dao.count(p.id, kind) }
                    Tile(m, "tile/$tab", { go(tab) }, Modifier.weight(1f).height(158.dp), initial = tab == p.tabs.minByOrNull { when (it) { Tab.LIVE -> 0; Tab.FILMS -> 1; Tab.SERIES -> 2; else -> 3 } }) { f ->
                        Sign(icon, null, 44.dp, if (f) Ink.onHi else Ink.text)
                        Spacer(Modifier.weight(1f))
                        Words(stringResource(name), style = Type.title, color = if (f) Ink.onHi else Ink.text)
                        Words(count?.takeIf { it > 0 }?.let { NumberFormat.getIntegerInstance().format(it) } ?: " ", style = Type.label, color = if (f) Ink.onHi else Ink.soft)
                    }
                }
            }
            Row(Modifier.padding(start = Side, end = Side, top = 16.dp), Arrangement.spacedBy(16.dp)) {
                for ((key, name, icon, act) in listOfNotNull<Four>(
                    if (Tab.LIVE in p.tabs) Four("guide", R.string.guide, Ph.Guide) { nav.push(Route.Guide(null)) } else null,
                    Four("search", R.string.search, Ph.Search) { go(Tab.SEARCH) },
                    Four("settings", R.string.settings, Ph.Gear) { nav.push(Route.Settings) },
                )) Tile(m, "tile/$key", act, Modifier.weight(1f).height(56.dp)) { f ->
                    Row(Modifier.fillMaxHeight(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Sign(icon, null, 21.dp, if (f) Ink.onHi else Ink.text); Words(stringResource(name), style = Type.label, color = if (f) Ink.onHi else Ink.text)
                    }
                }
                if (LocalHelper.current?.inMenu == true) MenuBall(Tab.HOME, Modifier.size(56.dp))
            }
            if (resume.isNotEmpty()) Box(Modifier.padding(top = 8.dp)) {
                val name = stringResource(R.string.continue_watching)
                CardRow(m, "again", name, resume, { it.key }, all = { nav.push(wholeOf(R.string.continue_watching, resume, name)) }) { d, k -> HomeCard(m, k, d, true, { scope.start(d, app, nav, channels, null) }) }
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
