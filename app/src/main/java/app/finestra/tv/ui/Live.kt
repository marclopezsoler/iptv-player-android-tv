package app.finestra.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.finestra.tv.R
import app.finestra.tv.catalog.*
import app.finestra.tv.source.Kind
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

const val FAVOURITES = "\u0000fav"
private const val HOUR = 3_600_000L

fun clock(t: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(t))

@Composable
fun minuteClock(): Long {
    val t by produceState(System.currentTimeMillis()) { while (true) { delay(30_000); value = System.currentTimeMillis() } }
    return t
}

@Composable
fun rememberGuide(m: ScreenMemory, item: Item, wait: Long): List<Programme> {
    val repo = LocalApp.current.repo
    val p = LocalProfile.current
    val now = minuteClock()
    val version by repo.guideVersion.collectAsState()
    val list by loaded(m, "guide/${item.key}", now / (HOUR / 2), version) {
        delay(wait)
        repo.guide(p, item, now, now + 6 * HOUR)
    }
    return list.orEmpty().filter { it.stop > now }
}

@Composable
fun LiveScreen(m: ScreenMemory) {
    val app = LocalApp.current
    val repo = app.repo
    val nav = LocalNav.current
    val p = LocalProfile.current
    val scope = rememberCoroutineScope()
    val refresh by repo.refresh.collectAsState()
    val all by remember(p.id) { repo.dao.categories(p.id, Kind.LIVE) }.kept(m, "categories")
    val favourites by remember(p.id) { repo.dao.favourites(p.id, Kind.LIVE) }.kept(m, "favourites")
    val list = all?.filter { !it.hidden } ?: return Loader()
    val fav = favourites ?: return Loader()
    if (list.isEmpty() && Kind.LIVE in refresh.busy) return Loader(text = stringResource(R.string.loading_catalogue))
    if (list.isEmpty()) return Message(refresh.problems[Kind.LIVE]?.let { problemText(it) } ?: stringResource(R.string.empty_section))

    var chosen by remember { mutableStateOf(m.values["chosen"] as String? ?: if (fav.isNotEmpty()) FAVOURITES else list.first().remoteId) }
    val stored by loaded(m, "channels/$chosen", refresh.version) {
        if (chosen == FAVOURITES) emptyList() else { delay(120); repo.dao.channels(p.id, chosen) }
    }
    val channels = if (chosen == FAVOURITES) fav else stored.orEmpty()
    // Playlist guides come as one large file, read again only when a category without guide data is opened.
    if (p.login != Login.XTREAM && chosen != FAVOURITES) LaunchedEffect(chosen) {
        delay(1500)
        if (m.values.put("asked/$chosen", true) != null) return@LaunchedEffect
        repo.dao.opened(p.id, Kind.LIVE, chosen, System.currentTimeMillis())
        val now = System.currentTimeMillis()
        if (repo.dao.channels(p.id, chosen).take(30).all { repo.guide(p, it, now, now + HOUR).isEmpty() }) app.scope.launch { repo.refreshGuide(p.id, force = true) }
    }
    var focusedChannel by remember { mutableStateOf(m.values["channel"] as Item?) }
    val favKeys = remember(fav) { fav.mapTo(HashSet()) { it.key } }

    Row(Modifier.fillMaxSize().padding(top = 78.dp)) {
        LazyColumn(Modifier.width(224.dp).fillMaxHeight().focusRestorer(), m.list("categories"), contentPadding = PaddingValues(start = Side, end = 8.dp, top = 6.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            item(key = "guide") { SideItem(m, "guide", stringResource(R.string.guide), false, { nav.push(Route.Guide(chosen.takeIf { it != FAVOURITES })) }) }
            if (fav.isNotEmpty()) item(key = FAVOURITES) { SideItem(m, "cat/$FAVOURITES", stringResource(R.string.favourites), chosen == FAVOURITES, {}) { chosen = FAVOURITES; m.values["chosen"] = chosen } }
            items(list, key = { it.remoteId }) { c ->
                SideItem(m, "cat/${c.remoteId}", c.label(), chosen == c.remoteId, {}) { chosen = c.remoteId; m.values["chosen"] = chosen }
            }
            item(key = "edit") { SideItem(m, "edit", stringResource(R.string.edit_categories), false, { nav.push(Route.Categories(Kind.LIVE)) }) }
        }
        val ready = chosen == FAVOURITES || stored != null
        if (!ready) Loader(Modifier.weight(1f).fillMaxHeight())
        else Appear(chosen, dy = 14.dp, modifier = Modifier.weight(1f)) { Pivoted(.35f) {
            LazyColumn(Modifier.fillMaxSize().focusRestorer(), m.list("list/$chosen"), contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                items(channels, key = { it.key }) { c ->
                    ChannelRow(m, "ch/${c.key}", c, c.key in favKeys, {
                        scope.launch { if (chosen != FAVOURITES) repo.dao.opened(p.id, Kind.LIVE, chosen, System.currentTimeMillis()) }
                        nav.push(Route.Channel(c, channels))
                    }, { scope.launch { repo.toggleFavourite(p.id, Kind.LIVE, c.key) } }) { focusedChannel = c; m.values["channel"] = c }
                }
            }
        } }
        Column(Modifier.width(276.dp).fillMaxHeight().padding(start = 16.dp, end = Side, top = 10.dp)) {
            val c = focusedChannel ?: channels.firstOrNull()
            if (c != null) key(c.key) {
                val guide = rememberGuide(m, c, 200)
                Logo(c, Modifier.width(96.dp).height(60.dp).clip(RoundedCornerShape(10.dp)))
                Spacer(Modifier.height(12.dp))
                Text(c.title, style = Type.row, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(10.dp))
                if (guide.isEmpty()) Text(stringResource(R.string.no_guide), style = Type.body, color = Ink.soft)
                guide.take(3).forEachIndexed { n, x ->
                    Text(clock(x.start) + "  " + x.title, style = if (n == 0) Type.label else Type.small, color = if (n == 0) Ink.text else Ink.soft, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (n == 0) x.desc?.let { Text(it, style = Type.small, color = Ink.soft, maxLines = 4, overflow = TextOverflow.Ellipsis) }
                    Spacer(Modifier.height(8.dp))
                }
                if (c.archiveDays > 0 && p.login == Login.XTREAM) Pill(m, "past", stringResource(R.string.catch_up), { nav.push(Route.CatchUp(c)) }, icon = Icons.Rounded.History)
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.channel_hint), style = Type.small, color = Ink.soft)
            }
        }
    }
}

