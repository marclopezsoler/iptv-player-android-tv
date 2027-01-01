package xyz.marclopez.stream.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.combine
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.marclopez.stream.R
import xyz.marclopez.stream.of
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.source.Kind

private val KEYS = ('a'..'z').map { "$it" } + ('0'..'9').map { "$it" }
private val PadWidth = 290.dp

/** Pictures to look around in, then the best match first. A TV gets letters of its own beside the results. */
@Composable
fun SearchScreen(m: ScreenMemory, typeNow: MutableState<Boolean>) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val p = LocalProfile.current
    val pad = !Hand.touch
    var text by remember { mutableStateOf(m.values["text"] as String? ?: "") }
    var results by remember { mutableStateOf(m.values["results"] as SearchResults? ?: SearchResults()) }
    var only by remember { mutableStateOf(m.values["only"] as String? ?: ALL) }
    var asked by remember { mutableStateOf(m.values["text"] as String?) }
    // It goes on when Search is left: what it brings is wanted the next time.
    LaunchedEffect(p.id) { app.scope.launch { app.repo.refreshAhead(p.id) } }
    val guide by app.repo.guideVersion.collectAsState()
    LaunchedEffect(text, guide) {
        val fresh = m.values["text"] != text
        if (!fresh && m.values["guide"] == guide) return@LaunchedEffect
        if (fresh) {
            delay(120)
            results = app.repo.search(p.id, text)
            only = ALL; m.values["only"] = ALL
        }
        // The guide is long: films and channels do not wait for it.
        val now = System.currentTimeMillis()
        val (on, later) = app.repo.searchGuide(p, text).partition { it.programme.start <= now }
        results = results.copy(airing = on.take(20), coming = later.take(40))
        m.values["text"] = text; m.values["guide"] = guide; m.values["results"] = results; asked = text
    }
    val version by app.repo.refresh.collectAsState()
    val corners by loaded(m, "corners", version.version) { app.repo.corners(p) }
    var recent by remember(text.isBlank()) { mutableStateOf(app.prefs.searches(p.own)) }
    val liked by remember(p.own) { combine(Kind.entries.map { app.repo.dao.favourites(p.own, it) }) { l -> l.flatMap { it }.mapTo(HashSet<String>()) { "${it.kind}/${it.key}" } } }.collectAsState(emptySet<String>())
    val scope = rememberCoroutineScope()
    val like = { i: Item -> scope.launch { app.repo.toggleFavourite(p.own, i.kind, i.key) }; Unit }
    // Every way out through a result counts as a search worth remembering.
    fun leave(i: Item, to: Route) { app.searched(p.own, text, i); nav.push(to) }
    fun open(i: Item) = leave(i, if (i.kind == Kind.LIVE) Route.Channel(i, results.channels.takeIf { i in it } ?: listOf(i)) else Route.Details(i))
    val reminders by app.reminders.collectAsState()
    val set = remember(reminders) { reminders.filter { it.profile == p.own }.mapTo(HashSet()) { it.channel to it.start } }
    val ring = rememberRemind()
    /** What is on opens; what is still to come sets a reminder or takes it back, as in the guide. */
    fun open(x: OnAir) {
        if (x.programme.start <= System.currentTimeMillis()) return leave(x.channel, Route.Channel(x.channel, listOf(x.channel)))
        app.searched(p.own, text, x.channel)
        ring(x.channel, x.programme)
    }
    val start = if (pad) 24.dp else Side

    val body: LazyListScope.() -> Unit = {
        if (text.isBlank()) explore(m, recent, corners.orEmpty(), start, { app.prefs.forgetSearches(p.own); recent = emptyList() }, { text = it }) { c -> nav.push(if (c.kind == Kind.LIVE) Route.Guide(c.remoteId) else Route.All(c.kind, c)) }
        else found(m, results, text, only, start, liked, set, like, { only = it; m.values["only"] = it }, ::open, ::open)
    }
    val parts = listOfNotNull(ALL, "films".takeIf { results.movies.isNotEmpty() }, "series".takeIf { results.series.isNotEmpty() }, "channels".takeIf { results.channels.isNotEmpty() }, "now".takeIf { results.airing.isNotEmpty() }, "soon".takeIf { results.coming.isNotEmpty() })
    val filters: @Composable () -> Unit = {
        if (text.isNotBlank() && parts.size > 2) {
            val pick = { id: String -> only = id; m.values["only"] = id }
            if (Hand.phone) Chips(m, parts, only, remember { FocusRequester() }, { partName(it) }, pick, Modifier.padding(top = 12.dp))
            else LazyRow(Modifier.focusGroup(), contentPadding = PaddingValues(start = start, end = Side, top = 6.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                items(parts, key = { it }) { Pill(m, "only/$it", partName(it), { pick(it) }, selected = it == only) }
            }
        }
    }
    val none: @Composable () -> Unit = { if (text.isNotBlank() && results.isEmpty && asked == text) Message(stringResource(R.string.no_results)) }

    if (!pad) return Column(Modifier.fillMaxSize().padding(top = if (Hand.phone) 10.dp else 34.dp + TopSpace)) {
        SearchLine(m, text, { text = it }, Modifier.padding(horizontal = Side), typeNow)
        filters()
        Box(Modifier.fillMaxSize()) { none(); LazyColumn(Modifier.fillMaxSize(), m.list("body"), contentPadding = PaddingValues(top = 4.dp, bottom = if (Hand.phone) PhoneBar else 110.dp), content = body) }
    }
    Row(Modifier.fillMaxSize().padding(start = 22.dp, top = TopSpace)) {
        Letters(m, text, { text = it }, typeNow, Modifier.padding(top = 22.dp, bottom = MenuSpace + 10.dp).width(PadWidth))
        Column(Modifier.weight(1f).fillMaxHeight().padding(top = 16.dp)) {
            filters()
            Box(Modifier.fillMaxSize()) { none(); Pivoted(.3f) { LazyColumn(Modifier.fillMaxSize(), m.list("body"), contentPadding = PaddingValues(bottom = 110.dp), content = body) } }
        }
    }
}

