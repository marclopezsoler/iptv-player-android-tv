package xyz.marclopez.stream.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.marclopez.stream.R
import xyz.marclopez.stream.StreamApp
import xyz.marclopez.stream.catalog.Profile
import xyz.marclopez.stream.share.Answer
import xyz.marclopez.stream.share.Asking
import xyz.marclopez.stream.share.Handed
import xyz.marclopez.stream.share.Tv
import xyz.marclopez.stream.source.Kind
import xyz.marclopez.stream.source.SourceException
import kotlinx.coroutines.launch

/** What to tell a TV about this, or null for what it could not find by itself. */
fun Route.handed(at: Long): Handed? = when (this) {
    is Route.Film -> Handed(Kind.MOVIE.name, item.key, item.rawTitle, at = at)
    is Route.Show -> Handed(Kind.SERIES.name, series.key, series.rawTitle, episode.season, episode.number, at)
    is Route.Channel -> Handed(Kind.LIVE.name, channel.key, channel.rawTitle)
    else -> null
}

/** The same title in this device's own profile. Numbers alone may mean something else at another provider, so the title has to agree. */
suspend fun StreamApp.find(p: Profile, h: Handed): Route? {
    val kind = Kind.entries.find { it.name == h.kind } ?: return null
    val item = repo.dao.item(p.id, kind, h.key)?.takeIf { it.rawTitle == h.title } ?: repo.dao.titled(p.id, kind, h.title) ?: return null
    val at = maxOf(0, h.at)
    return when (kind) {
        Kind.LIVE -> Route.Channel(item, repo.dao.channels(p.id, item.categoryId))
        Kind.MOVIE -> Route.Film(item, at)
        Kind.SERIES -> {
            try { repo.detail(p, item) } catch (_: SourceException) { }
            repo.dao.episodes(p.id, item.key).find { it.season == h.season && it.number == h.number }?.let { Route.Show(item, it, at) }
        }
    }
}

@Composable
internal fun SameNumber(m: ScreenMemory, a: Asking) {
    Text(a.name, style = Type.label, color = Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
    LeftToRight { Text(a.number.take(3) + " " + a.number.drop(3), Modifier.padding(vertical = 4.dp), style = Type.display(if (Hand.phone) 38 else 64).copy(letterSpacing = 2.sp)) }
    Text(stringResource(R.string.same_number), Modifier.padding(bottom = 16.dp), style = Type.row)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Pill(m, "no", stringResource(R.string.cancel), { a.answer.complete(false) }, initial = true)
        Pill(m, "yes", stringResource(R.string.matches), { a.answer.complete(true) })
    }
}

/** On a TV: which phones may play on it. While it is open a new one can be added. */
@Composable
fun PhonesScreen(m: ScreenMemory) {
    val nearby = LocalApp.current.nearby
    val nav = LocalNav.current
    DisposableEffect(Unit) { nearby.pairing = true; onDispose { nearby.pairing = false; nearby.asking?.answer?.complete(false) } }
    val asking = nearby.asking
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Side, vertical = 60.dp)) {
        if (asking != null) Column(Modifier.widthIn(max = 560.dp).glass(28.dp).padding(30.dp)) { SameNumber(remember(asking) { ScreenMemory() }, asking) }
        else {
            Text(stringResource(R.string.play_from_phone), style = Type.display(46))
            Text(stringResource(R.string.tv_help, stringResource(R.string.play_on_tv)), Modifier.padding(top = 10.dp, bottom = 26.dp).widthIn(max = 640.dp), style = Type.row, color = Ink.soft)
            val gone = stringResource(R.string.delete)
            Column(Modifier.widthIn(max = 560.dp), Arrangement.spacedBy(6.dp)) {
                nearby.trusted.forEachIndexed { n, p ->
                    Line(m, p.id, Ph.Mobile, p.name, null, n == 0) { nav.push(Route.Ask(p.name, gone, title = p.name, danger = true) { nearby.forget(p) }) }
                }
            }
        }
    }
}

/** The viewer's other devices, on a phone and on a TV alike. Two devices with this open can be paired for it. */
@Composable
fun SyncScreen(m: ScreenMemory) {
    val app = LocalApp.current
    val nearby = app.nearby
    var tvs by remember { mutableStateOf<List<Tv>>(emptyList()) }
    var chosen by remember { mutableStateOf<Tv?>(null) }
    DisposableEffect(Unit) { nearby.syncing = true; nearby.pairing = !Hand.touch; onDispose { nearby.syncing = false; nearby.pairing = false; nearby.asking?.answer?.complete(false) } }
    val met = remember { HashSet<String>() }
    // Opening this is how the viewer says that this network is one to sync on.
    LaunchedEffect(Unit) { nearby.look { l -> tvs = l; for (tv in l) if (nearby.trusted.any { it.id == tv.id && it.sync } && met.add(tv.id)) app.scope.launch { nearby.sync(tv, app.repo.book) } } }
    LaunchedEffect(chosen) { chosen?.let { tv -> if (nearby.pair(tv)) nearby.sync(tv, app.repo.book); chosen = null } }
    val asking = nearby.asking
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Side, vertical = if (Hand.phone) 24.dp else 60.dp)) {
        if (asking != null) Column(Modifier.widthIn(max = 560.dp).glass(28.dp).padding(30.dp)) { SameNumber(remember(asking) { ScreenMemory() }, asking) }
        else {
            Text(stringResource(R.string.sync), style = Type.display(if (Hand.phone) 32 else 46))
            Text(stringResource(R.string.sync_help), Modifier.padding(top = 10.dp, bottom = 26.dp).widthIn(max = 640.dp), style = if (Hand.phone) Type.body else Type.row, color = Ink.soft)
            if (Hand.touch) Text(stringResource(R.string.sync_home), Modifier.padding(bottom = 26.dp).widthIn(max = 640.dp), style = Type.body, color = Ink.soft)
            Column(Modifier.widthIn(max = 560.dp), Arrangement.spacedBy(6.dp)) {
                for (p in nearby.trusted) {
                    val last = if (p.last > 0) stringResource(R.string.sync_last, java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(p.last))) else stringResource(R.string.sync_never)
                    Setting(m, p.id, p.name, last.takeIf { p.sync }, on = p.sync) {
                        nearby.sync(p, !p.sync)
                        if (!p.sync) tvs.find { it.id == p.id }?.let { tv -> app.scope.launch { nearby.sync(tv, app.repo.book) } }
                    }
                }
                val known = nearby.trusted.map { it.id }
                // A phone is never the one asked: adding it starts on the phone.
                for (tv in tvs) if (tv.id !in known && !tv.phone) Setting(m, tv.id, tv.name, null, if (chosen == tv) "…" else "", Ph.Tv) { if (chosen == null) chosen = tv }
                if (chosen == null) CircularProgressIndicator(Modifier.padding(14.dp).size(18.dp), Color.White, 2.dp)
            }
        }
    }
}

