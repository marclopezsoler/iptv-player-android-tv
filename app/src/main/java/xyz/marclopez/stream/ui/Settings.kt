package xyz.marclopez.stream.ui

import kotlinx.coroutines.flow.combine
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import xyz.marclopez.stream.Updates
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.delay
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.Login
import xyz.marclopez.stream.catalog.MOST_VIEWERS
import xyz.marclopez.stream.catalog.mayGo
import xyz.marclopez.stream.catalog.Profile
import xyz.marclopez.stream.catalog.BackupOrder
import xyz.marclopez.stream.catalog.isFor
import xyz.marclopez.stream.source.Kind
import kotlinx.coroutines.launch
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.lifecycle.compose.LifecycleResumeEffect
import xyz.marclopez.stream.Upkeep
import java.text.DateFormat
import java.util.Date

private class Section(val id: String, val title: Int, val body: @Composable ColumnScope.() -> Unit)

/** A menu of sections on the left, which follows along; the sections themselves on the right. A phone has the menu above. */
@Composable
fun SettingsScreen(m: ScreenMemory, profiles: List<Profile>, toTabs: (() -> Unit)? = null) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val p = LocalProfile.current
    val prefs = app.prefs
    val dao = app.repo.dao
    val refresh by app.repo.refresh.collectAsState()
    val hidden by remember(p.id) { dao.hiddenChannels(p.id) }.collectAsState(emptyList())
    val lists by remember(p.own) { dao.lists(p.own) }.collectAsState(emptyList())
    val pin by remember { app.locks.state }.collectAsState(null)
    val locked by remember(p.id) { combine(dao.markedCategories(p.id), dao.lockedTitles(p.id)) { a, b -> a.size + b.size } }.collectAsState(0)
    var open by remember { mutableStateOf(m.values["open"] as Long?) }
    val viewers = remember { app.repo.viewers }.kept(m, "viewers").value.orEmpty()
    var seat by remember { mutableStateOf(m.values["seat"] as Long?) }
    // Also those that are only for others.
    val every = remember { app.repo.everyProfile() }.kept(m, "every").value ?: profiles
    val given = remember { dao.givenFlow() }.kept(m, "given").value.orEmpty()
    val version = LocalContext.current.let { remember { it.packageManager.getPackageInfo(it.packageName, 0).versionName } }
    val date = remember { DateFormat.getDateInstance(DateFormat.LONG) }
    val moment = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    val languages = remember { languageOptions() }
    val chooseLanguage = rememberLanguageChoice()
    val sizes = listOf(R.string.small, R.string.medium, R.string.large)

    // A child finds nothing here but the way to somebody else, until the PIN is entered.
    val sections = if (LocalKid.current && pin?.shut == true) listOf(Section("viewers", R.string.viewers) {
        for (v in viewers) Setting(m, "v${v.id}", called(v.name), null, meta(stringResource(R.string.viewer_now).takeIf { v.id == p.viewer }, stringResource(R.string.kids).takeIf { v.kids }, stringResource(R.string.locked).takeIf { v.locked }), icon = Ph.User) {
            val go = { app.watchAs(v.id); nav.reset(Route.Main) }
            if (v.id != p.viewer) if (v.locked) app.ifOpen(nav, go) else go()
        }
        Setting(m, "open", stringResource(R.string.pin_enter), null, "", icon = Ph.Lock) { app.ifOpen(nav) {} }
    }) else listOfNotNull(
        Section("help", R.string.help) {
            val helper = LocalHelper.current; val hints = LocalHints.current; val scope = rememberCoroutineScope()
            Setting(m, "helper", stringResource(R.string.help), stringResource(R.string.help_ball), "") { scope.launch { val h = dao.has(p, System.currentTimeMillis()); helper?.menu(h) } }
            Setting(m, "hints", stringResource(R.string.hints_on), stringResource(R.string.hints_on_desc), on = prefs.hints) { prefs.hints = !prefs.hints }
            Setting(m, "news", stringResource(R.string.new_in, NEWS), null, "") { hints.show(Hint.NEWS) }
        },
        Section("look", R.string.appearance) {
            if (!Hand.phone) {
                val title = stringResource(R.string.view_title); val options = View.entries.map { Option(it.name, stringResource(it.label)) }
                Setting(m, "view", title, null, stringResource(prefs.view.label)) { nav.push(Route.Choose(title, options, prefs.view.name, { Mini(View.valueOf(it), prefs.style) }) { prefs.view = View.valueOf(it) }) }
            }
            val title = stringResource(R.string.style_title); val options = Style.entries.map { Option(it.name, stringResource(it.label)) }
            Setting(m, "style", title, null, stringResource(prefs.style.label)) { nav.push(Route.Choose(title, options, prefs.style.name, { Mini(prefs.view, Style.valueOf(it)) }) { prefs.style = Style.valueOf(it) }) }
            Setting(m, "language", stringResource(R.string.app_language), null, if (prefs.language.isEmpty()) if (Hand.touch) ownName(java.util.Locale.getDefault().toLanguageTag()) else stringResource(R.string.system_language) else ownName(prefs.language), onClick = chooseLanguage)
        },
        Section("viewers", R.string.viewers) {
            for (v in viewers) {
                // The help points at the first one, whoever that is.
                Setting(m, if (v == viewers.first()) "v0" else "v${v.id}", called(v.name), null, meta(stringResource(R.string.viewer_now).takeIf { v.id == p.viewer }, stringResource(R.string.kids).takeIf { v.kids }, stringResource(R.string.locked).takeIf { pin != null && v.locked }), icon = Ph.User) { seat = if (seat == v.id) null else v.id; m.values["seat"] = seat }
                if (seat == v.id) {
                    val first = remember { FocusRequester() }
                    Buttons(Modifier.fillMaxWidth().focusRestorer(first).focusGroup().padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 12.dp)) {
                        if (v.id != p.viewer) Pill(m, "watch${v.id}", stringResource(R.string.viewer_use), { val go = { app.watchAs(v.id); nav.reset(Route.Main) }; if (v.locked) app.ifOpen(nav, go) else go() }, Modifier.focusRequester(first))
                        Pill(m, "name${v.id}", stringResource(R.string.edit), { nav.push(Route.ViewerName(v)) }, if (v.id == p.viewer) Modifier.focusRequester(first) else Modifier)
                        val shut = pin != null && v.locked
                        if (viewers.size > 1) Pill(m, "pick${v.id}", stringResource(R.string.kids_pick), { app.ifOpen(nav) { nav.push(Route.See(v)) } })
                        if (!v.kids) Pill(m, "lock${v.id}", stringResource(if (shut) R.string.unlock else R.string.pin_lock_it), { app.withPin(nav) { app.setLock(v, !shut) } })
                        val others = viewers.any { !it.locked && !it.kids && it.id != v.id }; val lockAsk = stringResource(R.string.kids_lock_ask); val lockYes = stringResource(R.string.pin_lock_it)
                        if (v.kids || v != viewers.first()) Pill(m, "kids${v.id}", stringResource(if (v.kids) R.string.kids_off else R.string.kids_on), { app.withPin(nav) {
                            app.setKids(v, !v.kids)
                            // What was on the screens before is not for them.
                            if (v.id == p.viewer) nav.reset(Route.Main)
                            if (!v.kids) {
                                nav.push(Route.See(v.copy(kids = true)))
                                if (others) nav.push(Route.Ask(lockAsk, lockYes, unlocking = true) { for (o in viewers) if (!o.kids && o.id != v.id) app.setLock(o, true) })
                            }
                        } })
                        val ask = stringResource(R.string.delete_viewer, called(v.name)); val yes = stringResource(R.string.delete)
                        if (mayGo(v.id, viewers, p.viewer)) Pill(m, "drop${v.id}", yes, { val go = { nav.push(Route.Ask(ask, yes, key = v.name, danger = true) { app.removeViewer(v.id) }) }; if (v.locked || v.kids) app.ifOpen(nav, go) else go() }, danger = true)
                    }
                }
            }
            if (viewers.size > 1) {
                val title = stringResource(R.string.open_as); val note = stringResource(R.string.open_as_desc); val ask = stringResource(R.string.open_as_any)
                val options = listOf(Option("", ask)) + viewers.map { Option("${it.id}", called(it.name)) }
                val now = opensAs(prefs.openAs, viewers)?.toString().orEmpty()
                Setting(m, "openAs", title, note, options.first { it.key == now }.label) { nav.push(Route.Choose(title, options, now, note = note) { prefs.openAs = it.toLongOrNull() }) }
            }
            if (viewers.size < MOST_VIEWERS) Setting(m, "addViewer", stringResource(R.string.add_viewer), stringResource(R.string.viewers_desc), "", icon = Ph.Add) { app.ifOpen(nav) { nav.push(Route.ViewerName()) } }
        },
        Section("profiles", R.string.profiles) {
            for (x in every.sortedBy { it.id }) {
                val mine = x.isFor(p.viewer, given); val whose = viewers.filter { x.isFor(it.id, given) }
                val only = if (whose.size == viewers.size) null else stringResource(R.string.only_for, whose.map { called(it.name) }.joinToString(", "))
                // The full sentences speak of a TV.
                val safe = if (Hand.touch) listOf("https", "http").firstOrNull { x.base.startsWith("$it://") }?.uppercase() else if (x.base.startsWith("http://")) stringResource(R.string.not_encrypted) else if (x.base.startsWith("https://")) stringResource(R.string.encrypted) else null
                Setting(m, "source${x.id}", x.title(), meta(stringResource(x.login.label), safe, only), if (x.id == p.id) stringResource(R.string.in_use) else "", icon = x.login.icon) { open = if (open == x.id) null else x.id; m.values["open"] = open }
                if (open == x.id) {
                    // Entered at its first button, never at the nearest one, which is Delete.
                    val first = remember { androidx.compose.ui.focus.FocusRequester() }
                    Buttons(Modifier.fillMaxWidth().focusRestorer(first).focusGroup().padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 12.dp)) {
                        if (mine && x.id != p.id) Pill(m, "use${x.id}", stringResource(R.string.switch_to), { app.scope.launch { dao.touch(x.id, System.currentTimeMillis()) }; nav.reset(Route.Main) }, Modifier.focusRequester(first))
                        // Whoever does not have it can only be given it.
                        if (mine) Pill(m, "edit${x.id}", stringResource(R.string.edit), { nav.push(if (x.login == Login.FILES) Route.Places(x.id) else Route.Login(x)) }, if (x.id == p.id) Modifier.focusRequester(first) else Modifier)
                        if (viewers.size > 1) Pill(m, "who${x.id}", stringResource(R.string.for_who), { app.ifOpen(nav) { nav.push(Route.ForWhom(x)) } }, if (mine) Modifier else Modifier.focusRequester(first))
                        val ask = stringResource(R.string.delete_profile, x.name); val yes = stringResource(R.string.delete)
                        if (mine) Pill(m, "del${x.id}", yes, { nav.push(Route.Ask(ask, yes, key = x.name, danger = true) { app.removeProfile(x) }) }, danger = true)
                    }
                }
            }
            Setting(m, "add", stringResource(R.string.add_profile), null, "", icon = Ph.Add) { nav.push(Route.Login()) }
            Setting(m, "export", stringResource(R.string.move_out), stringResource(R.string.move_out_desc), "", icon = Ph.Swap) { app.ifOpen(nav) { nav.push(Route.Export) } }
            Setting(m, "import", stringResource(R.string.move_in), stringResource(R.string.move_in_desc), "", icon = Ph.Down) { app.ifOpen(nav) { nav.push(Route.Import) } }
            Setting(m, "close", stringResource(R.string.close_session), stringResource(R.string.close_session_desc).takeIf { !Hand.touch }, "", icon = Ph.Leave) { app.closeSession(); nav.reset(Route.Profiles) }
        },
        if (p.login != Login.XTREAM) null else Section("account", R.string.account) {
            Setting(m, "expiry", p.expiresAt?.let { stringResource(R.string.expires, date.format(Date(it))) } ?: stringResource(R.string.no_expiry), p.maxConnections?.let { stringResource(R.string.connections, it) }, "") {}
        },
        Section("catalogue", R.string.catalogue) {
            Setting(m, "refresh", stringResource(if (refresh.busy.isEmpty()) R.string.refresh_now else R.string.refreshing), null, "") { if (refresh.busy.isEmpty()) app.refresh(p.id, force = true) }
            for ((k, n, at) in listOf(Triple(Kind.MOVIE, R.string.films, p.moviesAt), Triple(Kind.SERIES, R.string.series, p.seriesAt), Triple(Kind.LIVE, R.string.live, p.liveAt)).filter { it.first in p.login.kinds }) {
                val age = if (at == 0L) stringResource(R.string.never) else stringResource(R.string.updated, moment.format(Date(at)))
                Setting(m, "at$k", stringResource(n), refresh.problems[k]?.let { problemText(it) + " " + age } ?: age, stringResource(R.string.edit_categories)) { nav.push(Route.Categories(k)) }
            }
            if (p.login == Login.FILES) Setting(m, "places", stringResource(R.string.places), null) { nav.push(Route.Places(p.id)) }
            if (!LocalKid.current) Setting(m, "kept", stringResource(R.string.kept), stringResource(R.string.kept_desc), "", icon = Ph.Save) { nav.push(Route.Kept) }
            Setting(m, "lists", stringResource(R.string.my_lists), null, if (lists.isEmpty()) "" else "${lists.size}") { nav.push(Route.Lists()) }
            if (hidden.isNotEmpty()) Setting(m, "hidden", stringResource(R.string.hidden_channels), null, "${hidden.size}") { nav.push(Route.Hidden) }
        },
        Section("playback", R.string.playback) {
            val audio = stringResource(R.string.audio_language); val original = stringResource(R.string.original)
            Setting(m, "audio", audio, null, if (prefs.audio.isEmpty()) original else languageName(prefs.audio)) { nav.push(Route.Choose(audio, listOf(Option("", original)) + languages, prefs.audio) { prefs.audio = it }) }
            val subs = stringResource(R.string.subtitle_language); val none = stringResource(R.string.off)
            Setting(m, "subs", subs, null, if (prefs.subs.isEmpty()) none else languageName(prefs.subs)) { nav.push(Route.Choose(subs, listOf(Option("", none)) + languages, prefs.subs) { prefs.subs = it }) }
            Setting(m, "size", stringResource(R.string.subtitle_size), null, stringResource(sizes[prefs.subSize])) { prefs.subSize = (prefs.subSize + 1) % 3 }
            Setting(m, "colour", stringResource(R.string.subtitle_colour), null, stringResource(SUB_COLOURS[prefs.subColour].first)) { prefs.subColour = (prefs.subColour + 1) % SUB_COLOURS.size }
            Setting(m, "shape", stringResource(R.string.picture_shape), null, stringResource(SHAPES[prefs.shape].first)) { prefs.shape = (prefs.shape + 1) % SHAPES.size }
            val backup = stringResource(R.string.backup); val backupNote = stringResource(R.string.backup_desc)
            val orders = listOf(BackupOrder.LOWER to R.string.backup_lower, BackupOrder.HIGHER to R.string.backup_higher, BackupOrder.OFF to R.string.backup_off).map { (o, t) -> Option(o.name, stringResource(t)) }
            if (Kind.LIVE in p.login.kinds) Setting(m, "backup", backup, backupNote, orders.first { it.key == prefs.backup.name }.label) { nav.push(Route.Choose(backup, orders, prefs.backup.name, note = backupNote) { prefs.backup = BackupOrder.valueOf(it) }) }
            if (!Hand.touch) Setting(m, "rate", stringResource(R.string.match_rate), stringResource(R.string.match_rate_desc), on = prefs.matchRate) { prefs.matchRate = !prefs.matchRate }
            if (!Hand.phone) Setting(m, "preview", stringResource(R.string.live_preview), null, on = prefs.livePreview) { prefs.livePreview = !prefs.livePreview }
            if (!Hand.touch) Setting(m, "phones", stringResource(R.string.play_from_phone), null, LocalApp.current.nearby.trusted.size.takeIf { it > 0 }?.toString().orEmpty()) { nav.push(Route.Phones) }
            if (!Hand.touch) {
                val title = stringResource(R.string.arrive_title); val options = Arrival.entries.map { Option(it.name, stringResource(it.label)) }
                Setting(m, "arrival", title, null, stringResource(prefs.arrival.label)) { nav.push(Route.Choose(title, options, prefs.arrival.name) { prefs.arrival = Arrival.valueOf(it) }) }
            }
            Setting(m, "sync", stringResource(R.string.sync), stringResource(R.string.sync_desc), LocalApp.current.nearby.trusted.count { it.sync }.takeIf { it > 0 }?.toString().orEmpty()) { nav.push(Route.Sync) }
            if (Hand.touch) CalendarSetting(m)
            Setting(m, "startLast", stringResource(R.string.start_last), null, on = prefs.startLast) { prefs.startLast = !prefs.startLast }
            Setting(m, "decode", stringResource(R.string.always_decode), stringResource(R.string.always_decode_desc), on = prefs.alwaysDecode) { prefs.alwaysDecode = !prefs.alwaysDecode }
        },
        Section("privacy", R.string.privacy) {
            if (pin == null) Setting(m, "pin", stringResource(R.string.pin_lock), stringResource(R.string.pin_lock_desc), on = false) { app.withPin(nav) { nav.push(Route.Locked) } }
            else Setting(m, "pin", stringResource(R.string.locked), null, "$locked", icon = Ph.Lock) { nav.push(Route.Locked) }
            if (!Hand.touch) Setting(m, "shelf", stringResource(R.string.home_shelf), stringResource(R.string.home_shelf_desc), on = prefs.homeShelf) { prefs.homeShelf = !prefs.homeShelf }
            Setting(m, "art", stringResource(R.string.outside_art), stringResource(R.string.outside_art_desc), on = prefs.outsideArt) { prefs.outsideArt = !prefs.outsideArt }
            val clear = stringResource(R.string.clear_history); val ask = stringResource(R.string.clear_history_ask) + " " + stringResource(R.string.clear_also); val yes = stringResource(R.string.clear)
            Setting(m, "clear", clear, null, "") { nav.push(Route.Ask(ask, yes, title = clear, danger = true) { prefs.forgetSearches(p.own); app.scope.launch { app.repo.forgetHistory(p.own) } }) }
        },
        Section("about", R.string.about) {
            val hints = LocalHints.current
            Setting(m, "how", SITE, null, "", onClick = rememberHow())
            val updates = LocalApp.current.updates
            val at = updates.state
            val app = LocalApp.current
            val language = LocalConfiguration.current.locales[0].toLanguageTag()
            // The card opens by itself only as the answer to a press, and only if this is still on screen.
            var asked by remember { mutableStateOf(false) }
            fun offer(f: Updates.State.Found) = hints.offer(f) { app.scope.launch { updates.fetch(f) }; hints.steps() }
            LaunchedEffect(at) { if (asked && at !is Updates.State.Asking) { asked = false; (at as? Updates.State.Found)?.let(::offer) } }
            Setting(m, "update", when (at) { is Updates.State.Found -> stringResource(R.string.update_to, at.version); is Updates.State.Working -> stringResource(R.string.update_to, at.found.version); is Updates.State.Stopped -> stringResource(R.string.update_to, at.found.version); Updates.State.Latest -> stringResource(R.string.up_to_date); else -> stringResource(R.string.check_updates) },
                stringResource(when (at) { is Updates.State.Found -> R.string.update_note; is Updates.State.Working -> when (at.step) { Updates.Step.LOAD -> R.string.up_load; Updates.Step.CHECK -> R.string.up_check; Updates.Step.INSTALL -> R.string.up_install; else -> R.string.up_wait }; is Updates.State.Stopped -> R.string.up_stopped; Updates.State.Failed -> R.string.update_failed; else -> if (prefs.autoUpdate) R.string.check_note_on else R.string.check_note }),
                when (at) { is Updates.State.Working -> if (at.step == Updates.Step.LOAD && at.size > 0) "${at.done * 100 / at.size} %" else ""; Updates.State.Asking -> "…"; else -> "" }) {
                // Goes on if this screen is left.
                when (at) { is Updates.State.Found -> offer(at); is Updates.State.Working, is Updates.State.Stopped -> hints.steps(); Updates.State.Asking -> Unit; else -> app.scope.launch { updates.check(language) }.also { asked = true } }
            }
            // Android's own setting may have changed while it was open.
            var allowed by remember { mutableStateOf(updates.allowed) }
            LifecycleResumeEffect(Unit) { allowed = updates.allowed; onPauseOrDispose { } }
            val asks = Build.VERSION.SDK_INT < 31
            Setting(m, "auto", stringResource(R.string.auto_update), stringResource(if (asks) R.string.auto_update_tell else R.string.auto_update_note), on = prefs.autoUpdate) { prefs.autoUpdate = !prefs.autoUpdate; Upkeep.settle(app, prefs.autoUpdate) }
            if (prefs.autoUpdate && !asks && !allowed) Setting(m, "allow", stringResource(R.string.auto_allow), stringResource(R.string.auto_allow_desc), "") {
                fun open(i: Intent) = runCatching { app.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
                open(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))) || open(Intent(android.provider.Settings.ACTION_SETTINGS))
            }
            Setting(m, "about", stringResource(R.string.about_text, version ?: "") + FILM_CREDIT, null, "") {}
        },
    )
    val ids = sections.map { it.id }
    val name: @Composable (String) -> String = { id -> sections.find { it.id == id }?.let { stringResource(it.title) }.orEmpty() }
    var looked by remember { mutableStateOf(m.values["here"] as String? ?: ids.first()) }
    // For a child there are fewer sections.
    val here = if (looked in ids) looked else ids.first()
    fun look(id: String) { looked = id; m.values["here"] = id }
    val state = m.list("settings")
    val scope = rememberCoroutineScope()
    val names = remember { HashMap<String, FocusRequester>() }
    val doors = remember { HashMap<String, FocusRequester>() }
    // The ball may have opened this at a section of its own.
    var wanted by remember { mutableStateOf(m.values.remove("go") as String?) }
    LaunchedEffect(wanted) { wanted?.let { delay(90); state.animateScrollToItem(maxOf(0, ids.indexOf(it))) } }
    val away: FocusEnterExitScope.() -> Unit = { if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down) { if (toTabs != null) toTabs() else cancelFocusChange() } }

    val list: @Composable (Modifier) -> Unit = { modifier ->
        Pivoted(.4f) {
            LazyColumn(modifier, state, contentPadding = if (Hand.phone) PaddingValues(start = Side, end = Side, top = 6.dp, bottom = 320.dp) else PaddingValues(start = 18.dp, end = Side, top = 22.dp + TopSpace, bottom = 300.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                items(sections, key = { it.id }) { x ->
                    Column(Modifier.onFocusChanged { if (it.hasFocus && here != x.id) { wanted = null; look(x.id) } }) {
                        Text(stringResource(x.title), Modifier.padding(start = 8.dp, bottom = 9.dp), style = Type.row)
                        Column(Modifier.fillMaxWidth().quiet(20.dp).padding(6.dp).focusRequester(doors.getOrPut(x.id) { FocusRequester() }).focusGroup(), content = x.body)
                    }
                }
            }
        }
    }
    if (Hand.phone) {
        LaunchedEffect(ids) { snapshotFlow { if (state.isScrollInProgress) state.firstVisibleItemIndex else -1 }.collect { at -> ids.getOrNull(at)?.let(::look) } }
        val chip = remember { FocusRequester() }
        Column(Modifier.fillMaxSize()) {
            Text(stringResource(R.string.settings), Modifier.padding(start = Side, top = 14.dp, bottom = 10.dp), style = Type.title)
            Chips(m, ids, here, chip, name, { look(it); wanted = it }, Modifier.padding(bottom = 10.dp))
            list(Modifier.fillMaxSize().fadeTop(state))
        }
        return
    }
    if (toTabs == null) LaunchedEffect(Unit) { if (m.pending == null && m.last == null) names[here]?.eventually { true } }
    Text(stringResource(R.string.settings), Modifier.padding(start = 34.dp, top = 20.dp + TopSpace), style = Type.title)
    Row(Modifier.fillMaxSize().focusRestorer(names.getOrPut(here) { FocusRequester() }).focusGroup()) {
        SideMenu(m, ids, here, names, name, Modifier.focusProperties { onExit = away }, if (toTabs == null) 22.dp else MenuSpace + 10.dp, top = 66.dp, onLook = { if (it != here) { look(it); wanted = it } }, onEnter = { id -> scope.launch { doors.getOrPut(id) { FocusRequester() }.eventually { here == id } } })
        list(Modifier.weight(1f).fillMaxHeight().focusProperties { onExit = away }.focusGroup())
    }
}