private const val ALL = "all"

/** Whether the device has a speech app to listen with. */
fun hears(context: android.content.Context) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).resolveActivity(context.packageManager) != null

/** The words searched for. While there are none, a microphone; then a cross that takes them away. */
@Composable
fun SearchLine(m: ScreenMemory, text: String, onChange: (String) -> Unit, modifier: Modifier, typeNow: MutableState<Boolean>? = null, hint: String = stringResource(R.string.search_hint)) {
    val context = LocalContext.current
    // Listening is done by the device's own speech app. Stream has no access to the microphone and only gets the words.
    val ask = remember { Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE, java.util.Locale.getDefault().toLanguageTag()).putExtra(RecognizerIntent.EXTRA_PROMPT, hint) }
    val hears = remember { ask.resolveActivity(context.packageManager) != null }
    val heard = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r -> r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(onChange) }
    val act = { if (text.isNotEmpty()) onChange("") else try { heard.launch(ask) } catch (_: ActivityNotFoundException) { } }
    val sign: @Composable (Color) -> Unit = { c ->
        Crossfade(text.isNotEmpty(), animationSpec = tween(220), label = "end") { some -> Sign(if (some) Ph.Close else Ph.Mic, stringResource(if (some) R.string.delete else R.string.voice), 19.dp, c) }
    }
    val there = hears || text.isNotEmpty()
    if (Hand.touch) Box(modifier) {
        Field(m, "field", "", text, onChange, end = 48.dp, typeNow = typeNow, hint = hint)
        if (there) Box(Modifier.align(Alignment.CenterEnd).size(48.dp).pointedAt("end", false).clip(CircleShape).clickable(onClick = act), Alignment.Center) { sign(Ink.text) }
    } else Row(modifier, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Field(m, "field", "", text, onChange, Modifier.weight(1f), hint = hint)
        if (there) Focusable(m, "end", act, scale = 1.05f, shape = CircleShape, ring = false, lift = false) { f -> Box(Modifier.size(38.dp).wash(if (f) Ink.hi else Color(0x17FFFFFF)), Alignment.Center) { sign(if (f) Ink.onHi else Ink.text) } }
    }
}

@Composable
private fun partName(id: String) = stringResource(when (id) { "films" -> R.string.films; "series" -> R.string.series; "channels" -> R.string.channels; "now" -> R.string.now_on_tv; "soon" -> R.string.coming_up; else -> R.string.all_kinds })

