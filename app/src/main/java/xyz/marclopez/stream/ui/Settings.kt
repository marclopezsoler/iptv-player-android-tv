package xyz.marclopez.stream.ui

import xyz.marclopez.stream.ownName
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.Login
import xyz.marclopez.stream.catalog.Profile
import xyz.marclopez.stream.source.Kind
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
fun SettingsScreen(m: ScreenMemory, profiles: List<Profile>, tab: Boolean = false) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val p = LocalProfile.current
    val prefs = app.prefs
    val dao = app.repo.dao
    val refresh by app.repo.refresh.collectAsState()
    var open by remember { mutableStateOf(m.values["open"] as Long?) }
    val version = LocalContext.current.let { remember { it.packageManager.getPackageInfo(it.packageName, 0).versionName } }
    val date = remember { DateFormat.getDateInstance(DateFormat.LONG) }
    val moment = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    val languages = remember { languageOptions() }
    val chooseLanguage = rememberLanguageChoice()
    val sizes = listOf(R.string.small, R.string.medium, R.string.large)
    val onOff = { b: Boolean -> if (b) R.string.on else R.string.off }

    Beside({ Text(stringResource(R.string.settings), if (Hand.phone) Modifier.padding(top = 14.dp, bottom = 6.dp) else Modifier.width(250.dp).padding(top = 52.dp + if (tab) TopSpace else 0.dp), style = Type.title) }) { rest ->
        Pivoted(.4f) {
            LazyColumn(rest, m.list("settings"), contentPadding = if (Hand.phone) PaddingValues(start = 10.dp, end = 10.dp, bottom = 20.dp) else PaddingValues(start = 10.dp, end = 10.dp, top = 40.dp + if (tab) TopSpace else 0.dp, bottom = if (tab) 90.dp else 40.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item(key = "language") { Setting(m, "language", stringResource(R.string.app_language), null, if (prefs.language.isEmpty()) if (Hand.touch) ownName(java.util.Locale.getDefault().toLanguageTag()) else stringResource(R.string.system_language) else ownName(prefs.language), onClick = chooseLanguage) }
                header("h0", R.string.appearance)
                if (!Hand.phone) item(key = "view") {
                    val title = stringResource(R.string.view_title); val options = View.entries.map { Option(it.name, stringResource(it.label)) }
                    Setting(m, "view", title, null, stringResource(prefs.view.label)) { nav.push(Route.Choose(title, options, prefs.view.name) { prefs.view = View.valueOf(it) }) }
                }
                item(key = "style") {
                    val title = stringResource(R.string.style_title); val options = Style.entries.map { Option(it.name, stringResource(it.label)) }
                    Setting(m, "style", title, null, stringResource(prefs.style.label)) { nav.push(Route.Choose(title, options, prefs.style.name) { prefs.style = Style.valueOf(it) }) }
                }
                header("h1", R.string.profiles)
                for (x in profiles.sortedBy { it.id }) item(key = "p${x.id}") {
                    Column {
                        // The full sentences speak of a TV.
                        val note = if (Hand.touch) listOf("https", "http").firstOrNull { x.base.startsWith("$it://") }?.uppercase() else if (x.base.startsWith("http://")) stringResource(R.string.not_encrypted) else if (x.base.startsWith("https://")) stringResource(R.string.encrypted) else null
                        Setting(m, "p${x.id}", if (x.login == Login.FREE) countryName(x.base) else x.name, note, if (x.id == p.id) stringResource(R.string.in_use) else "", initial = x.id == p.id && !tab) { open = if (open == x.id) null else x.id; m.values["open"] = open }
                        if (open == x.id) {
                            // Entered at its first button, never at the nearest one, which is Delete.
                            val first = remember { androidx.compose.ui.focus.FocusRequester() }
                            Row(Modifier.fillMaxWidth().focusRestorer(first).focusGroup().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (x.id != p.id) Pill(m, "use${x.id}", stringResource(R.string.switch_to), { app.scope.launch { dao.touch(x.id, System.currentTimeMillis()) }; nav.reset(Route.Main) }, Modifier.focusRequester(first))
                            Pill(m, "edit${x.id}", stringResource(R.string.edit), { nav.push(Route.Login(x)) }, if (x.id == p.id) Modifier.focusRequester(first) else Modifier)
                            val ask = stringResource(R.string.delete_profile, x.name); val yes = stringResource(R.string.delete)
                            Pill(m, "del${x.id}", yes, { nav.push(Route.Ask(ask, yes) { app.scope.launch { app.repo.delete(x) } }) })
                        }
                        }
                    }
                }
                item(key = "add") { Setting(m, "add", stringResource(R.string.add_profile), null, "") { nav.push(Route.Login()) } }
                item(key = "close") { Setting(m, "close", stringResource(R.string.close_session), stringResource(R.string.close_session_desc).takeIf { !Hand.touch }, "") { app.closeSession(); nav.reset(Route.Profiles) } }
                if (p.login == Login.XTREAM) {
                    header("h2", R.string.account)
                    item(key = "expiry") { Setting(m, "expiry", p.expiresAt?.let { stringResource(R.string.expires, date.format(Date(it))) } ?: stringResource(R.string.no_expiry), p.maxConnections?.let { stringResource(R.string.connections, it) }, "") {} }
                }
                header("h3", R.string.catalogue)
                item(key = "refresh") { Setting(m, "refresh", stringResource(if (refresh.busy.isEmpty()) R.string.refresh_now else R.string.refreshing), null, "") { if (refresh.busy.isEmpty()) app.refresh(p.id, force = true) } }
                for ((k, n, at) in listOf(Triple(Kind.MOVIE, R.string.films, p.moviesAt), Triple(Kind.SERIES, R.string.series, p.seriesAt), Triple(Kind.LIVE, R.string.live, p.liveAt)).filter { it.first == Kind.LIVE || p.login != Login.FREE })
                    item(key = "at$k") {
                        val age = if (at == 0L) stringResource(R.string.never) else stringResource(R.string.updated, moment.format(Date(at)))
                        Setting(m, "at$k", stringResource(n), refresh.problems[k]?.let { problemText(it) + " " + age } ?: age, stringResource(R.string.edit_categories)) { nav.push(Route.Categories(k)) }
                    }
                header("h4", R.string.playback)
                item(key = "audio") {
                    val title = stringResource(R.string.audio_language); val none = stringResource(R.string.original)
                    Setting(m, "audio", title, null, if (prefs.audio.isEmpty()) none else languageName(prefs.audio)) {
                        nav.push(Route.Choose(title, listOf(Option("", none)) + languages, prefs.audio) { prefs.audio = it })
                    }
                }
                item(key = "subs") {
                    val title = stringResource(R.string.subtitle_language); val none = stringResource(R.string.off)
                    Setting(m, "subs", title, null, if (prefs.subs.isEmpty()) none else languageName(prefs.subs)) {
                        nav.push(Route.Choose(title, listOf(Option("", none)) + languages, prefs.subs) { prefs.subs = it })
                    }
                }
                item(key = "size") { Setting(m, "size", stringResource(R.string.subtitle_size), null, stringResource(sizes[prefs.subSize])) { prefs.subSize = (prefs.subSize + 1) % 3 } }
                if (!Hand.touch) item(key = "rate") { Setting(m, "rate", stringResource(R.string.match_rate), stringResource(R.string.match_rate_desc), stringResource(onOff(prefs.matchRate))) { prefs.matchRate = !prefs.matchRate } }
                if (!Hand.phone) item(key = "preview") { Setting(m, "preview", stringResource(R.string.live_preview), null, stringResource(onOff(prefs.livePreview))) { prefs.livePreview = !prefs.livePreview } }
                item(key = "decode") { Setting(m, "decode", stringResource(R.string.always_decode), stringResource(R.string.always_decode_desc), stringResource(onOff(prefs.alwaysDecode))) { prefs.alwaysDecode = !prefs.alwaysDecode } }
                header("h6", R.string.privacy)
                if (!Hand.touch) item(key = "shelf") { Setting(m, "shelf", stringResource(R.string.home_shelf), stringResource(R.string.home_shelf_desc), stringResource(onOff(prefs.homeShelf))) { prefs.homeShelf = !prefs.homeShelf } }
                item(key = "art") { Setting(m, "art", stringResource(R.string.outside_art), stringResource(R.string.outside_art_desc), stringResource(onOff(prefs.outsideArt))) { prefs.outsideArt = !prefs.outsideArt } }
                item(key = "clear") {
                    val ask = stringResource(R.string.clear_history_ask); val yes = stringResource(R.string.clear)
                    Setting(m, "clear", stringResource(R.string.clear_history), null, "") { nav.push(Route.Ask(ask, yes) { app.scope.launch { dao.dropProgress(p.id) } }) }
                }
                header("h5", R.string.about)
                item(key = "how") { Setting(m, "how", stringResource(R.string.how), SITE, "", onClick = rememberHow()) }
                item(key = "about") { Setting(m, "about", stringResource(R.string.about_text, version ?: "") + FILM_CREDIT, null, "") {} }
            }
        }
    }
}

private fun LazyListScope.header(key: String, title: Int) = item(key = key) { Text(stringResource(title), Modifier.padding(start = 6.dp, top = 16.dp, bottom = 4.dp), style = Type.label, color = Ink.soft) }

@Composable
private fun Setting(m: ScreenMemory, key: String, title: String, note: String?, value: String, initial: Boolean = false, onClick: () -> Unit) =
    Focusable(m, key, onClick, scale = 1.02f, initial = initial) { focused ->
        Row(Modifier.fillMaxWidth().background(if (focused) Ink.lit else Ink.raised).padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = Type.label)
                if (note != null) Text(note, style = Type.small, color = Ink.soft)
            }
            Text(value, Modifier.padding(start = 14.dp).widthIn(max = if (Hand.phone) 150.dp else 400.dp), style = Type.label, color = Ink.soft)
        }
    }

/** The licence of the scenes on the character's glasses asks for this. Names only, so it is the same in every language. */
private const val FILM_CREDIT = "\nBig Buck Bunny, Sintel, Spring © Blender Foundation, CC BY"
