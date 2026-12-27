package app.finestra.tv.ui

import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.focus.onFocusChanged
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

    val series = item.kind == Kind.SERIES
    val now = minuteClock()
    val chip = remember { FocusRequester() }
    val buttons = remember { FocusRequester() }
    val several = remember(list) { list.distinctBy { it.season }.size > 1 }
    val category by loaded(m, "category") { repo.dao.categoriesOnce(p.id, item.kind).find { it.remoteId == item.categoryId } }
    val similar by loaded(m, "similar") { if (series) emptyList() else repo.dao.row(p.id, item.kind, item.categoryId, 21).filter { it.key != item.key }.take(20) }
    Box(Modifier.fillMaxSize()) {
        Stage(detail?.backdrop, item.poster ?: detail?.poster, left = true)
        Clock(Modifier.align(Alignment.TopEnd))
        var over by remember { mutableStateOf<Item?>(null) }
        Crumbs(stringResource(if (series) R.string.series else R.string.films), category?.label(), at = similar.orEmpty().indexOf(over) + 1, of = similar.orEmpty().size)
        val docked = if (series) list.isNotEmpty() || (fresh == null && problem == null) else !similar.isNullOrEmpty()
        Column(Modifier.padding(start = Side + 8.dp, top = 48.dp).height(if (series) 280.dp else if (docked) 300.dp else 460.dp).widthIn(max = 640.dp), Arrangement.Center) {
            Text(meta((detail?.year ?: item.year)?.toString(), detail?.genre, length(detail?.durationSecs ?: 0), item.quality, stars(detail?.rating ?: item.rating)), style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            BigTitle(item.title, 640.dp)
            (detail?.plot ?: item.plot)?.let { Spacer(Modifier.height(8.dp)); Text(it, Modifier.widthIn(max = 520.dp), style = Type.body, maxLines = if (series) 2 else 3, overflow = TextOverflow.Ellipsis) }
            if (!series) {
                detail?.director?.let { Credit(stringResource(R.string.director), it) }
                detail?.cast?.let { Credit(stringResource(R.string.cast), it) }
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.focusRequester(buttons).stay(down = chip.takeIf { several }).focusRestorer().focusGroup(), horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!series) {
                    val x = byKey[item.key]?.takeIf { !it.watched }
                    val at = x?.positionMs ?: 0
                    val left = if (at > 0) x!!.durationMs - at else (detail?.durationSecs ?: 0) * 1000L
                    Pill(m, "play", stringResource(if (at > 0) R.string.resume else R.string.play), { nav.push(Route.Film(item, at)) }, icon = Icons.Rounded.PlayArrow, initial = true)
                    if (at > 0) RoundButton(m, "again", Icons.Rounded.Replay, stringResource(R.string.start_over)) { nav.push(Route.Film(item, 0)) }
                    Favourite(m, favourite == true) { scope.launch { repo.toggleFavourite(p.id, item.kind, item.key) } }
                    if (left > 60_000) Text(stringResource(R.string.ends_at, clock(now + left)), Modifier.padding(start = 6.dp), style = Type.label)
                } else {
                    val e = upNext
                    val at = e?.let { byKey[it.key] }?.takeIf { !it.watched }?.positionMs ?: 0
                    Pill(m, "play", if (e == null) stringResource(R.string.play) else stringResource(if (at > 0) R.string.resume else R.string.play) + "  " + stringResource(R.string.season_episode, e.season, e.number), { if (e != null) nav.push(Route.Show(item, e, at)) }, icon = Icons.Rounded.PlayArrow, initial = true, enabled = e != null)
                    Favourite(m, favourite == true) { scope.launch { repo.toggleFavourite(p.id, item.kind, item.key) } }
                }
            }
            problem?.let {
                if (series && list.isEmpty()) {
                    Spacer(Modifier.height(16.dp)); Text(problemText(it), style = Type.body, color = Ink.soft); Spacer(Modifier.height(10.dp))
                    Pill(m, "retry", stringResource(R.string.retry), { attempt++ })
                }
            }
        }
        if (series && list.isEmpty() && docked) Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = Side, vertical = 26.dp).fillMaxWidth().height(134.dp).glass(), Alignment.CenterStart) { Placeholders(150.dp, 84.dp, 5, Modifier.padding(start = 15.dp)) }
        val more = similar
        if (!series && !more.isNullOrEmpty()) Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 26.dp)) {
            Row(Modifier.padding(start = Side + 17.dp, end = Side, bottom = 9.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(category?.label().orEmpty(), style = Type.label, color = Ink.soft)
                Swap(over?.title.orEmpty()) { Text(it, style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            Dock(m, "similar", more, { it.key }, Modifier.onFocusChanged { if (!it.hasFocus) over = null }, above = buttons) { i, k, onFocus ->
                DockCard(m, k, i.poster, null, i.title, { nav.push(Route.Details(i)) }, { onFocus(); over = i }, tall = true)
            }
        }
        if (list.isNotEmpty()) Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 26.dp)) {
            val seasons = remember(list) { list.map { it.season }.distinct() }
            var season by remember(seasons) { mutableIntStateOf(m.values["season"] as Int? ?: upNext?.season ?: seasons.first()) }
            if (several) Chips(m, seasons.map { "$it" }, "$season", chip, { stringResource(R.string.season, it.toInt()) }, { season = it.toInt(); m.values["season"] = season }, Modifier.padding(bottom = 7.dp))
            run {
                val shown = remember(list, season) { list.filter { it.season == season } }
                Dock(m, "episodes/$season", shown, { it.key }, height = 134.dp, start = maxOf(0, shown.indexOfFirst { it.key == upNext?.key }), above = if (several) chip else buttons) { e, k, onFocus ->
                    val x = byKey[e.key]
                    val name = stringResource(R.string.episode, e.number)
                    EpisodeCard(m, k, e.image ?: detail?.backdrop ?: item.poster, TitleCleaner.episode(e.title).let { if (it.isEmpty()) name else "${e.number}. $it" }, x?.watched == true, if (x?.watched == true) 1f else x?.fraction, onFocus) {
                        nav.push(Route.Show(item, e, x?.takeIf { !it.watched }?.positionMs ?: 0))
                    }
                }
            }
        }
    }
}

@Composable
private fun Favourite(m: ScreenMemory, on: Boolean, onClick: () -> Unit) =
    RoundButton(m, "fav", if (on) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, stringResource(if (on) R.string.remove_favourite else R.string.add_favourite), onClick)

@Composable
private fun EpisodeCard(m: ScreenMemory, key: String, image: String?, title: String, watched: Boolean, progress: Float?, onFocus: () -> Unit, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(Modifier.width(150.dp).onFocusChanged { focused = it.hasFocus }) {
        Focusable(m, key, onClick, onFocus = onFocus, scale = 1f, shape = RoundedCornerShape(13.dp), ringWidth = 2.5.dp, lift = false) {
            Picture(image, title, Modifier.fillMaxWidth().height(84.dp))
            if (progress != null && progress > 0) Bar(progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(9.dp), 3.dp)
        }
        Spacer(Modifier.height(6.dp))
        Words(if (watched) "✓ $title" else title, Modifier.padding(horizontal = 3.dp), Type.small, if (focused) Ink.text else Ink.soft)
    }
}

@Composable
private fun Credit(label: String, value: String) {
    Spacer(Modifier.height(8.dp))
    Row { Text("$label  ", style = Type.small, color = Ink.soft); Text(value, style = Type.small, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}
