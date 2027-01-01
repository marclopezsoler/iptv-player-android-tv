package xyz.marclopez.stream.ui

import kotlinx.coroutines.delay
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.source.Kind
import xyz.marclopez.stream.source.Problem
import xyz.marclopez.stream.source.SourceException
import kotlinx.coroutines.launch

@Composable
fun DetailsScreen(m: ScreenMemory, item: Item) {
    val repo = LocalApp.current.repo
    val nav = LocalNav.current
    val p = LocalProfile.current
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<Problem?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf<Int?>(null) }
    val saved by loaded(m, "saved") { repo.dao.detail(p.id, item.kind, item.key) }
    val got by loaded(m, "detail", attempt) {
        problem = null
        Got(try { repo.detail(p, item) } catch (e: SourceException) { problem = e.problem; null })
    }
    val fresh = got?.detail
    val detail = fresh ?: saved
    // Until the provider has answered, the page keeps the places of picture and text, so nothing is pushed down later.
    val known = got != null || (saved?.fetchedAt ?: 0) > 0
    val episodes by loaded(m, "episodes", fresh, problem) { if (item.kind == Kind.SERIES) repo.dao.episodes(p.id, item.key) else emptyList() }
    val progress by remember { repo.dao.progressOf(p.own, item.kind, item.key) }.kept(m, "progress")
    val favourite by remember { repo.dao.isFavourite(p.own, item.kind, item.key) }.kept(m, "fav")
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
    val related by loaded(m, "related", known, detail) { if (!known) null else if (series) emptyList() else repo.related(p.id, item, detail) }
    val groups = related.orEmpty()
    val trailer = rememberTrailer()
    // It opens another app, with all there is in it.
    val kid = LocalKid.current
    val groupName: @Composable (String) -> String = { when (it) { "name" -> stringResource(R.string.similar_titles); "people" -> stringResource(R.string.same_people); else -> category?.label().orEmpty() } }
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(4000); late = true }
    // On a TV the whole page waits a moment. A slow provider does not keep the film from being played.
    if (!Hand.phone && !late && (!known || related == null)) return Box(Modifier.fillMaxSize()) { Stage(null, item.poster, left = true); Loader() }
    if (Hand.phone) return Box(Modifier.fillMaxSize()) { LazyColumn(Modifier.fillMaxSize(), m.list("phone"), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "top") {
            if (known) PhoneArt(detail?.backdrop ?: item.poster ?: detail?.poster, item.title) else Box(Modifier.fillMaxWidth().aspectRatio(4f / 3)) { Loader() }
            Column(Modifier.fillMaxWidth().padding(horizontal = Side)) {
                BigTitle(item.title, 380.dp, largest = 40)
                Text(meta((detail?.year ?: item.year)?.toString(), stars(detail?.rating ?: item.rating), length(detail?.durationSecs ?: 0), item.quality, detail?.genre), Modifier.padding(top = 6.dp, bottom = 14.dp), style = Type.label, color = Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val e = upNext.takeIf { series }
                val x = byKey[if (series) e?.key else item.key]?.takeIf { !it.watched }
                val at = x?.positionMs ?: 0
                Buttons(gap = 9.dp) {
                    val word = stringResource(if (at > 0) R.string.resume else R.string.play)
                    Pill(m, "play", if (e == null) word else word + "  " + stringResource(R.string.season_episode, e.season, e.number), { if (!series) nav.push(Route.Film(item, at)) else if (e != null) nav.push(Route.Show(item, e, at)) }, icon = Ph.Play, enabled = !series || e != null)
                    if (!series && at > 0) RoundButton(m, "again", Ph.Again, stringResource(R.string.start_over)) { nav.push(Route.Film(item, 0)) }
                    Favourite(m, favourite == true) { scope.launch { repo.toggleFavourite(p.own, item.kind, item.key) } }; RoundButton(m, "lists", Ph.List, stringResource(R.string.add_to_list)) { nav.push(Route.Lists(item)) }; LockButton(m, item); SaveButton(m, item, upNext, list)
                    detail?.trailer?.takeIf { !kid }?.let { id -> Pill(m, "trailer", stringResource(R.string.trailer), { trailer(id) }, icon = Ph.Trailer) }
                }
                if (!known) Column(Modifier.padding(top = 20.dp), Arrangement.spacedBy(9.dp)) { for (w in listOf(310, 290, 200)) Placeholders(w.dp, 13.dp, 1) }
                else (detail?.plot ?: item.plot)?.let { Text(it, Modifier.padding(top = 16.dp), style = Type.body) }
                detail?.director?.let { Credit(stringResource(R.string.director), it) }
                detail?.cast?.let { Credit(stringResource(R.string.cast), it) }
                problem?.let {
                    if (series && list.isEmpty()) {
                        Text(problemText(it), Modifier.padding(vertical = 14.dp), style = Type.body, color = Ink.soft)
                        Pill(m, "retry", stringResource(R.string.retry), { attempt++ })
                    }
                }
            }
        }
        if (series && list.isEmpty() && fresh == null && problem == null) item(key = "wait") { Placeholders(128.dp, 72.dp, 3, Modifier.padding(start = Side, top = 20.dp)) }
        if (list.isNotEmpty()) {
            val season = picked ?: m.values["season"] as Int? ?: upNext?.season ?: list.first().season
            if (several) item(key = "seasons") { Chips(m, list.map { "${it.season}" }.distinct(), "$season", chip, { stringResource(R.string.season, it.toInt()) }, { picked = it.toInt(); m.values["season"] = it.toInt() }, Modifier.padding(top = 14.dp)) }
            items(list.filter { it.season == season }, key = { it.key }) { e ->
                val x = byKey[e.key]
                Focusable(m, "episode/${e.key}", { nav.push(Route.Show(item, e, x?.takeIf { !it.watched }?.positionMs ?: 0)) }, Modifier.fillMaxWidth(), lift = false) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = Side, vertical = 7.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Box(Modifier.size(128.dp, 72.dp).clip(corner(10.dp))) {
                            Picture(e.image ?: detail?.backdrop ?: item.poster, item.title, Modifier.fillMaxSize(), plain = false)
                            val done = if (x?.watched == true) 1f else x?.fraction
                            if (done != null && done > 0) Bar(done, Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(8.dp), 3.dp)
                        }
                        val name = TitleCleaner.episode(e.title).let { if (it.isEmpty()) stringResource(R.string.episode, e.number) else "${e.number}. $it" }
                        Text(if (x?.watched == true) "✓ $name" else name, Modifier.weight(1f), style = Type.label, color = if (x?.watched == true) Ink.soft else Ink.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        items(groups, key = { "related/${it.first}" }) { (id, list) -> val name = groupName(id)
            CardRow(m, "related/$id", name, list, { it.key }, all = { nav.push(category?.takeIf { id == "category" }?.let { Route.All(it.kind, it) } ?: Route.Some(name, list)) }) { i, k -> PosterCard(m, k, i, { nav.push(Route.Details(i)) }) } }
    }
        BackArrow(Modifier.padding(start = Side, top = 10.dp))
        if (series) LeadButton(m, item, Modifier.align(Alignment.TopEnd).padding(end = Side, top = 10.dp))
    }
    Box(Modifier.fillMaxSize()) {
        Stage(detail?.backdrop, item.poster ?: detail?.poster, left = true)
        if (Hand.touch) BackArrow(Modifier.padding(start = Side, top = 14.dp))
        Clock(Modifier.align(Alignment.TopEnd))
        var over by remember { mutableStateOf<Item?>(null) }
        val docked = if (series) list.isNotEmpty() || (fresh == null && problem == null) else groups.isNotEmpty()
        Column(Modifier.padding(start = Side + 8.dp, top = 26.dp).height(if (series) 300.dp else if (docked) 336.dp else 480.dp).widthIn(max = 640.dp), Arrangement.Center) {
            Text(meta((detail?.year ?: item.year)?.toString(), detail?.genre, length(detail?.durationSecs ?: 0), item.quality, stars(detail?.rating ?: item.rating)), style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            BigTitle(item.title, 640.dp)
            (detail?.plot ?: item.plot)?.let { Spacer(Modifier.height(8.dp)); Text(it, Modifier.widthIn(max = 520.dp), style = Type.body, maxLines = if (series) 2 else 3, overflow = TextOverflow.Ellipsis) }
            if (!series) {
                detail?.director?.let { Credit(stringResource(R.string.director), it) }
                detail?.cast?.let { Credit(stringResource(R.string.cast), it) }
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.focusRequester(buttons).stay(down = chip.takeIf { several || groups.size > 1 }).focusRestorer().focusGroup(), horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!series) {
                    val x = byKey[item.key]?.takeIf { !it.watched }
                    val at = x?.positionMs ?: 0
                    val left = if (at > 0) x!!.durationMs - at else (detail?.durationSecs ?: 0) * 1000L
                    Pill(m, "play", stringResource(if (at > 0) R.string.resume else R.string.play), { nav.push(Route.Film(item, at)) }, icon = Ph.Play, initial = true)
                    if (at > 0) RoundButton(m, "again", Ph.Again, stringResource(R.string.start_over)) { nav.push(Route.Film(item, 0)) }
                    detail?.trailer?.takeIf { !kid }?.let { id -> Pill(m, "trailer", stringResource(R.string.trailer), { trailer(id) }, icon = Ph.Trailer) }
                    Favourite(m, favourite == true) { scope.launch { repo.toggleFavourite(p.own, item.kind, item.key) } }; RoundButton(m, "lists", Ph.List, stringResource(R.string.add_to_list)) { nav.push(Route.Lists(item)) }; LockButton(m, item); SaveButton(m, item)
                    if (left > 60_000) Text(stringResource(R.string.ends_at, clock(now + left)), Modifier.padding(start = 6.dp), style = Type.label)
                } else {
                    val e = upNext
                    val at = e?.let { byKey[it.key] }?.takeIf { !it.watched }?.positionMs ?: 0
                    Pill(m, "play", if (e == null) stringResource(R.string.play) else stringResource(if (at > 0) R.string.resume else R.string.play) + "  " + stringResource(R.string.season_episode, e.season, e.number), { if (e != null) nav.push(Route.Show(item, e, at)) }, icon = Ph.Play, initial = true, enabled = e != null)
                    detail?.trailer?.takeIf { !kid }?.let { id -> Pill(m, "trailer", stringResource(R.string.trailer), { trailer(id) }, icon = Ph.Trailer) }
                    Favourite(m, favourite == true) { scope.launch { repo.toggleFavourite(p.own, item.kind, item.key) } }; RoundButton(m, "lists", Ph.List, stringResource(R.string.add_to_list)) { nav.push(Route.Lists(item)) }; LockButton(m, item); SaveButton(m, item, upNext, list); LeadButton(m, item, label = true)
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
        if (!series && groups.isNotEmpty()) {
            var group by remember { mutableStateOf(m.values["group"] as String? ?: groups.first().first) }
            val shown = groups.find { it.first == group } ?: groups.first()
            // They stay in the background until the focus comes down to them.
            var inside by remember { mutableStateOf(false) }
            val lit = animateFloatAsState(if (inside) 1f else .34f, tween(260), label = "related")
            Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp).onFocusChanged { inside = it.hasFocus }.graphicsLayer { alpha = lit.value }) {
            if (groups.size > 1) Chips(m, groups.map { it.first }, shown.first, chip, groupName, { group = it; m.values["group"] = it }, Modifier.padding(bottom = 5.dp))
            else Text(groupName(shown.first), Modifier.padding(start = Side, bottom = 9.dp), style = Type.label)
            Dock(m, "related/${shown.first}", shown.second, { it.key }, Modifier.onFocusChanged { if (!it.hasFocus) over = null }, above = if (groups.size > 1) chip else buttons) { i, k, onFocus ->
                DockCard(m, k, i.poster, null, i.title, { nav.push(Route.Details(i)) }, { onFocus(); over = i }, tall = true)
            }
            Box(Modifier.height(20.dp).padding(start = Side)) { Swap(over?.title.orEmpty()) { Text(it, style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis) } }
        } }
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

/** The provider's answer, even when there was nothing in it. */
private class Got(val detail: Detail?)

/** When the next episode of a series is offered. On a TV [label] says so beside it, only while it has the focus. */
@Composable
private fun LeadButton(m: ScreenMemory, series: Item, modifier: Modifier = Modifier, label: Boolean = false) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val viewer = LocalProfile.current.viewer
    val lead = remember { app.repo.dao.lead(xyz.marclopez.stream.catalog.own(series.profileId, viewer), series.key) }.collectAsState(null).value ?: LEAD
    val title = stringResource(R.string.next_button)
    val note = stringResource(R.string.next_button_note)
    val says = stringResource(R.string.next_button_at, span(lead))
    val options = LEADS.map { Option("$it", if (it == LEAD) stringResource(R.string.by_default, span(it)) else span(it)) }
    var focused by remember { mutableStateOf(false) }
    Row(modifier.onFocusChanged { focused = it.hasFocus }, Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
        RoundButton(m, "lead", Ph.Timer, says) { nav.push(Route.Choose(title, options, "$lead", note = note) { app.scope.launch { app.repo.setLead(xyz.marclopez.stream.catalog.own(series.profileId, viewer), series.key, it.toInt()) } }) }
        if (label && focused) Text(says, style = Type.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Favourite(m: ScreenMemory, on: Boolean, onClick: () -> Unit) =
    RoundButton(m, "fav", if (on) Ph.HeartOn else Ph.Heart, stringResource(if (on) R.string.remove_favourite else R.string.add_favourite), onClick = onClick)

@Composable
private fun EpisodeCard(m: ScreenMemory, key: String, image: String?, title: String, watched: Boolean, progress: Float?, onFocus: () -> Unit, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Column(Modifier.width(150.dp).tap(onClick = onClick).onFocusChanged { focused = it.hasFocus }) {
        Focusable(m, key, onClick, onFocus = onFocus, scale = 1f, shape = corner(13.dp), ringWidth = 2.5.dp, lift = false) {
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

/** Hands the trailer to the YouTube app, only when its button is pressed. The app itself never connects there. */
@Composable
private fun rememberTrailer(): (String) -> Unit {
    val app = LocalApp.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val none = stringResource(R.string.no_trailer_app)
    return { id ->
        try { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("vnd.youtube:$id"))) } catch (_: android.content.ActivityNotFoundException) { app.notice.value = none }
    }
}