@Composable
private fun SideItem(m: ScreenMemory, key: String, text: String, selected: Boolean, onClick: () -> Unit, onFocus: () -> Unit = {}) =
    Focusable(m, key, onClick, scale = 1.03f, ring = false, onFocus = onFocus) { focused ->
        Text(
            text, Modifier.fillMaxWidth().background(glide(if (focused) Color.White else if (selected) Color(0x26FFFFFF) else Color(0x00FFFFFF))).padding(horizontal = 13.dp, vertical = 9.dp),
            style = Type.label, color = glide(if (focused) Color.Black else if (selected) Ink.text else Ink.soft), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }

@Composable
fun ChannelRow(m: ScreenMemory, key: String, c: Item, favourite: Boolean, onClick: () -> Unit, onLong: (() -> Unit)?, initial: Boolean = false, onFocus: () -> Unit = {}) =
    Focusable(m, key, onClick, onLongClick = onLong, scale = 1.02f, onFocus = onFocus, initial = initial) { focused ->
        val now = minuteClock()
        val current = rememberGuide(m, c, 350).firstOrNull { it.start <= now }
        Row(Modifier.fillMaxWidth().height(58.dp).background(glide(if (focused) Color(0xFF34363D) else Ink.raised)).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Logo(c, Modifier.size(56.dp, 40.dp).clip(RoundedCornerShape(7.dp)))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(c.title, style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (current != null) {
                    Text(current.title, style = Type.small, color = Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    Bar((now - current.start).toFloat() / (current.stop - current.start), Modifier.fillMaxWidth(), 2.dp)
                }
            }
            if (favourite) Icon(Icons.Rounded.Favorite, null, Modifier.padding(start = 8.dp).size(15.dp), tint = Ink.soft)
        }
    }

@Composable
fun CatchUpScreen(m: ScreenMemory, channel: Item) {
    val repo = LocalApp.current.repo
    val nav = LocalNav.current
    val p = LocalProfile.current
    val now = remember { System.currentTimeMillis() }
    val list by loaded(m, "past") { repo.guide(p, channel, now - channel.archiveDays * 24 * HOUR, now + 4 * HOUR, whole = true).filter { it.stop < now }.reversed() }
    val days = remember { DateFormat.getDateInstance(DateFormat.FULL) }
    Column(Modifier.fillMaxSize().padding(start = Side, end = Side, top = 40.dp)) {
        Text(channel.title, style = Type.title)
        Text(stringResource(R.string.catch_up), style = Type.label, color = Ink.soft)
        Spacer(Modifier.height(14.dp))
        val shown = list ?: return@Column Loader()
        if (shown.isEmpty()) return@Column Message(stringResource(R.string.no_guide))
        Pivoted(.3f) {
            LazyColumn(Modifier.fillMaxSize(), m.list("past"), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                itemsIndexed(shown, key = { _, x -> x.start }) { n, x ->
                    val day = days.format(Date(x.start))
                    if (n == 0 || days.format(Date(shown[n - 1].start)) != day) Text(day, Modifier.padding(top = 12.dp, bottom = 8.dp), style = Type.row)
                    Focusable(m, "${x.start}", { nav.push(Route.Past(channel, x)) }, scale = 1.01f, initial = n == 0) { focused ->
                        Row(Modifier.fillMaxWidth().background(if (focused) Color(0xFF34363D) else Ink.raised).padding(horizontal = 18.dp, vertical = 11.dp)) {
                            Text(clock(x.start), Modifier.width(80.dp), style = Type.label, color = Ink.soft)
                            Text(x.title, style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
