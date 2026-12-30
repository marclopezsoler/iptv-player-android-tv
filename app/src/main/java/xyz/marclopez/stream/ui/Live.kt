package xyz.marclopez.stream.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.source.Kind
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

const val FAVOURITES = "\u0000fav"
private const val HOUR = 3_600_000L

fun clock(t: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(t))

/** The time, with the day unless it is today: "Tomorrow 20:45", "Fri 18:30". */
fun dayClock(t: Long, now: Long): String {
    val zone = java.time.ZoneId.systemDefault(); val lang = java.util.Locale.getDefault()
    fun day(x: Long) = java.time.Instant.ofEpochMilli(x).atZone(zone).toLocalDate()
    val name = when (java.time.temporal.ChronoUnit.DAYS.between(day(now), day(t))) {
        0L -> return clock(t)
        1L -> android.icu.text.RelativeDateTimeFormatter.getInstance(lang).format(android.icu.text.RelativeDateTimeFormatter.Direction.NEXT, android.icu.text.RelativeDateTimeFormatter.AbsoluteUnit.DAY)
        else -> java.text.SimpleDateFormat("EEE", lang).format(Date(t))
    }
    return name.replaceFirstChar { it.titlecase(lang) } + " " + clock(t)
}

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
fun LiveScreen(m: ScreenMemory, toTabs: () -> Unit) {
    val app = LocalApp.current
    val repo = app.repo
    val nav = LocalNav.current
    val p = LocalProfile.current
    val scope = rememberCoroutineScope()
    val refresh by repo.refresh.collectAsState()
    val all by remember(p.id) { repo.dao.categories(p.id, Kind.LIVE) }.kept(m, "categories")
    val favourites by remember(p.id) { repo.dao.favourites(p.id, Kind.LIVE) }.kept(m, "favourites")
    val hidden by remember(p.id) { repo.dao.hiddenChannels(p.id) }.kept(m, "hidden")
    val gone = remember(hidden) { hidden.orEmpty().mapTo(HashSet()) { it.key } }
    val closed by remember(p.id) { repo.dao.shutCategories(p.id) }.kept(m, "shut")
    val shut = remember(closed) { closed.orEmpty().filter { it.kind == Kind.LIVE }.mapTo(HashSet()) { it.remoteId } }
    val list = all?.filter { !it.hidden } ?: return Loader()
    val fav = favourites ?: return Loader()
    if (list.isEmpty() && Kind.LIVE in refresh.busy) return Loader(text = stringResource(R.string.loading_catalogue))
    if (list.isEmpty()) return Message(refresh.problems[Kind.LIVE]?.let { problemText(it) } ?: stringResource(R.string.empty_section))

    var chosen by remember { mutableStateOf(m.values["chosen"] as String? ?: if (fav.isNotEmpty()) FAVOURITES else if (Hand.phone) EVERY else list.first().remoteId) }
    suspend fun read(id: String) = if (id == EVERY) repo.dao.everything(p.id, Kind.LIVE) else repo.dao.channels(p.id, id)
    val stored by loaded(m, "channels/$chosen", refresh.version, gone) {
        if (chosen == FAVOURITES) emptyList() else { delay(120); read(chosen) }
    }
    val channels = if (chosen == FAVOURITES) fav else remember(stored, gone) { stored.orEmpty().filter { it.key !in gone } }
    // Playlist guides come as one large file, read again only when a category without guide data is opened.
    if (p.login != Login.XTREAM && chosen != FAVOURITES) LaunchedEffect(chosen) {
        delay(1500)
        if (m.values.put("asked/$chosen", true) != null) return@LaunchedEffect
        repo.dao.opened(p.id, Kind.LIVE, chosen, System.currentTimeMillis())
        val now = System.currentTimeMillis()
        if (read(chosen).take(30).all { repo.guide(p, it, now, now + HOUR).isEmpty() }) app.scope.launch { repo.refreshGuide(p.id, force = true) }
    }
    val favKeys = remember(fav) { fav.mapTo(HashSet()) { it.key } }
    var focusedKey by remember { mutableStateOf(m.values["channel"] as String?) }
    val now = channels.find { it.key == focusedKey } ?: channels.find { it.key == m.values["at/$chosen"] } ?: channels.firstOrNull()
    val categories = remember(list) { list.associateBy { it.remoteId } }
    val ids = remember(list, fav.isEmpty()) { listOfNotNull(EVERY.takeIf { Hand.phone }, NOW, GUIDE, MULTI, FAVOURITES.takeIf { fav.isNotEmpty() }) + list.map { it.remoteId } + EDIT }

    val names = remember { HashMap<String, FocusRequester>() }
    val enter = remember { FocusRequester() }
    var inList by remember { mutableStateOf(false) }
    var spot by remember { mutableStateOf(m.values["spot"] as String? ?: chosen) }
    val here = if (inList) chosen else spot
    val away: FocusEnterExitScope.() -> Unit = { if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down) toTabs() }
    fun open(c: Item, preview: Preview) {
        scope.launch { if (chosen != FAVOURITES) repo.dao.opened(p.id, Kind.LIVE, chosen, System.currentTimeMillis()) }
        preview.handOver(c.key)
        nav.push(Route.Channel(c, channels))
    }
    val collect = stringResource(R.string.add_to_list)
    val hide = stringResource(R.string.hide_channel); val hiddenNow = stringResource(R.string.channel_hidden)
    val like = stringResource(R.string.add_favourite); val unlike = stringResource(R.string.remove_favourite)
    val lock = stringResource(R.string.pin_lock_it)
    /** What holding a channel offers. */
    fun more(c: Item) = nav.push(Route.Menu(c, listOf(
        Act(if (c.key in favKeys) unlike else like, if (c.key in favKeys) Ph.HeartOn else Ph.Heart) { app.scope.launch { repo.toggleFavourite(p.id, Kind.LIVE, c.key) } },
        Act(collect, Ph.List) { nav.push(Route.Lists(c)) },
        Act(lock, Ph.Lock) { app.withPin(nav) { app.setLock(c, true) } },
        Act(hide, Ph.Hidden) {
            // The channel beside it takes the focus.
            val at = channels.indexOfFirst { x -> x.key == c.key }
            val beside = channels.getOrNull(at + 1) ?: channels.getOrNull(at - 1)
            m.last = beside?.key; m.values["channel"] = beside?.key; m.values["at/$chosen"] = beside?.key
            app.scope.launch { repo.hideChannel(p.id, c.key, true) }
            app.notice.value = hiddenNow
        },
    )))
    Box(Modifier.fillMaxSize()) {
        val calm = settled(now)
        val frame = remember(calm) { calm?.let { app.homeArt.frameOf(shelfId(p.id, Kind.LIVE, it.key)) } }
        val preview = rememberPreview(calm.takeIf { !Hand.phone })
        if (!Hand.phone) Stage(frame, calm?.poster, left = true, preview = preview)
        val name: @Composable (String) -> String = { when (it) { EVERY -> stringResource(R.string.all_kinds); NOW -> stringResource(R.string.now_on_tv); MULTI -> stringResource(R.string.multiview); GUIDE -> stringResource(R.string.guide); FAVOURITES -> stringResource(R.string.favourites); EDIT -> stringResource(R.string.edit_categories); else -> categories[it]?.label().orEmpty() } }
        fun look(it: String) { spot = it; m.values["spot"] = it; if (it !in ELSEWHERE) { chosen = it; m.values["chosen"] = it } }
        // The last favourite is gone, and its list with it.
        LaunchedEffect(fav.isEmpty()) { if (fav.isEmpty() && chosen == FAVOURITES) { look(if (Hand.phone) EVERY else list.first().remoteId); if (!Hand.touch) enter.eventually { true } } }
        fun into(it: String) {
            when (it) {
                NOW -> nav.push(Route.Now)
                MULTI -> nav.push(Route.Multi(emptyList()))
                GUIDE -> nav.push(Route.Guide(chosen.takeIf { c -> c != FAVOURITES && c != EVERY }))
                EDIT -> nav.push(Route.Categories(Kind.LIVE))
                else -> scope.launch { enter.eventually { spot == it } }
            }
        }
        Column(Modifier.fillMaxSize()) {
        if (Hand.phone) {
            SectionHead(m, stringResource(R.string.live), ids.filter { it == EDIT || it !in ELSEWHERE }.map { Option(it, name(it)) }, chosen, { if (it == EDIT) nav.push(Route.Categories(Kind.LIVE)) else look(it) }) {
                for ((id, icon) in listOf(GUIDE to Ph.Guide, NOW to Ph.Tv, MULTI to Ph.Grid)) RoundButton(m, id, icon, name(id)) { into(id) }
            }
        }
        Row(Modifier.fillMaxWidth().weight(1f).focusRestorer(names.getOrPut(here) { FocusRequester() }).focusGroup()) {
            if (!Hand.phone) SideMenu(m, ids, here, names, name, Modifier.focusProperties { onExit = away }, locked = shut, onLook = ::look, onEnter = ::into)
            if (Hand.phone && stored == null) Loader(Modifier.weight(1f).fillMaxHeight()) else Pivoted(.35f) {
                LazyColumn(
                    (if (Hand.phone) Modifier.weight(1f).fadeTop(m.list("live/$chosen")) else Modifier.padding(start = 12.dp, top = 22.dp + TopSpace, bottom = MenuSpace + 10.dp).width(322.dp).quiet(22.dp, 0xB808090C)).fillMaxHeight().onFocusChanged { inList = it.hasFocus; if (it.hasFocus) { spot = chosen; m.values["spot"] = chosen } }
                        .focusProperties { onExit = away; onEnter = { if (m.pending == null) runCatching { enter.requestFocus() } } }.focusGroup(),
                    m.list("live/$chosen"), contentPadding = if (Hand.phone) PaddingValues(start = Side, end = Side, top = 4.dp, bottom = PhoneBar) else PaddingValues(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (chosen in shut) item(key = "door") { Door(m, "door", Modifier.focusRequester(enter)) }
                    itemsIndexed(channels, key = { _, c -> c.key }) { n, c ->
                        ChannelRow(
                            m, c.key, c, c.key in favKeys, { open(c, preview) }, { more(c) },
                            initial = p.login == Login.FREE && n == 0, modifier = if (c === now) Modifier.focusRequester(enter) else Modifier,
                        ) { focusedKey = c.key; m.values["channel"] = c.key; m.values["at/$chosen"] = c.key }
                    }
                }
            }
            if (!Hand.phone) Box(Modifier.weight(1f).fillMaxHeight()) { if (settled(now, 180) != null) About(m, settled(now, 180)!!) }
        }
        }
        if (!Hand.phone) Clock(Modifier.align(Alignment.TopEnd))
    }
}