/** Letters for the remote. The line above them opens the TV's own keyboard, for other alphabets and for speaking. */
@Composable
private fun Letters(m: ScreenMemory, text: String, onChange: (String) -> Unit, typeNow: MutableState<Boolean>, modifier: Modifier) {
    val first = remember { FocusRequester() }
    LaunchedEffect(typeNow.value) {
        if (!typeNow.value) return@LaunchedEffect
        for (n in 1..20) { withFrameNanos { }; if (runCatching { first.requestFocus() }.getOrDefault(false)) break }
        typeNow.value = false
    }
    Column(modifier.quiet(22.dp).padding(12.dp).focusGroup(), Arrangement.spacedBy(5.dp)) {
        SearchLine(m, text, onChange, Modifier.padding(bottom = 5.dp), hint = stringResource(R.string.search))
        for (line in KEYS.chunked(6)) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(5.dp)) {
            for (k in line) Letter(m, "k/$k", { onChange(text + k) }, if (k == "a") Modifier.weight(1f).focusRequester(first) else Modifier.weight(1f)) { Words(k.uppercase(), style = Type.label, color = it) }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(5.dp)) {
            Letter(m, "k/space", { if (text.isNotEmpty() && !text.endsWith(' ')) onChange("$text ") }, Modifier.weight(2f)) { Words(stringResource(R.string.space), Modifier.padding(horizontal = 6.dp), Type.label, it) }
            // Held down it clears the line.
            Letter(m, "k/erase", { onChange(text.dropLast(1)) }, Modifier.weight(1f), { onChange("") }) { Sign(Ph.Erase, stringResource(R.string.delete), 19.dp, it) }
        }
    }
}

@Composable
private fun Letter(m: ScreenMemory, key: String, onClick: () -> Unit, modifier: Modifier, onHold: (() -> Unit)? = null, content: @Composable (Color) -> Unit) =
    Focusable(m, key, onClick, modifier, onLongClick = onHold, scale = 1f, shape = corner(9.dp), ring = false, lift = false) { f ->
        Box(Modifier.fillMaxWidth().height(36.dp).wash(if (f) Ink.hi else Color(0x17FFFFFF)), Alignment.Center) { content(if (f) Ink.onHi else Ink.text) }
    }

