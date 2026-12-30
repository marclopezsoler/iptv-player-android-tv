package xyz.marclopez.stream.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.focusGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.source.Kind

private const val HOUR = 3_600_000L

/** A channel's own page: what is on, what comes in the next days, and everything that can be done with it. */
@Composable
fun StationScreen(m: ScreenMemory, r: Route.Station) {
    val app = LocalApp.current
    val repo = app.repo
    val nav = LocalNav.current
    val p = LocalProfile.current
    val scope = rememberCoroutineScope()
    val c = r.channel
    val now = minuteClock()
    val version by repo.guideVersion.collectAsState()
    val guide by loaded(m, "guide", version, now / HOUR) { repo.guide(p, c, now, now + 72 * HOUR, whole = true) }
    // A playlist's guide comes as one file, of which this channel may not have been kept.
    val missing = guide?.isEmpty() == true && p.login != Login.XTREAM
    LaunchedEffect(missing) { if (missing) app.scope.launch { repo.refreshAhead(p.id) } }
    val ahead = guide.orEmpty().filter { it.stop > now }
    val on = ahead.firstOrNull { it.start <= now }
    val coming = ahead.filter { it.start > now }
    val liked = remember { repo.dao.isFavourite(p.id, Kind.LIVE, c.key) }.kept(m, "fav").value == true
    val category by loaded(m, "category") { repo.dao.categoriesOnce(p.id, Kind.LIVE).find { it.remoteId == c.categoryId } }
    val reminders by app.reminders.collectAsState()
    val set = remember(reminders) { reminders.filter { it.profile == p.id && it.channel == c.key }.mapTo(HashSet()) { it.start } }
    val reminded = stringResource(if (Hand.touch) R.string.reminder_told else R.string.reminder_set); val forgotten = stringResource(R.string.reminder_off)
    val hiddenNow = stringResource(R.string.channel_hidden)
    val preview = rememberPreview(c.takeIf { !Hand.phone })

    fun watch() = scope.launch {
        val list = r.list.ifEmpty { repo.dao.channels(p.id, c.categoryId) }.takeIf { l -> l.any { it.key == c.key } } ?: listOf(c)
        preview.handOver(c.key); nav.push(Route.Channel(c, list))
    }
    fun remind(x: Programme) = app.scope.launch { app.notice.value = if (repo.remind(Reminder(p.id, c.key, c.title, x.title, x.start))) reminded else forgotten }
    fun hide() { nav.pop(); r.onHide(); app.scope.launch { repo.hideChannel(p.id, c.key, true) }; app.notice.value = hiddenNow }

    val about: @Composable ColumnScope.() -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Logo(c, Modifier.size(70.dp, 48.dp).clip(corner(10.dp)))
            Text(meta(category?.label(), c.quality), Modifier.padding(start = 14.dp), style = Type.label, color = Ink.soft, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(10.dp))
        BigTitle(c.title, if (Hand.phone) 380.dp else 420.dp, largest = 40)
        if (on != null) {
            Text(on.title, Modifier.padding(top = 10.dp), style = Type.row, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(clock(on.start) + " – " + clock(on.stop), Modifier.padding(top = 3.dp, bottom = 8.dp), style = Type.label, color = Ink.soft)
            Bar((now - on.start).toFloat() / (on.stop - on.start), Modifier.widthIn(max = 420.dp).fillMaxWidth(), 3.dp, Ink.live)
            on.desc?.let { Text(it, Modifier.padding(top = 10.dp), style = Type.body, maxLines = if (Hand.phone) 6 else 4, overflow = TextOverflow.Ellipsis) }
        } else if (guide != null && ahead.isEmpty()) Text(stringResource(R.string.no_guide), Modifier.padding(top = 10.dp), style = Type.label, color = Ink.soft)
    }
    /** A remote's cursor has no names under it: the button that has the focus says what it does. */
    var says by remember { mutableStateOf("") }
    val named: @Composable (String, @Composable () -> Unit) -> Unit = { name, button -> Box(Modifier.onFocusChanged { if (it.hasFocus) says = name else if (says == name) says = "" }) { button() } }
    val buttons: @Composable () -> Unit = {
        val like = stringResource(if (liked) R.string.remove_favourite else R.string.add_favourite); val collect = stringResource(R.string.add_to_list)
        val hide = stringResource(R.string.hide_channel); val lock = stringResource(if (rememberLock(c).first) R.string.unlock else R.string.pin_lock_it); val past = stringResource(R.string.catch_up)
        Pill(m, "watch", stringResource(R.string.watch), { watch() }, icon = Ph.Play, initial = true)
        named(like) { RoundButton(m, "fav", if (liked) Ph.HeartOn else Ph.Heart, like) { app.scope.launch { repo.toggleFavourite(p.id, Kind.LIVE, c.key) } } }
        named(collect) { RoundButton(m, "lists", Ph.List, collect) { nav.push(Route.Lists(c)) } }
        if (c.archiveDays > 0 && p.login == Login.XTREAM) named(past) { RoundButton(m, "past", Ph.History, past) { nav.push(Route.CatchUp(c)) } }
        named(lock) { LockButton(m, c) }
        named(hide) { RoundButton(m, "hide", Ph.Hidden, hide) { hide() } }
    }
    // The list is entered at the next programme, not at the one level with the buttons.
    val next = remember { FocusRequester() }
    fun LazyListScope.programmes(modifier: Modifier) {
        if (coming.isNotEmpty()) item(key = "coming") { Text(stringResource(R.string.coming_up), modifier.padding(top = 6.dp, bottom = 8.dp), style = Type.row) }
        items(coming, key = { it.start }) { x -> Coming(m, x, now, x.start in set, if (x === coming.first()) modifier.focusRequester(next) else modifier) { remind(x) } }
    }

    if (Hand.phone) return LazyColumn(Modifier.fillMaxSize(), m.list("phone"), contentPadding = PaddingValues(top = 12.dp, bottom = 30.dp)) {
        item(key = "about") {
            Column(Modifier.fillMaxWidth().padding(horizontal = Side)) {
                about()
                FlowRow(Modifier.padding(top = 16.dp, bottom = 18.dp), Arrangement.spacedBy(9.dp), Arrangement.spacedBy(9.dp), itemVerticalAlignment = Alignment.CenterVertically) { buttons() }
            }
        }
        if (guide == null) item(key = "wait") { Placeholders(300.dp, 52.dp, 1, Modifier.padding(horizontal = Side)) }
        programmes(Modifier.padding(horizontal = Side))
    }
    val first = remember { FocusRequester() }
    Box(Modifier.fillMaxSize()) {
        Stage(remember(c.key) { app.homeArt.frameOf(shelfId(p.id, Kind.LIVE, c.key)) }, c.poster, left = true, preview = preview)
        Clock(Modifier.align(Alignment.TopEnd))
        Row(Modifier.fillMaxSize().padding(start = Side, end = 40.dp, top = 62.dp, bottom = 26.dp), Arrangement.spacedBy(30.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.Center) {
                about()
                Row(Modifier.padding(top = 18.dp).focusRequester(first).focusRestorer().focusGroup(), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) { buttons() }
                Text(says, Modifier.padding(top = 9.dp), style = Type.small, color = Ink.soft, maxLines = 1)
            }
            if (guide == null || coming.isNotEmpty()) Box(Modifier.width(380.dp).fillMaxHeight().quiet(22.dp, 0xB808090C)) {
                if (guide == null) Loader()
                else Pivoted(.3f) { LazyColumn(Modifier.fillMaxSize().focusRestorer(next).focusGroup(), m.list("coming"), contentPadding = PaddingValues(12.dp)) { programmes(Modifier.padding(horizontal = 4.dp)) } }
            }
        }
    }
}

/** A programme still to come. A press sets a reminder or takes it back. */
@Composable
private fun Coming(m: ScreenMemory, x: Programme, now: Long, bell: Boolean, modifier: Modifier, onClick: () -> Unit) =
    Focusable(m, "x/${x.start}", onClick, modifier.padding(bottom = 5.dp), scale = 1.01f, shape = corner(12.dp), ring = false, lift = false) { f ->
        Row(Modifier.fillMaxWidth().wash(if (f) Ink.hi else Color(0x14FFFFFF)).padding(horizontal = 13.dp, vertical = 9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Words(x.title, style = Type.label, color = if (f) Ink.onHi else Ink.text)
                Words(dayClock(x.start, now) + " – " + clock(x.stop), style = Type.small, color = if (f) Color(0x99000000) else Ink.soft)
            }
            Sign(if (bell) Ph.BellOn else Ph.Bell, null, 18.dp, if (f) Ink.onHi else if (bell) Ink.text else Ink.soft)
        }
    }