/** Android asks for the permission only when the viewer turns this on. */
@Composable
private fun CalendarSetting(m: ScreenMemory) {
    val app = LocalApp.current; val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val title = stringResource(R.string.calendar_title); val off = stringResource(R.string.off); val text = stringResource(R.string.calendar_desc)
    val none = stringResource(R.string.calendar_none); val denied = stringResource(R.string.calendar_denied)
    fun choose() { scope.launch { if (app.diary.calendars().isEmpty()) app.notice.value = none else nav.push(Route.Calendars) } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { if (app.diary.allowed()) choose() else app.notice.value = denied }
    Setting(m, "calendar", title, text, app.diary.on.joinToString(", ") { it.name }.ifEmpty { off }) { if (app.diary.allowed()) choose() else ask.launch(xyz.marclopez.stream.Diary.ASKS) }
}

/** What kind of source a profile is. */
val Login.label get() = when (this) { Login.FREE -> R.string.free; Login.XTREAM -> R.string.xtream; Login.LINK -> R.string.m3u_link; Login.FILE -> R.string.m3u_file; Login.FILES -> R.string.my_files }
val Login.icon get() = when (this) { Login.FREE -> Ph.World; Login.XTREAM -> Ph.Server; Login.LINK -> Ph.Link; Login.FILE -> Ph.File; Login.FILES -> Ph.Folder }

@Composable
internal fun Setting(m: ScreenMemory, key: String, title: String, note: String?, value: String = "", icon: ImageVector? = null, on: Boolean? = null, initial: Boolean = false, onClick: () -> Unit) =
    Focusable(m, key, onClick, initial = initial, scale = 1f, shape = corner(14.dp), ring = false, lift = false) { focused ->
        val soft = if (focused) Color(0xB30B0B0D) else Color(0xB3FFFFFF)
        Row(Modifier.fillMaxWidth().wash(if (focused) Ink.hi else Color(0x00FFFFFF)).padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Box(Modifier.padding(end = 14.dp)) { Sign(icon, null, 22.dp, if (focused) Ink.onHi else Ink.text) }
            Column(Modifier.weight(1f)) {
                Text(title, style = Type.label, color = if (focused) Ink.onHi else Ink.text)
                if (!note.isNullOrEmpty()) Text(note, Modifier.padding(top = 2.dp), style = Type.small, color = soft)
            }
            if (on != null) Toggle(on, focused, stringResource(if (on) R.string.on else R.string.off))
            else if (value.isNotEmpty()) Text(value, Modifier.padding(start = 14.dp).widthIn(max = if (Hand.phone) 150.dp else 300.dp), style = Type.label, color = soft, textAlign = TextAlign.End)
        }
    }

@Composable
private fun Toggle(on: Boolean, focused: Boolean, label: String) {
    val at = animateFloatAsState(if (on) 1f else 0f, Follow, label = "toggle")
    val back = glideState(if (on) Color(0xFF34C759) else if (focused) Color(0x40000000) else Color(0x40FFFFFF))
    val end = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    Box(Modifier.padding(start = 14.dp).size(42.dp, 25.dp).semantics { contentDescription = label }.drawBehind {
        drawRoundRect(back.value, cornerRadius = CornerRadius(size.height / 2))
        val r = size.height / 2 - 2.5.dp.toPx()
        drawCircle(Color.White, r, center.copy(x = center.x + end * (at.value - .5f) * (size.width - size.height)))
    })
}

/** The licence of the scenes on the character's glasses asks for this. Names only, so it is the same in every language. */
private const val FILM_CREDIT = "\nBig Buck Bunny, Sintel, Spring © Blender Foundation, CC BY"