private fun LazyListScope.explore(m: ScreenMemory, recent: List<String>, corners: List<Corner>, start: androidx.compose.ui.unit.Dp, onForget: () -> Unit, onText: (String) -> Unit, onOpen: (Category) -> Unit) {
    if (recent.isNotEmpty()) item(key = "recent") {
        Column {
            Row(Modifier.fillMaxWidth().padding(end = if (Hand.phone) Side else 40.dp), Arrangement.SpaceBetween, Alignment.Bottom) {
                Box(Modifier.weight(1f)) { RowTitle(stringResource(R.string.recent_searches), start) }
                Focusable(m, "forget", onForget, scale = 1f, shape = if (Hand.touch) corner(4.dp) else CircleShape, ring = false, lift = false) { f ->
                    Words(stringResource(R.string.clear_all), Modifier.wash(if (f) Ink.hi else Color(0x00FFFFFF)).padding(start = 12.dp, end = if (Hand.phone) 0.dp else 12.dp, top = if (Hand.touch) 14.dp else 5.dp, bottom = 3.dp), Type.label, if (f) Ink.onHi else Ink.soft)
                }
            }
            LazyRow(Modifier.focusGroup(), contentPadding = PaddingValues(start = start, end = Side, top = 10.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                items(recent, key = { it }) { Pill(m, "recent/$it", it, { onText(it) }, icon = Ph.History) }
            }
        }
    }
    if (corners.isNotEmpty()) item(key = "explore") { Box(Modifier.padding(bottom = 10.dp)) { RowTitle(stringResource(R.string.explore), start) } }
    items(corners.chunked(if (Hand.phone) 2 else 3), key = { "${it[0].category.kind}/${it[0].category.remoteId}" }) { line ->
        Row(Modifier.fillMaxWidth().padding(start = start, end = if (Hand.phone) Side else 40.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp)) {
            for (c in line) Focusable(m, "corner/${c.category.kind}/${c.category.remoteId}", { onOpen(c.category) }, Modifier.weight(1f), scale = 1.04f, shape = corner(14.dp)) {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9)) {
                    if (c.poster != null) Picture(c.poster, "", Modifier.fillMaxSize(), plain = false, high = true) else Box(Modifier.fillMaxSize().background(Color(0x1FFFFFFF)))
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x33000000), Color(0xC7000000)))))
                    Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
                        Text(c.category.label(), style = Type.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (c.category.kind != Kind.LIVE) Text(stringResource(if (c.category.kind == Kind.MOVIE) R.string.films else R.string.series), style = Type.small, color = Color(0xB3FFFFFF))
                    }
                }
            }
            repeat((if (Hand.phone) 2 else 3) - line.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

private fun LazyListScope.found(m: ScreenMemory, r: SearchResults, text: String, only: String, start: androidx.compose.ui.unit.Dp, liked: Set<String>, set: Set<Pair<String, Long>>, like: (Item) -> Unit, whole: (String) -> Unit, open: (Item) -> Unit, air: (OnAir) -> Unit) {
    val end = if (Hand.phone) Side else 40.dp
    fun has(part: String) = only == ALL || only == part
    val best = if (only == ALL) r.best(text) else null
    if (best != null) item(key = "best") { Best(m, best, Modifier.padding(start = start, end = end, top = 12.dp, bottom = 6.dp), "${best.kind}/${best.key}" in liked, { like(best) }) { open(best) } }
    fun soon(list: List<OnAir>, modifier: Modifier) = items(list, key = { "soon/${it.channel.key}/${it.programme.start}" }) { x ->
        val plans = rememberPlans(); val taping = rememberTaping()
        Row(modifier, Arrangement.spacedBy(if (Hand.touch) 2.dp else 8.dp), Alignment.CenterVertically) {
            Hit(m, "soon/${x.channel.key}/${x.programme.start}", x.channel, meta(dayClock(x.programme.start, System.currentTimeMillis()), x.programme.title), Modifier.weight(1f), bell = x.channel.key to x.programme.start in set) { air(x) }
            if (mayRecord(x.channel)) RecordButton(m, "tape/${x.channel.key}/${x.programme.start}", plans.of(x.channel.profileId, x.channel.key, x.programme) != null) { taping.press(x.channel, x.programme) }
        }
    }
    if (Hand.phone) {
        val all = (if (has("films")) r.movies else emptyList()) + (if (has("series")) r.series else emptyList()) + (if (has("channels")) r.channels else emptyList())
        items(all.filter { it != best }, key = { "${it.kind}/${it.key}" }) { i -> Hit(m, "${i.kind}/${i.key}", i, meta(i), Modifier.fillMaxWidth().padding(horizontal = Side, vertical = 3.dp), "${i.kind}/${i.key}" in liked, { like(i) }) { open(i) } }
        if (has("now")) items(r.airing, key = { "now/${it.channel.key}" }) { x -> Hit(m, "now/${x.channel.key}", x.channel, x.programme.title, Modifier.fillMaxWidth().padding(horizontal = Side, vertical = 3.dp)) { air(x) } }
        if (r.coming.isNotEmpty() && has("soon")) {
            if (only == ALL) item(key = "soonTitle") { Box(Modifier.padding(top = 10.dp, bottom = 5.dp)) { RowTitle(stringResource(R.string.coming_up), start) } }
            soon(r.coming, Modifier.fillMaxWidth().padding(horizontal = Side, vertical = 3.dp))
        }
        return
    }
    fun posters(id: String, title: Int, list: List<Item>) {
        if (list.isEmpty() || !has(id)) return
        if (only == ALL) item(key = id) { CardRow(m, id, stringResource(title), list, { it.key }, start = start, all = { whole(id) }) { i, k -> if (i.kind == Kind.LIVE) ChannelCard(m, k, i) { open(i) } else PosterCard(m, k, i, { open(i) }) } }
        else items(list.chunked(4), key = { "$id/${it[0].key}" }) { line ->
            Row(Modifier.padding(start = start, top = 12.dp, bottom = 6.dp), Arrangement.spacedBy(16.dp)) { for (i in line) { if (i.kind == Kind.LIVE) ChannelCard(m, "$id/${i.key}", i) { open(i) } else PosterCard(m, "$id/${i.key}", i, { open(i) }) } }
        }
    }
    posters("films", R.string.films, r.movies)
    posters("series", R.string.series, r.series)
    posters("channels", R.string.channels, r.channels)
    if (r.airing.isNotEmpty() && has("now")) {
        if (only == ALL) item(key = "nowTitle") { Box(Modifier.padding(bottom = 8.dp)) { RowTitle(stringResource(R.string.now_on_tv), start) } }
        items(r.airing.take(if (only == ALL) 4 else 20), key = { "now/${it.channel.key}" }) { x -> Hit(m, "now/${x.channel.key}", x.channel, x.programme.title, Modifier.fillMaxWidth().padding(start = start, end = end, bottom = 6.dp)) { air(x) } }
    }
    if (r.coming.isNotEmpty() && has("soon")) {
        if (only == ALL) item(key = "soonTitle") { Box(Modifier.padding(top = 8.dp, bottom = 8.dp)) { RowTitle(stringResource(R.string.coming_up), start) } }
        // Shortened only while there is a button that shows the rest.
        val alone = r.copy(coming = emptyList()).isEmpty
        soon(r.coming.take(if (only == ALL && !alone) 6 else 40), Modifier.fillMaxWidth().padding(start = start, end = end, bottom = 6.dp))
    }
}

@Composable
private fun meta(i: Item) = meta(stringResource(when (i.kind) { Kind.MOVIE -> R.string.films; Kind.SERIES -> R.string.series; Kind.LIVE -> R.string.live }), i.year?.toString(), i.quality)

/** The likeliest result, large, ready to play. */
@Composable
private fun Best(m: ScreenMemory, item: Item, modifier: Modifier, liked: Boolean, onLike: () -> Unit, onOpen: () -> Unit) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val profile = LocalProfile.current
    Row(modifier.fillMaxWidth().quiet(20.dp).padding(14.dp), Arrangement.spacedBy(if (Hand.phone) 14.dp else 18.dp), Alignment.CenterVertically) {
        if (item.kind == Kind.LIVE) Logo(item, Modifier.size(118.dp, 74.dp).clip(corner(10.dp)))
        else Picture(item.poster, item.title, Modifier.width(if (Hand.phone) 88.dp else 96.dp).aspectRatio(2f / 3).clip(corner(10.dp)))
        Column(Modifier.weight(1f)) {
            Text(meta(item), style = Type.small, color = Ink.soft)
            Text(item.title, Modifier.padding(top = 3.dp, bottom = 12.dp), style = Type.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.focusGroup(), Arrangement.spacedBy(if (Hand.phone) 7.dp else 9.dp), Alignment.CenterVertically) {
                // A series needs an episode, which its own page offers.
                if (item.kind != Kind.SERIES) Pill(m, "best/play", stringResource(R.string.play), { if (item.kind == Kind.LIVE) onOpen() else { app.searched(profile.own, item.title, item); scope.launch { nav.push(app.repo.dao.resume(item, profile.viewer)) } } }, Modifier.weight(1f, fill = false), icon = Ph.Play, small = Hand.phone)
                if (item.kind != Kind.LIVE) Pill(m, "best/details", stringResource(R.string.details), onOpen, Modifier.weight(1f, fill = false), icon = if (Hand.phone) null else Ph.Info, small = Hand.phone)
                RoundButton(m, "best/fav", if (liked) Ph.HeartOn else Ph.Heart, stringResource(if (liked) R.string.remove_favourite else R.string.add_favourite), small = true, onClick = onLike)
            }
        }
    }
}