/** On a phone, beside the picture: the TVs there are. [onPlaying] once one of them has taken over. */
@Composable
fun SharePanel(m: ScreenMemory, modifier: Modifier, what: () -> Handed?, onPlaying: (String) -> Unit) {
    val nearby = LocalApp.current.nearby
    var tvs by remember { mutableStateOf<List<Tv>>(emptyList()) }
    var chosen by remember { mutableStateOf<Tv?>(null) }
    /** The TV that is playing something else, and whether this could go beside it. */
    var taken by remember { mutableStateOf<Pair<Tv, Boolean>?>(null) }
    var how by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    val help = stringResource(R.string.phone_help, stringResource(R.string.settings), stringResource(R.string.play_from_phone))
    val lacks = stringResource(R.string.tv_lacks); val silent = stringResource(R.string.tv_silent); val declined = stringResource(R.string.tv_declined)
    LaunchedEffect(Unit) { nearby.look { tvs = it } }
    LaunchedEffect(chosen) {
        val tv = chosen ?: return@LaunchedEffect
        problem = null
        suspend fun send() = what()?.let { nearby.send(tv, it.copy(how = how)) } ?: Answer.MISSING
        var answer = send()
        // First time, or the TV has forgotten this phone.
        if (answer == Answer.STRANGER) answer = if (nearby.pair(tv)) send() else Answer.STRANGER
        when (answer) {
            Answer.PLAYING -> onPlaying(tv.name)
            Answer.MISSING -> problem = lacks
            Answer.SILENT -> problem = silent
            Answer.STRANGER -> problem = help
            Answer.BUSY, Answer.FULL -> taken = tv to (answer == Answer.BUSY)
            Answer.DECLINED -> problem = declined
        }
        chosen = null; how = ""
    }
    DisposableEffect(Unit) { onDispose { nearby.asking?.answer?.complete(false) } }
    val asking = nearby.asking
    Column(modifier.padding(if (Hand.phone) 14.dp else 26.dp).fillMaxHeight().width(330.dp).glass(tone = .42f).verticalScroll(rememberScrollState()).padding(20.dp)) {
        if (asking != null) SameNumber(remember(asking) { ScreenMemory() }, asking)
        else {
            Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(stringResource(R.string.play_on_tv), style = Type.row)
                if (tvs.isEmpty() || chosen != null) CircularProgressIndicator(Modifier.size(18.dp), Color.White, 2.dp)
            }
            val other = taken
            if (other != null) {
                Text(other.first.name, style = Type.label, color = Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.tv_busy), Modifier.padding(top = 4.dp, bottom = 14.dp), style = Type.row)
                fun go(as_: String) { taken = null; how = as_; chosen = other.first }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(m, "instead", stringResource(R.string.arrive_replace), { go(Handed.INSTEAD) }, icon = Ph.Play)
                    if (other.second) Pill(m, "beside", stringResource(R.string.arrive_add), { go(Handed.BESIDE) }, icon = Ph.Grid)
                    Pill(m, "leave", stringResource(R.string.cancel), { taken = null })
                }
            } else if (chosen != null && how.isNotEmpty()) Text(stringResource(R.string.tv_accept), Modifier.padding(vertical = 8.dp), style = Type.row)
            else for (tv in tvs) if (!tv.phone) Focusable(m, tv.id, { if (chosen == null) chosen = tv }, scale = 1f, shape = corner(14.dp), ring = false, lift = false) { focused ->
                Row(Modifier.fillMaxWidth().wash(if (focused || chosen == tv) Color(0x38FFFFFF) else Color(0x00FFFFFF)).padding(horizontal = 12.dp, vertical = 13.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Sign(Ph.Tv, null, 22.dp, Ink.text)
                    Text(tv.name, Modifier.weight(1f), style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            (problem ?: help.takeIf { tvs.all { it.phone } })?.let { Text(it, Modifier.padding(top = 8.dp), style = Type.body, color = if (problem != null) Ink.text else Ink.soft) }
        }
    }
}
