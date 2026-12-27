package app.finestra.tv.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.finestra.tv.R
import app.finestra.tv.catalog.*
import app.finestra.tv.source.Kind
import app.finestra.tv.source.SourceException
import kotlinx.coroutines.launch

@Composable
fun ReportTop(state: LazyListState, report: (Boolean) -> Unit) {
    val top by remember { derivedStateOf { state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset < 60 } }
    LaunchedEffect(top) { report(top) }
}

private class Resumable(val item: Item, val progress: Progress, val image: String?, val wide: String?)

@Composable
fun HomeScreen(m: ScreenMemory, onTop: (Boolean) -> Unit) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val p = LocalProfile.current
    val repo = app.repo
    val dao = repo.dao
    val scope = rememberCoroutineScope()
    val refresh by repo.refresh.collectAsState()

    val progress by remember(p.id) { dao.continuing(p.id) }.kept(m, "progress")
    val resumable by loaded(m, "resumable", progress, refresh.version) {
        progress.orEmpty().mapNotNull { x ->
            val item = dao.item(p.id, x.kind, x.group) ?: return@mapNotNull null
            val d = dao.detail(p.id, x.kind, x.group)
            Resumable(item, x, d?.backdrop ?: item.poster, d?.backdrop)
        }
    }
    val favFilms by remember(p.id) { dao.favourites(p.id, Kind.MOVIE) }.kept(m, "favFilms")
    val favSeries by remember(p.id) { dao.favourites(p.id, Kind.SERIES) }.kept(m, "favSeries")
    val favChannels by remember(p.id) { dao.favourites(p.id, Kind.LIVE) }.kept(m, "favChannels")
    val films by loaded(m, "films", refresh.version) { dao.recent(p.id, Kind.MOVIE, 30) }
    val series by loaded(m, "series", refresh.version) { dao.recent(p.id, Kind.SERIES, 30) }

    val resume = resumable ?: return Loader()
    val recent = films ?: return Loader()
    val lead = resume.firstOrNull()?.item ?: recent.firstOrNull() ?: series?.firstOrNull()
    if (lead == null) {
        val problem = refresh.problems.values.firstOrNull()
        if (problem != null && refresh.busy.isEmpty()) Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            Text(problemText(problem), Modifier.widthIn(max = 520.dp), style = Type.row, color = Ink.soft)
            Spacer(Modifier.height(20.dp))
            Pill(m, "retry", stringResource(R.string.retry), { app.refresh(p.id, force = true) }, initial = true)
        } else if (refresh.busy.isEmpty() && refresh.version > 0) Message(stringResource(R.string.empty_section)) else Loader(text = stringResource(R.string.loading_catalogue))
        return
    }

    fun continueWatching(r: Resumable) = scope.launch {
        if (r.item.kind == Kind.MOVIE) nav.push(Route.Film(r.item, r.progress.positionMs))
        else {
            val e = dao.episodes(p.id, r.item.key).find { it.key == r.progress.key }
            nav.push(if (e != null) Route.Show(r.item, e, r.progress.positionMs) else Route.Details(r.item))
        }
    }

    val state = m.list("home")
    ReportTop(state, onTop)
    Pivoted(.34f) {
        LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(bottom = 40.dp)) {
            item(key = "hero") {
                val detail by loaded(m, "lead/${lead.kind}/${lead.key}") { try { repo.detail(p, lead) } catch (_: SourceException) { null } }
                val first = resume.firstOrNull()
                fun showAll() = scope.launch { state.animateScrollToItem(0) }
                Box(Modifier.fillMaxWidth().height(404.dp)) {
                    HeroArt(detail?.backdrop, lead.poster ?: detail?.poster, lead.title, Modifier.fillMaxSize())
                    Column(Modifier.align(Alignment.BottomStart).padding(start = Side, bottom = 22.dp).widthIn(max = 470.dp)) {
                        Text(lead.title, style = Type.hero, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(8.dp))
                        val episode = first?.progress?.takeIf { it.kind == Kind.SERIES }?.let { stringResource(R.string.season, it.season) + ", " + stringResource(R.string.episode, it.number).lowercase() }
                        Text(meta(episode, (detail?.year ?: lead.year)?.toString(), detail?.genre, length(detail?.durationSecs ?: 0), lead.quality), style = Type.label, color = Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        (detail?.plot ?: lead.plot)?.let { Spacer(Modifier.height(8.dp)); Text(it, style = Type.body, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        Spacer(Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Pill(m, "hero/play", stringResource(if (first != null) R.string.resume else R.string.play), {
                                if (first != null) continueWatching(first) else if (lead.kind == Kind.MOVIE) nav.push(Route.Film(lead, 0)) else nav.push(Route.Details(lead))
                            }, icon = Icons.Rounded.PlayArrow, initial = true, onFocus = { showAll() })
                            Pill(m, "hero/more", stringResource(R.string.details), { nav.push(Route.Details(lead)) }, icon = Icons.Rounded.Info, onFocus = { showAll() })
                        }
                    }
                }
            }
            if (resume.isNotEmpty()) item(key = "continue") {
                CardRow(m, "continue", stringResource(R.string.continue_watching), resume, { "${it.item.kind}${it.item.key}" }) { r, k ->
                    val label = if (r.progress.kind == Kind.SERIES) "T${r.progress.season} E${r.progress.number}" else null
                    WideCard(m, k, r.image, r.item.title, label, r.progress.fraction, { continueWatching(r) }, onLongClick = { nav.push(Route.Details(r.item)) })
                }
            }
            posters(m, "favFilms", { stringResource(R.string.favourites) }, favFilms.orEmpty() + favSeries.orEmpty(), nav)
            if (!favChannels.isNullOrEmpty()) item(key = "favChannels") {
                val list = favChannels.orEmpty()
                CardRow(m, "favChannels", stringResource(R.string.favourite_channels), list, { it.key }) { i, k -> ChannelCard(m, k, i) { nav.push(Route.Channel(i, list)) } }
            }
            posters(m, "films", { stringResource(R.string.recent_films) }, recent, nav)
            posters(m, "series", { stringResource(R.string.recent_series) }, series.orEmpty(), nav)
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.posters(m: ScreenMemory, id: String, title: @Composable () -> String, items: List<Item>, nav: Navigator) {
    if (items.isNotEmpty()) item(key = id) {
        CardRow(m, id, title(), items, { "${it.kind}${it.key}" }) { i, k -> PosterCard(m, k, i, { nav.push(Route.Details(i)) }) }
    }
}
