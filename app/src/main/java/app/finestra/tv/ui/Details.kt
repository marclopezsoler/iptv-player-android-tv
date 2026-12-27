package app.finestra.tv.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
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
import app.finestra.tv.source.Problem
import app.finestra.tv.source.SourceException
import kotlinx.coroutines.launch

@Composable
fun DetailsScreen(m: ScreenMemory, item: Item) {
    val repo = LocalApp.current.repo
    val nav = LocalNav.current
    val p = LocalProfile.current
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<Problem?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val saved by loaded(m, "saved") { repo.dao.detail(p.id, item.kind, item.key) }
    val fresh by loaded(m, "detail", attempt) {
        problem = null
        try { repo.detail(p, item) } catch (e: SourceException) { problem = e.problem; null }
    }
    val detail = fresh ?: saved
    val episodes by loaded(m, "episodes", fresh, problem) { if (item.kind == Kind.SERIES) repo.dao.episodes(p.id, item.key) else emptyList() }
    val progress by remember { repo.dao.progressOf(p.id, item.kind, item.key) }.kept(m, "progress")
    val favourite by remember { repo.dao.isFavourite(p.id, item.kind, item.key) }.kept(m, "fav")
    val history = progress ?: return Loader()
    val list = episodes.orEmpty()
    val byKey = history.associateBy { it.key }

    // The newest unfinished episode, or the one after the last watched, or the first.
    val upNext = remember(history, list) {
        val last = history.firstOrNull()
        val at = list.indexOfFirst { it.key == last?.key }
        when { at < 0 -> list.firstOrNull(); last!!.watched -> list.getOrNull(at + 1) ?: list.first(); else -> list[at] }
    }

    Box(Modifier.fillMaxSize()) {
        val series = item.kind == Kind.SERIES
        HeroArt(detail?.backdrop, item.poster ?: detail?.poster, item.title, Modifier.fillMaxSize(), high = series)
        Column(Modifier.fillMaxSize().then(if (series) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(top = if (series) 84.dp else 0.dp), if (series) Arrangement.Top else Arrangement.Center) {
            Column(Modifier.padding(start = Side).widthIn(max = 500.dp)) {
                Text(item.title, style = Type.hero, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(10.dp))
                Text(meta((detail?.year ?: item.year)?.toString(), detail?.genre, length(detail?.durationSecs ?: 0), item.quality, stars(detail?.rating ?: item.rating)), style = Type.label, color = Ink.soft)
                (detail?.plot ?: item.plot)?.let { Spacer(Modifier.height(12.dp)); Text(it, style = Type.body, maxLines = if (series) 3 else 6, overflow = TextOverflow.Ellipsis) }
                if (!series) {
                    detail?.director?.let { Credit(stringResource(R.string.director), it) }
                    detail?.cast?.let { Credit(stringResource(R.string.cast), it) }
                }
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!series) {
                        val at = byKey[item.key]?.takeIf { !it.watched }?.positionMs ?: 0
                        Pill(m, "play", stringResource(if (at > 0) R.string.resume else R.string.play), { nav.push(Route.Film(item, at)) }, icon = Icons.Rounded.PlayArrow, initial = true)
                        if (at > 0) Pill(m, "again", stringResource(R.string.start_over), { nav.push(Route.Film(item, 0)) }, icon = Icons.Rounded.Replay)
                    } else {
                        val e = upNext
                        val at = e?.let { byKey[it.key] }?.takeIf { !it.watched }?.positionMs ?: 0
                        Pill(m, "play", if (e == null) stringResource(R.string.play) else stringResource(if (at > 0) R.string.resume else R.string.play) + "  " + stringResource(R.string.season_episode, e.season, e.number), { if (e != null) nav.push(Route.Show(item, e, at)) }, icon = Icons.Rounded.PlayArrow, initial = true, enabled = e != null)
                    }
                    Pill(m, "fav", stringResource(if (favourite == true) R.string.remove_favourite else R.string.add_favourite), { scope.launch { repo.toggleFavourite(p.id, item.kind, item.key) } }, icon = if (favourite == true) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder)
                }
                problem?.let {
                    if (series && list.isEmpty()) {
                        Spacer(Modifier.height(18.dp)); Text(problemText(it), style = Type.body, color = Ink.soft); Spacer(Modifier.height(10.dp))
                        Pill(m, "retry", stringResource(R.string.retry), { attempt++ })
                    }
                }
            }
            if (series && list.isEmpty() && fresh == null && problem == null) Placeholders(214.dp, 120.dp, 4, Modifier.padding(start = Side, top = 40.dp))
            if (list.isNotEmpty()) Appear(Unit, dy = 24.dp) { Column {
                val seasons = remember(list) { list.map { it.season }.distinct() }
                var season by remember(seasons) { mutableIntStateOf(m.values["season"] as Int? ?: upNext?.season ?: seasons.first()) }
                Spacer(Modifier.height(22.dp))
                if (seasons.size > 1) Pivoted(.1f) {
                    LazyRow(state = m.list("seasons"), contentPadding = PaddingValues(horizontal = Side, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(seasons) { s -> Pill(m, "season/$s", stringResource(R.string.season, s), { season = s; m.values["season"] = s }, selected = s == season) }
                    }
                }
                val shown = remember(list, season) { list.filter { it.season == season } }
                val row = m.list("episodes/$season")
                LaunchedEffect(season) { if (m.values.put("placed/$season", true) == null) shown.indexOfFirst { it.key == upNext?.key }.takeIf { it > 0 }?.let { row.scrollToItem(it) } }
                Pivoted(.05f) {
                    LazyRow(state = row, contentPadding = PaddingValues(start = Side, end = Side, top = 12.dp, bottom = 36.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(shown, key = { it.key }) { e ->
                            val x = byKey[e.key]
                            val name = stringResource(R.string.episode, e.number)
                            WideCard(m, "ep/${e.key}", e.image ?: detail?.backdrop ?: item.poster, TitleCleaner.episode(e.title).let { if (it.isEmpty()) name else "${e.number}. $it" }, meta(length(e.durationSecs), if (x?.watched == true) "✓" else null), if (x?.watched == true) 1f else x?.fraction, { nav.push(Route.Show(item, e, x?.takeIf { !it.watched }?.positionMs ?: 0)) })
                        }
                    }
                }
            } }
        }
    }
}

@Composable
private fun Credit(label: String, value: String) {
    Spacer(Modifier.height(8.dp))
    Row { Text("$label  ", style = Type.small, color = Ink.soft); Text(value, style = Type.small, maxLines = 2, overflow = TextOverflow.Ellipsis) }
}
