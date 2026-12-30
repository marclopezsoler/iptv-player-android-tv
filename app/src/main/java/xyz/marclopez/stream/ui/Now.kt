package xyz.marclopez.stream.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.Genre
import xyz.marclopez.stream.catalog.OnAir

private const val MOST = 60

/** Everything on right now, by kind of programme. It reads the guide only and opens no channel. */
@Composable
fun NowScreen(m: ScreenMemory) {
    val repo = LocalApp.current.repo
    val nav = LocalNav.current
    val p = LocalProfile.current
    val version by repo.guideVersion.collectAsState()
    val now = minuteClock()
    var asking by remember { mutableStateOf(m.values["now"] == null) }
    LaunchedEffect(Unit) { repo.refreshOnAir(p.id); asking = false }
    val all by loaded(m, "now", version, now / 300_000) { repo.onAir(p) }
    val rows = remember(all, now) {
        val on = all.orEmpty().filter { it.programme.stop > now }.groupBy { it.genre }
        Genre.entries.mapNotNull { g -> on[g]?.let { g to it.take(MOST) } }
    }
    if (rows.isEmpty()) return if (asking || all == null) Loader() else Message(stringResource(R.string.no_guide))
    // The guide arrives bit by bit. Until somebody moves, the view stays at the top when a new first row appears.
    val first = rows.first().let { (g, l) -> "$g/${l.first().channel.key}" }
    var top by remember { mutableStateOf(m.values["top"] as String? ?: first) }
    LaunchedEffect(first) {
        if (first != top && (m.last == null || m.last == top)) { m.last = null; top = first }
        m.values["top"] = top
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = Side, end = if (Hand.phone) Side else 40.dp, top = if (Hand.phone) 14.dp else 27.dp, bottom = 6.dp), Arrangement.SpaceBetween) {
            Text(stringResource(R.string.now_on_tv), style = Type.title)
            Text(clock(now), style = Type.label)
        }
        key(top) { Pivoted(.3f) {
            LazyColumn(Modifier.fillMaxSize(), m.list("rows/$top"), contentPadding = PaddingValues(top = 8.dp, bottom = 60.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                items(rows, key = { it.first }) { (genre, list) ->
                    Column {
                        Text(stringResource(name(genre)), Modifier.padding(start = Side, bottom = 9.dp), style = Type.row)
                        Pivoted(.06f) {
                            LazyRow(state = m.row("row/$genre", 4), contentPadding = PaddingValues(horizontal = Side), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                itemsIndexed(list, key = { _, x -> x.channel.key }) { n, x ->
                                    Card(m, "$genre/${x.channel.key}", x, now, "$genre/${x.channel.key}" == first, { nav.push(Route.Station(x.channel, list.map { it.channel })) }) { nav.push(Route.Channel(x.channel, list.map { it.channel })) }
                                }
                            }
                        }
                    }
                }
            }
        } }
    }
}

private fun name(g: Genre) = when (g) {
    Genre.FOOTBALL -> R.string.football; Genre.SPORT -> R.string.sport; Genre.FILMS -> R.string.films; Genre.NEWS -> R.string.news
    Genre.KIDS -> R.string.kids; Genre.MUSIC -> R.string.music; Genre.OTHER -> R.string.other
}

@Composable
private fun Card(m: ScreenMemory, key: String, x: OnAir, now: Long, first: Boolean, onLong: () -> Unit, onClick: () -> Unit) =
    Focusable(m, key, onClick, onLongClick = onLong, scale = 1.04f, initial = first, lift = false) { focused ->
        Column(Modifier.size(232.dp, 118.dp).wash(if (focused) Ink.lit else Ink.raised).padding(13.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Logo(x.channel, Modifier.size(42.dp, 30.dp).clip(corner(6.dp)), 5.dp)
                Spacer(Modifier.width(9.dp))
                Text(x.channel.title, style = Type.small, color = Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(x.programme.title, Modifier.weight(1f).padding(top = 7.dp), style = Type.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val t = x.programme
            Bar(((now - t.start).toFloat() / (t.stop - t.start)).coerceIn(0f, 1f), Modifier.fillMaxWidth(), 3.dp)
        }
    }
