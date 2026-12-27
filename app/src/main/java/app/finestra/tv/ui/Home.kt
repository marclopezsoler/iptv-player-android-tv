package app.finestra.tv.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.finestra.tv.R
import app.finestra.tv.catalog.*
import app.finestra.tv.source.Kind
import app.finestra.tv.source.SourceException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

@Composable
fun ReportTop(state: LazyListState, report: (Boolean) -> Unit) {
    val top by remember { derivedStateOf { state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset < 60 } }
    LaunchedEffect(top) { report(top) }
}

/** One thing in the dock and what the screen says about it while it is chosen. */
private class DockItem(val item: Item, val progress: Progress?, val wide: String?, val frame: java.io.File? = null) { val key get() = "${item.kind}${item.key}" }

@Composable
fun HomeScreen(m: ScreenMemory) {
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
    if (rows.isEmpty()) {
        val problem = refresh.problems.values.firstOrNull()
        if (problem != null && refresh.busy.isEmpty()) Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            Text(problemText(problem), Modifier.widthIn(max = 520.dp), style = Type.row, color = Ink.soft)
            Spacer(Modifier.height(20.dp))
            Pill(m, "retry", stringResource(R.string.retry), { app.refresh(p.id, force = true) }, initial = true)
        } else if (refresh.busy.isEmpty() && (refresh.version > 0 || p.moviesAt > 0)) Message(stringResource(R.string.empty_section)) else Loader(text = stringResource(R.string.loading_catalogue))
        return
    }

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
        Stage(detail?.backdrop ?: calm.wide ?: calm.frame, calm.item.poster, preview = preview)
        Clock(Modifier.align(Alignment.TopEnd))
        // The words change once the card has finished moving: laying out large type takes longer than a frame.
        val shown = settled(now, 180)
        Crumbs(stringResource(R.string.home), stringResource(row.first), at = row.second.indexOf(now) + 1, of = row.second.size)
        Column(Modifier.align(Alignment.TopCenter).padding(top = 58.dp).height(230.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            val x = shown.progress
            val live = shown.item.kind == Kind.LIVE
            val left = x?.takeIf { it.durationMs > it.positionMs && it.positionMs > 0 }?.let { it.durationMs - it.positionMs }
            val clockNow = minuteClock()
            val top = when {
                live -> stringResource(R.string.live)
                left != null -> meta(length((left / 1000).toInt())?.let { "−$it" }, stringResource(R.string.ends_at, clock(clockNow + left)))
                else -> stringResource(row.first)
            }
            Swap(top, align = Alignment.Center) { Text(it, style = Type.label) }
            Spacer(Modifier.height(6.dp))
            Swap(shown.item.title, align = Alignment.Center) { BigTitle(it, 840.dp, center = true) }
            Spacer(Modifier.height(8.dp))
            val d = detail.takeIf { calm === shown }
            val about = if (live) rememberGuide(m, shown.item, 300).firstOrNull { it.start <= clockNow }?.title else {
                val episode = x?.takeIf { it.kind == Kind.SERIES }?.let { stringResource(R.string.season_episode, it.season, it.number) }
                meta(episode, (d?.year ?: shown.item.year)?.toString(), d?.genre, length(d?.durationSecs ?: 0), shown.item.quality)
            }
            Swap(about.orEmpty(), align = Alignment.Center) { Text(it, Modifier.widthIn(max = 700.dp), style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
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
