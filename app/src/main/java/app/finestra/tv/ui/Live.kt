package app.finestra.tv.ui

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusRequester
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
    val favKeys = remember(fav) { fav.mapTo(HashSet()) { it.key } }
    var focusedKey by remember { mutableStateOf(m.values["channel"] as String?) }
    val now = channels.find { it.key == focusedKey } ?: channels.getOrNull((m.values["dock/live/$chosen"] as Int? ?: 0).coerceIn(0, maxOf(0, channels.lastIndex)))
    val names = remember(list) { list.associateBy { it.remoteId } }
    val ids = remember(list, fav.isEmpty()) { listOfNotNull(GUIDE, FAVOURITES.takeIf { fav.isNotEmpty() }) + list.map { it.remoteId } + EDIT }

    val enter = remember { FocusRequester() }
    val chip = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().focusRestorer(enter).focusGroup()) {
        val calm = settled(now)
        val frame = remember(calm) { calm?.let { app.homeArt.frameOf(shelfId(p.id, Kind.LIVE, it.key)) } }
        val preview = rememberPreview(calm)
        Stage(frame, calm?.poster, left = true, preview = preview)
        Clock(Modifier.align(Alignment.TopEnd))
        val shown = settled(now, 180)
        Crumbs(stringResource(R.string.live), if (chosen == FAVOURITES) stringResource(R.string.favourites) else names[chosen]?.label(), at = channels.indexOf(now) + 1, of = channels.size)
        if (shown != null) {
            val time = minuteClock()
            val guide = rememberGuide(m, shown, 200)
            val on = guide.firstOrNull { it.start <= time }
            val next = guide.firstOrNull { it.start > time }
            Column(Modifier.padding(start = Side + 8.dp, top = 58.dp).height(230.dp), Arrangement.Center) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Ink.live))
                    Swap(if (on == null) stringResource(R.string.live) else shown.title) { Text(it, Modifier.widthIn(max = 480.dp), style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    Swap(shown.key in favKeys) { if (it) Icon(Icons.Rounded.Favorite, null, Modifier.size(14.dp)) }
                }
                Spacer(Modifier.height(6.dp))
                Swap(on?.title ?: shown.title) { BigTitle(it, 700.dp, largest = 54) }
                Spacer(Modifier.height(8.dp))
                Swap(if (on == null) stringResource(R.string.no_guide) else meta(clock(on.start) + " – " + clock(on.stop), next?.let { clock(it.start) + "  " + it.title })) { Text(it, Modifier.widthIn(max = 640.dp), style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                Swap(on?.desc) { if (it != null) Text(it, Modifier.padding(top = 8.dp).widthIn(max = 560.dp), style = Type.body, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                Spacer(Modifier.height(12.dp))
                Swap(shown.archiveDays > 0 && p.login == Login.XTREAM) {
                    if (it) Box(Modifier.stay(down = chip).focusGroup()) { Pill(m, "past", stringResource(R.string.catch_up), { nav.push(Route.CatchUp(shown)) }, icon = Icons.Rounded.History) }
                    else Text(stringResource(R.string.channel_hint), style = Type.small, color = Ink.soft)
                }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).padding(bottom = MenuSpace + 8.dp)) {
            Chips(m, ids, chosen, chip, { when (it) { GUIDE -> stringResource(R.string.guide); FAVOURITES -> stringResource(R.string.favourites); EDIT -> stringResource(R.string.edit_categories); else -> names.getValue(it).label() } },
                { if (it != GUIDE && it != EDIT) { chosen = it; m.values["chosen"] = it } }, Modifier.padding(bottom = 7.dp)) {
                if (it == EDIT) nav.push(Route.Categories(Kind.LIVE)) else nav.push(Route.Guide((if (it == GUIDE) chosen else it).takeIf { c -> c != FAVOURITES }))
            }
                Dock(m, "live/$chosen", channels.takeIf { chosen == FAVOURITES || stored != null }, { it.key }, enter = enter, above = chip) { c, k, onFocus ->
                    DockChannel(m, k, c, minuteClock(), p.login == Login.FREE && c === channels.first(), {
                        scope.launch { if (chosen != FAVOURITES) repo.dao.opened(p.id, Kind.LIVE, chosen, System.currentTimeMillis()) }
                        preview.handOver(c.key)
                        nav.push(Route.Channel(c, channels))
                    }, { scope.launch { repo.toggleFavourite(p.id, Kind.LIVE, c.key) } }) { onFocus(); focusedKey = c.key; m.values["channel"] = c.key }
                }
        }
    }
}

private const val GUIDE = "\u0000guide"
private const val EDIT = "\u0000edit"

@Composable
private fun DockChannel(m: ScreenMemory, key: String, c: Item, now: Long, initial: Boolean, onClick: () -> Unit, onLong: () -> Unit, onFocus: () -> Unit) =
    Focusable(m, key, onClick, onLongClick = onLong, scale = 1f, shape = RoundedCornerShape(16.dp), ring = false, onFocus = onFocus, initial = initial) { focused ->
        val on = rememberGuide(m, c, 350).firstOrNull { it.start <= now }
        Column(Modifier.size(112.dp, 96.dp).wash(if (focused) Color.White else Color(0x1FFFFFFF)).padding(10.dp)) {
            Logo(c, Modifier.size(52.dp, 36.dp).clip(RoundedCornerShape(9.dp)), 4.dp)
            Spacer(Modifier.weight(1f))
            Words(c.title, style = Type.small, color = if (focused) Color.Black else Ink.text)
            Spacer(Modifier.height(5.dp))
            Box(Modifier.height(3.dp)) { if (on != null) Bar((now - on.start).toFloat() / (on.stop - on.start), Modifier.fillMaxWidth(), 3.dp, if (focused) Color.Black else Color.White) }
        }
    }

@Composable
fun ChannelRow(m: ScreenMemory, key: String, c: Item, favourite: Boolean, onClick: () -> Unit, onLong: (() -> Unit)?, initial: Boolean = false, onFocus: () -> Unit = {}) =
    Focusable(m, key, onClick, onLongClick = onLong, scale = 1.02f, onFocus = onFocus, initial = initial) { focused ->
        val now = minuteClock()
        val current = rememberGuide(m, c, 350).firstOrNull { it.start <= now }
        Row(Modifier.fillMaxWidth().height(58.dp).wash(if (focused) Ink.lit else Ink.raised).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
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
    Crumbs(stringResource(R.string.live), channel.title, stringResource(R.string.catch_up))
    Column(Modifier.fillMaxSize().padding(start = Side, end = Side, top = 58.dp)) {
        Text(channel.title, style = Type.title)
        Spacer(Modifier.height(14.dp))
        val shown = list ?: return@Column Loader()
        if (shown.isEmpty()) return@Column Message(stringResource(R.string.no_guide))
        Pivoted(.3f) {
            LazyColumn(Modifier.fillMaxSize(), m.list("past"), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                itemsIndexed(shown, key = { _, x -> x.start }) { n, x ->
                    val day = days.format(Date(x.start))
                    if (n == 0 || days.format(Date(shown[n - 1].start)) != day) Text(day, Modifier.padding(top = 12.dp, bottom = 8.dp), style = Type.row)
                    Focusable(m, "${x.start}", { nav.push(Route.Past(channel, x)) }, scale = 1.01f, initial = n == 0) { focused ->
                        Row(Modifier.fillMaxWidth().wash(if (focused) Ink.lit else Ink.raised).padding(horizontal = 18.dp, vertical = 11.dp)) {
                            Text(clock(x.start), Modifier.width(80.dp), style = Type.label, color = Ink.soft)
                            Text(x.title, style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