@Composable
private fun Hit(m: ScreenMemory, key: String, item: Item, under: String, modifier: Modifier, liked: Boolean = false, onLike: (() -> Unit)? = null, bell: Boolean? = null, onClick: () -> Unit) {
    val nav = LocalNav.current
    Focusable(m, key, onClick, modifier, if (item.kind == Kind.LIVE) ({ nav.push(Route.Station(item)) }) else null, scale = 1.01f, shape = corner(12.dp), ring = false, lift = false) { f ->
        Row(Modifier.fillMaxWidth().wash(if (f) Ink.hi else Color(0x14FFFFFF)).padding(8.dp), Arrangement.spacedBy(13.dp), Alignment.CenterVertically) {
            if (item.kind == Kind.LIVE) Logo(item, Modifier.size(58.dp, 42.dp).clip(corner(8.dp)), 5.dp)
            else Picture(item.poster, "", Modifier.width(42.dp).aspectRatio(2f / 3).clip(corner(7.dp)), plain = false)
            Column(Modifier.weight(1f)) {
                Words(item.title, style = Type.label, color = if (f) Ink.onHi else Ink.text)
                Words(under, style = Type.small, color = if (f) Color(0x99000000) else Ink.soft)
            }
            if (bell != null) Sign(if (bell) Ph.BellOn else Ph.Bell, null, 18.dp, if (f) Ink.onHi else if (bell) Ink.text else Ink.soft)
            if (onLike != null) Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onLike), Alignment.Center) { Sign(if (liked) Ph.HeartOn else Ph.Heart, stringResource(if (liked) R.string.remove_favourite else R.string.add_favourite), 20.dp, if (liked) Ink.text else Ink.soft) }
        }
    }
}