/** What is on now and next, over the picture. */
@Composable
private fun BoxScope.About(m: ScreenMemory, c: Item) {
    val nav = LocalNav.current
    val time = minuteClock()
    val guide = rememberGuide(m, c, 200)
    val on = guide.firstOrNull { it.start <= time }
    val next = guide.firstOrNull { it.start > time }
    Column(Modifier.align(Alignment.BottomStart).padding(start = 22.dp, end = Side, bottom = MenuSpace + 26.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(Ink.live))
            Swap(if (on == null) stringResource(R.string.live) else c.title) { Text(it, style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        Spacer(Modifier.height(6.dp))
        Swap(on?.title ?: c.title) { BigTitle(it, 330.dp, largest = 38) }
        Spacer(Modifier.height(8.dp))
        Swap(if (on == null) stringResource(R.string.no_guide) else clock(on.start) + " – " + clock(on.stop)) { Text(it, style = Type.label) }
        Swap(on?.desc) { if (it != null) Text(it, Modifier.padding(top = 6.dp), style = Type.body, maxLines = 3, overflow = TextOverflow.Ellipsis) }
        Swap(next) { if (it != null) Text(clock(it.start) + "  " + it.title, Modifier.padding(top = 6.dp), style = Type.small, color = Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        Spacer(Modifier.height(12.dp))
        if (c.archiveDays > 0 && LocalProfile.current.login == Login.XTREAM) Pill(m, "past", stringResource(R.string.catch_up), { nav.push(Route.CatchUp(c)) }, icon = Ph.History)
        else if (!Hand.touch) Text(stringResource(R.string.channel_hint), style = Type.small, color = Ink.soft)
    }
}

private const val GUIDE = "\u0000guide"
private const val EDIT = "\u0000edit"
private const val NOW = "\u0000now"
private const val MULTI = "\u0000multi"
private val ELSEWHERE = setOf(NOW, GUIDE, MULTI, EDIT)

@Composable
fun ChannelRow(m: ScreenMemory, key: String, c: Item, favourite: Boolean, onClick: () -> Unit, onLong: (() -> Unit)?, initial: Boolean = false, modifier: Modifier = Modifier, onFocus: () -> Unit = {}) =
    Focusable(m, key, onClick, modifier, onLongClick = onLong, scale = 1.02f, onFocus = onFocus, initial = initial, lift = false) { focused ->
        val now = minuteClock()
        val current = rememberGuide(m, c, 350).firstOrNull { it.start <= now }
        Row(Modifier.fillMaxWidth().height(58.dp).wash(if (focused) Color(0x38FFFFFF) else if (Hand.phone) Ink.raised.copy(alpha = .72f) else Color(0x00FFFFFF)).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Logo(c, Modifier.size(56.dp, 40.dp).clip(corner(7.dp)))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(c.title, style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (current != null) {
                    Text(current.title, style = Type.small, color = if (focused) Color(0xD9FFFFFF) else Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    Bar((now - current.start).toFloat() / (current.stop - current.start), Modifier.fillMaxWidth(), 2.dp)
                }
            }
            if (favourite) Icon(Ph.HeartOn, null, Modifier.padding(start = 8.dp).size(15.dp), tint = Ink.soft)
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
    Column(Modifier.fillMaxSize().padding(start = Side, end = Side, top = if (Hand.phone) 14.dp else 40.dp)) {
        Text(channel.title, style = Type.title)
        Spacer(Modifier.height(14.dp))
        val shown = list ?: return@Column Loader()
        if (shown.isEmpty()) return@Column Message(stringResource(R.string.no_guide))
        Pivoted(.3f) {
            LazyColumn(Modifier.fillMaxSize(), m.list("past"), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                itemsIndexed(shown, key = { _, x -> x.start }) { n, x ->
                    val day = days.format(Date(x.start))
                    if (n == 0 || days.format(Date(shown[n - 1].start)) != day) Text(day, Modifier.padding(top = 12.dp, bottom = 8.dp), style = Type.row)
                    Focusable(m, "${x.start}", { nav.push(Route.Past(channel, x)) }, scale = 1.01f, initial = n == 0, lift = false) { focused ->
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
