package xyz.marclopez.stream.ui

import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onPlaced
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalConfiguration
import xyz.marclopez.stream.StreamApp
import xyz.marclopez.stream.Updates
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.Login
import xyz.marclopez.stream.catalog.ShelfLink
import xyz.marclopez.stream.catalog.Viewer
import xyz.marclopez.stream.source.Kind
import xyz.marclopez.stream.source.SourceException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import android.provider.OpenableColumns
import xyz.marclopez.stream.files.*

/** Screens that show nothing of whoever is watching. */
private val Route.nobodys get() = this == Route.Who || this == Route.Profiles || this is Route.Pin || this is Route.Login || this is Route.Ask || this is Route.File

/** The viewer to open with, if there is anybody to choose between and they are still here. */
fun opensAs(wanted: Long?, viewers: List<Viewer>): Long? = wanted?.takeIf { viewers.size > 1 && viewers.any { v -> v.id == it } }

@Composable
fun Root(app: StreamApp, incoming: MutableState<Uri?>, chosen: MutableState<ShelfLink?>, opened: MutableState<Boolean>, onExit: () -> Unit) {
    val ready by app.opened.collectAsState()
    if (ready == false) return NoRoom(app::open)
    if (ready == null) return Box(Modifier.fillMaxSize().background(Ink.ground))
    val nav = remember { Navigator() }
    val profiles by app.repo.profiles().collectAsState(null)
    val list = profiles ?: return Box(Modifier.fillMaxSize().background(Ink.ground))
    val people by app.repo.viewers.collectAsState(null)
    val viewers = people ?: return Box(Modifier.fillMaxSize().background(Ink.ground))
    val pins by remember { app.locks.state.map { listOf(it != null) } }.collectAsState(null)
    val pin = pins?.single() ?: return Box(Modifier.fillMaxSize().background(Ink.ground))
    /** Whoever is watching is locked, and the PIN was not entered: nothing of theirs is shown. */
    val barred = pin && list.firstOrNull()?.viewer.let { v -> viewers.any { it.id == v && it.locked } && v !in app.inside }
    val bar by rememberUpdatedState(barred)
    var notice by app.notice
    val first = opensAs(app.prefs.openAs, viewers)
    if (nav.stack.isEmpty()) {
        // Something chosen on the TV's home screen belongs to whoever was watching.
        val switch = app.entering && chosen.value == null && !app.prefs.closed && first != null && list.isNotEmpty() && list.first().viewer != first
        if (switch && !(pin && viewers.any { it.id == first && it.locked })) {
            LaunchedEffect(first) { app.watchAs(first!!) }
            return Box(Modifier.fillMaxSize().background(Ink.ground))
        }
        nav.reset(if (list.isEmpty()) Route.Login() else if (app.prefs.closed) Route.Profiles else if (barred || switch || first == null && viewers.size > 1 && chosen.value == null) Route.Who else Route.Main)
        // Who is watching goes on from here, and so does choosing a profile.
        if (nav.top.route == Route.Main || chosen.value != null) app.entering = false
    }

    val badFile = stringResource(R.string.err_bad_data)
    val filesName = stringResource(R.string.m3u_file)
    val addName = stringResource(R.string.add_profile)
    // Not keyed on the file: clearing the key would cancel the import it had just started.
    LaunchedEffect(Unit) {
        snapshotFlow { incoming.value }.filterNotNull().collect { uri ->
            incoming.value = null
            val editing = (nav.top.route as? Route.Login)?.editing?.takeIf { it.login == Login.FILE }
            val (film, full) = withContext(Dispatchers.IO) { val n = displayName(app.contentResolver, uri); isFilm(app.contentResolver.getType(uri), n) to n }
            if (film) { nav.push(Route.File(uri.toString(), filmTitle(full))); return@collect }
            val name = withContext(Dispatchers.IO) { fileName(app, uri) }
            // Any app can send a file, so nothing is added without a yes.
            nav.push(Route.Ask(listOfNotNull(filesName, name).joinToString("\n"), addName, key = name) { app.scope.launch(Dispatchers.Main) { try {
                val stream = withContext(Dispatchers.IO) { app.contentResolver.openInputStream(uri) }
                if (stream == null) { notice = badFile; return@launch }
                val p = app.repo.addFile(editing?.name ?: name ?: filesName, stream, editing)
                nav.reset(Route.Main); if (editing == null) app.askWhose(nav, p)
                app.refresh(p.id, force = true)
            } catch (_: SourceException) { notice = badFile } catch (_: java.io.IOException) { notice = badFile } catch (_: SecurityException) { notice = badFile } } })
        }
    }
    LaunchedEffect(Unit) {
        snapshotFlow { chosen.value }.filterNotNull().collect { link ->
            chosen.value = null
            if (app.prefs.closed) return@collect // choosing a profile comes first
            if (bar) snapshotFlow { nav.top.route }.first { it != Route.Who && it !is Route.Pin }
            val p = app.repo.profiles().first().firstOrNull()?.takeIf { it.id == link.profileId } ?: return@collect
            val item = app.repo.dao.item(p.id, link.kind, link.key)?.takeIf { !app.repo.dao.isAway(p.id, it.kind, it.key) } ?: return@collect
            val route = app.repo.dao.resume(item, p.viewer)
            nav.reset(Route.Main)
            // Back from a reminder's channel leads to where the reminder was set.
            if (link.start > 0) nav.push(Route.Guide(item.categoryId, item.key, link.start))
            nav.push(route)
        }
    }
    // Opened from its icon, not for something in particular.
    LaunchedEffect(Unit) {
        snapshotFlow { opened.value }.collect { now ->
            if (!now) return@collect
            opened.value = false
            if (!app.prefs.startLast || app.prefs.closed) return@collect
            // Whose last channel it is has to be known first.
            snapshotFlow { nav.top.route }.first { it != Route.Who && it !is Route.Pin }
            if (app.prefs.closed || nav.top.route != Route.Main) return@collect
            val p = app.repo.profiles().first().firstOrNull() ?: return@collect
            val item = app.repo.dao.recentChannels(p.own).first().firstNotNullOfOrNull { app.repo.dao.item(p.id, Kind.LIVE, it.key) } ?: return@collect
            val list = app.repo.dao.channels(p.id, item.categoryId)
            if (nav.top.route == Route.Main) nav.push(Route.Channel(item, list))
        }
    }
    val alerts = rememberAlerts(app, nav, list.firstOrNull().takeIf { !barred })
    // Only a TV can be played on, only while this is on screen, and only once a phone is trusted or being added.
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { app.front = true; try { awaitCancellation() } finally { app.front = false } } }
    // A phone answers only while it shares something.
    val shares by app.shares.collectAsState()
    val open = if (Hand.touch) shares && app.nearby.trusted.any { it.sync } else app.nearby.trusted.isNotEmpty() || app.nearby.pairing
    LaunchedEffect(open, owner) {
        if (open) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (!Hand.touch) app.stage = { what, who ->
                val p = if (app.prefs.closed || bar) null else app.repo.profiles().first().firstOrNull()
                val route = p?.let { app.find(it, what) }
                if (route == null) xyz.marclopez.stream.share.Answer.MISSING else app.arrive(nav, alerts, what, who, route)
            }
            app.listen(nav, true)
            try { awaitCancellation() } finally { app.listen(nav, false); app.stage = null }
        }
    }
    // Whoever takes the remote next has to know the PIN again. Turning a phone is not leaving.
    val activity = androidx.activity.compose.LocalActivity.current
    DisposableEffect(owner) {
        var gone = 0L
        val o = androidx.lifecycle.LifecycleEventObserver { _, e ->
            val now = android.os.SystemClock.elapsedRealtime()
            if (e == Lifecycle.Event.ON_STOP && activity?.isChangingConfigurations != true) { if (app.picking > 0 && now - app.picking < 5000) gone = now else app.shut(nav); app.picking = 0 }
            // Choosing a file does not take this long; somebody else may have the remote by now.
            if (e == Lifecycle.Event.ON_START) { if (gone > 0 && now - gone > 3 * 60_000) app.shut(nav); gone = 0 }
        }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
    }
    // Once on opening: what happened on the viewer's other devices meanwhile.
    val syncs = app.nearby.trusted.any { it.sync }
    LaunchedEffect(syncs, shares, app.prefs.shareClosed) { xyz.marclopez.stream.share.Ears.settle(app) }
    LaunchedEffect(syncs && !app.prefs.closed, owner) {
        if (syncs && !app.prefs.closed) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            app.nearby.syncKnown(app.repo.book)
            val done = HashSet<String>()
            if (app.nearby.home()) withTimeoutOrNull(30_000) { app.nearby.look { tvs -> for (tv in tvs) if (done.add(tv.id)) app.scope.launch { app.nearby.sync(tv, app.repo.book) } } }
        }
    }
    LaunchedEffect(notice) { if (notice != null) { delay(6000); notice = null } }

    val profile = list.firstOrNull()
    // Coming back to somebody locked takes the PIN again.
    LaunchedEffect(profile?.viewer) { profile?.let { p -> app.inside = app.inside.filterTo(HashSet()) { it == p.viewer } } }
    LaunchedEffect(barred, app.prefs.closed, nav.top.route) { if (barred && !app.prefs.closed && !nav.top.route.nobodys) nav.reset(Route.Who) }
    LaunchedEffect(profile?.id, app.prefs.closed) { profile?.let { app.refresh(it.id) } }
    // Only when the last profile goes. A first login leaves its screen slightly before the new profile shows up here.
    LaunchedEffect(profile == null) { if (profile == null && nav.stack.none { it.route is Route.Login }) nav.reset(Route.Login()) }

    MaterialTheme(darkColorScheme(background = Ink.ground, surface = Ink.ground, onSurface = Ink.text)) {
        CompositionLocalProvider(LocalNav provides nav, LocalApp provides app, LocalIncoming provides incoming) {
            if (Hand.touch) BellPermission(app, nav, profile)
            val hints = rememberHints(app.prefs, nav, newcomer = list.isEmpty(), ready = profile != null && !app.prefs.closed)
            val helper = remember { Helper(app.prefs, nav, Hand.touch).also { h -> h.onNews = { hints.show(Hint.NEWS) }; h.below = { Look.view == View.DOCK }; if (!hears(app)) h.without = setOf("voice") } }
            val scope = rememberCoroutineScope()
            SideEffect { helper.synced = { syncs }; hints.onMore = { profile?.let { x -> scope.launch { helper.tour(app.repo.dao.has(x, System.currentTimeMillis())) } } } }
            // Whose things it speaks of has changed.
            LaunchedEffect(profile?.own, app.prefs.closed) { helper.drop() }
            // Somebody new is greeted at home, once there is something to show them.
            val refreshing by app.repo.refresh.collectAsState()
            val greet = helper.greets && profile != null && !app.prefs.closed && nav.top.route == Route.Main && refreshing.busy.isEmpty() && helper.now == null
            LaunchedEffect(greet) { if (greet) { delay(900); val h = app.repo.dao.has(profile, System.currentTimeMillis()); if (h.channels || h.films || h.series) { helper.know(h); helper.greet() } } }
            val tip = app.hint
            val tell = tip != null && profile != null && !app.prefs.closed && nav.top.route == Route.Main && hints.now == null && helper.now == null
            LaunchedEffect(tell) { if (tell) { delay(900); val h = app.repo.dao.has(profile, System.currentTimeMillis()); app.hint = null; helper.tell(tip, h) } }
            // A newer version that could not be installed without the viewer.
            val newer = app.prefs.newer?.takeIf { it.tell && !it.told && app.updates.state !is Updates.State.Working }
            val offer = newer != null && profile != null && !app.prefs.closed && nav.top.route == Route.Main && hints.now == null && helper.now == null
            val language = LocalConfiguration.current.locales[0].toLanguageTag()
            LaunchedEffect(offer) { if (offer) {
                delay(1200)
                if (!app.updates.isNew(newer.version)) { app.prefs.newer = null; return@LaunchedEffect }
                val f = app.updates.found(newer.version, language)
                app.prefs.newer = newer.copy(told = true)
                hints.offer(f) { app.scope.launch { app.updates.fetch(f) }; hints.steps() }
            } }
            // One question at a time: after the greeting, and only once there is a picture to miss.
            val art = stringResource(R.string.outside_art); val artText = stringResource(R.string.outside_art_desc); val artYes = stringResource(R.string.art_load)
            val askArt = app.prefs.askArt && app.artHeld && app.prefs.tips == "done" && hints.now == null && helper.now == null && profile != null && !app.prefs.closed && nav.top.route == Route.Main
            LaunchedEffect(askArt) { if (askArt) { delay(600); app.prefs.askArt = false; nav.push(Route.Ask(artText, artYes, title = art) { app.prefs.outsideArt = true }) } }
            val rtl = rtl()
            CompositionLocalProvider(LocalHints provides hints, LocalHelper provides helper) { Box(Modifier.fillMaxSize().background(Ink.ground).onFocusChanged { hints.held = it.hasFocus }.onPreviewKeyEvent { alerts.key(it, rtl) || hints.key(it, rtl) || helper.key(it, rtl) }.then(if (Hand.touch) Modifier.pointerInput(alerts) { awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); alerts.touched() } } } else Modifier)) {
                val entry = nav.top
                Posture(entry.route.video)
                BackHandler { if (nav.stack.size > 1 && (nav.top.route as? Route.Ask)?.leaving != true) nav.pop() else onExit() }
                val closing = stringResource(R.string.close_session); val closed = if (Hand.touch) "" else stringResource(R.string.close_session_desc)
                // Back on the first screen asks, instead of leaving at once.
                val leave = { nav.push(Route.Ask(closed, closing, title = closing, leaving = true) { app.closeSession(); nav.reset(Route.Profiles) }) }
                CompositionLocalProvider(LocalBehind provides remember(profile?.own) { Behind() }) {
                if (!entry.route.video && entry.route != Route.Main && entry.route !is Route.Details) Backdrop()
                if (!entry.route.video) Veil(entry)
                // These two ask for what this depends on, and have to outlive the answer to go on from it.
                key(entry, profile?.own.takeIf { entry.route != Route.Who && entry.route != Route.Profiles }) {
                    val video = entry.route.video
                    Appear(Unit, dx = if (video) 0.dp else 44.dp * nav.direction, modifier = if (Hand.phone && entry.route == Route.Main) Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)) else if (Hand.touch && !video) Modifier.fillMaxSize().safeDrawingPadding() else Modifier.fillMaxSize()) { Returning(Hand.touch && !video && nav.stack.size > 1 && entry.route !is Route.Ask && entry.route !is Route.All && entry.route !is Route.Some && entry.route !is Route.Details) {
                        if (entry.route is Route.Login) LoginScreen(entry.memory, entry.route.editing)
                        else if (entry.route is Route.Profiles) ProfilesScreen(entry.memory, list, viewers.size > 1 || barred)
                        else if (entry.route is Route.Who) WhoScreen(entry.memory, viewers, profile?.viewer, pin, first)
                        else if (entry.route is Route.How) HowScreen()
                        else if (entry.route is Route.Export) ExportScreen()
                        else if (entry.route is Route.Import) ImportScreen()
                        else if (entry.route is Route.ServerHelp) ServerHelpScreen()
                        else if (entry.route is Route.AddPlace) AddPlaceScreen(entry.memory, entry.route.editing)
                        // Also before there is any profile.
                        else if (entry.route is Route.File) CompositionLocalProvider(LocalProfile provides (profile ?: NOBODY)) { LeftToRight { PlayerScreen(entry.route) } }
                        else if (entry.route is Route.Ask) AskScreen(entry.memory, entry.route, onExit)
                        else if (entry.route is Route.Choose) entry.route.let { r -> ChoiceScreen(entry.memory, r.title, r.note, r.options, r.selected, r.picture) { nav.pop(); r.onPick(it) } }
                        else if (profile != null && (!barred || entry.route is Route.Pin)) CompositionLocalProvider(LocalProfile provides profile, LocalKid provides viewers.any { it.id == profile.viewer && it.kids }) { Guarded(entry.route) { Screen(entry, list, leave) } }
                    } }
                }
                HelperCard(helper, hints.held, profile)
                HintCard(hints)
                }
                notice?.let { Toast(it, Modifier.align(Alignment.BottomCenter)) }
                AlertCards(alerts)
            } }
        }
    }
}

/** Shown instead of everything else: without the database there is nothing to show. */
@Composable
private fun NoRoom(retry: () -> Unit) = MaterialTheme(darkColorScheme(background = Ink.ground, surface = Ink.ground, onSurface = Ink.text)) {
    val m = remember { ScreenMemory() }
    Column(Modifier.fillMaxSize().background(Ink.ground).padding(horizontal = Side), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(stringResource(R.string.err_full), Modifier.widthIn(max = 520.dp), style = Type.row, color = Ink.soft, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        Pill(m, "retry", stringResource(R.string.retry), retry, initial = true)
    }
}

/** The name a person would recognise; the address itself often ends in a number. */
private fun fileName(app: StreamApp, uri: Uri): String? {
    val shown = runCatching {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()
    return (shown ?: uri.lastPathSegment?.substringAfterLast('/'))?.removeSuffix(".m3u8")?.removeSuffix(".m3u")?.filterNot { it.isISOControl() }?.take(80)?.ifBlank { null }
}

@Composable
fun Toast(text: String, modifier: Modifier) = Text(
    text, modifier.padding(horizontal = 16.dp).padding(bottom = if (Hand.phone) 96.dp else 78.dp).clip(CircleShape).background(Ink.glass).border(1.dp, Ink.edge, CircleShape).padding(horizontal = 22.dp, vertical = 11.dp), style = Type.label,
)

@Composable
private fun Screen(entry: Entry, profiles: List<xyz.marclopez.stream.catalog.Profile>, onExit: () -> Unit) {
    val m = entry.memoryFor(LocalProfile.current.own)
    val nav = LocalNav.current
    when (val r = entry.route) {
        Route.Main -> if (Hand.phone) PhoneMain(m, profiles, onExit) else Main(m, profiles, onExit)
        is Route.Details -> DetailsScreen(m, r.item)
        is Route.All -> AllScreen(m, r.kind, r.category, r.year)
        is Route.Some -> SomeScreen(m, r)
        is Route.Categories -> CategoriesScreen(m, r.kind)
        Route.Hidden -> HiddenScreen(m)
        Route.Kept -> KeptScreen(m)
        Route.Phones -> PhonesScreen(m)
        Route.Sync -> SyncScreen(m)
        is Route.Lists -> ListsScreen(m, r.item)
        is Route.Naming -> NamingScreen(m, r)
        is Route.ViewerName -> ViewerNameScreen(m, r.editing)
        is Route.WhoIsWho -> WhoIsWhoScreen(m, r)
        is Route.Remind -> RemindScreen(m, r.reminder)
        Route.Calendars -> CalendarsScreen(m)
        is Route.Station -> StationScreen(m, r)
        is Route.Guide -> LeftToRight { GuideScreen(m, r) }
        is Route.CatchUp -> CatchUpScreen(m, r.channel)
        Route.Now -> NowScreen(m)
        is Route.Multi -> LeftToRight { MultiScreen(r.start) }
        is Route.See -> SeeScreen(m, r.viewer, r.fresh)
        is Route.SeeKind -> SeeKindScreen(m, r.viewer, r.profile, r.kind)
        is Route.ForWhom -> ForWhomScreen(m, r.profile, r.fresh)
        Route.Settings -> SettingsScreen(m, profiles)
        Route.Locked -> LockedScreen(m)
        is Route.Pin -> PinScreen(r.make, { nav.pop() }) { nav.pop(); r.then() }
        // Time runs left to right on a player, whatever the language.
        is Route.Film, is Route.Show, is Route.Channel, is Route.Past -> LeftToRight { PlayerScreen(r) }
        is Route.Ask, is Route.Choose, is Route.Login, Route.Profiles, Route.Who, Route.Export, Route.Import, Route.How, Route.ServerHelp, is Route.AddPlace, is Route.File -> Unit
        is Route.Places -> PlacesScreen(m, r.profile)
    }
}

@Composable
private fun AskScreen(m: ScreenMemory, r: Route.Ask, onExit: () -> Unit) {
    val nav = LocalNav.current
    // The question is the heading; what follows from it goes below in smaller letters.
    val end = if (r.title != null) -1 else r.text.indexOfFirst { it in "?？؟\n" }
    val title = r.title ?: if (end < 0) r.text else r.text.substring(0, end + 1).trim()
    val rest = if (r.title != null) r.text else if (end < 0) "" else r.text.substring(end + 1).trim()
    fun marked(s: String) = androidx.compose.ui.text.buildAnnotatedString {
        append(s)
        val at = r.key?.takeIf { it.isNotEmpty() }?.let { s.indexOf(it) } ?: -1
        if (at >= 0) addStyle(androidx.compose.ui.text.SpanStyle(fontWeight = androidx.compose.ui.text.font.FontWeight(700)), at, at + r.key!!.length)
    }
    val plain = androidx.compose.ui.text.font.FontWeight(if (r.title != null) 700 else 400)
    Box(Modifier.fillMaxSize().padding(horizontal = Side), Alignment.Center) {
        Column(Modifier.widthIn(max = 470.dp).fillMaxWidth().glass(28.dp).padding(horizontal = 30.dp, vertical = 28.dp)) {
            Box(Modifier.size(48.dp).clip(CircleShape).background(if (r.danger) Ink.live.copy(alpha = .22f) else Color(0x26FFFFFF)), Alignment.Center) {
                Sign(if (r.danger) Ph.Trash else if (r.leaving) Ph.Leave else if (r.unlocking) Ph.Unlock else if (r.ringing) Ph.BellOn else Ph.Add, null, 25.dp, if (r.danger) Ink.live else Ink.text)
            }
            Text(marked(title), Modifier.padding(top = 18.dp), style = Type.title.copy(fontSize = 23.sp, lineHeight = 29.sp, letterSpacing = Type.title.letterSpacing * .4f, fontWeight = plain))
            if (rest.isNotEmpty()) Text(marked(rest), Modifier.padding(top = 8.dp), style = Type.body.copy(fontSize = 15.sp, lineHeight = 21.sp), color = Color(0xCCFFFFFF))
            if (r.danger) Text(stringResource(R.string.no_undo), Modifier.padding(top = 10.dp), style = Type.label, color = Color(0xFFFF6961))
            androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 24.dp), Arrangement.spacedBy(12.dp), Arrangement.spacedBy(12.dp)) {
                Pill(m, "no", stringResource(R.string.cancel), { nav.pop() }, initial = true)
                if (r.leaving) Pill(m, "exit", stringResource(R.string.close_app), onExit)
                Pill(m, "yes", r.yes, { nav.pop(); r.action() }, danger = r.danger)
            }
        }
    }
}

@Composable
private fun Main(m: ScreenMemory, profiles: List<xyz.marclopez.stream.catalog.Profile>, onExit: () -> Unit) {
    val nav = LocalNav.current
    // Free channels come without films or series, so there is only one place to go.
    val tabs = LocalProfile.current.tabs
    // Another layout starts afresh, at its own home.
    remember(Look.view) { if (m.values.put("view", Look.view) != Look.view && m.values["tabs"] != null) { for (k in listOf("tabs", "tab", "left")) m.values.remove(k); m.pending = null } }
    var tab by remember { mutableStateOf((m.values["tab"] as Tab?)?.takeIf { it in tabs } ?: tabs.first()) }
    val tiles = Look.view == View.TILES && Tab.HOME in tabs
    val bar = !tiles
    val above = Look.view == View.ROWS
    val memories = remember(Look.view) { @Suppress("UNCHECKED_CAST") (m.values.getOrPut("tabs") { Tab.entries.associateWith { ScreenMemory() } } as Map<Tab, ScreenMemory>) }
    val current = memories.getValue(tab)
    // Coming back from another screen: hand the focus request on to the tab that was open.
    remember { if (m.pending != null || m.values["left"] == true) { current.pending = current.last; m.pending = null }; m.values["left"] = true }
    var inTabs by remember { mutableStateOf(false) }
    val content = remember { FocusRequester() }
    val requesters = remember { Tab.entries.associateWith { FocusRequester() } }
    // Pressing the magnifier means wanting to type.
    val typeNow = remember { mutableStateOf(false) }
    var focusIn by remember { mutableStateOf(false) }
    var moved by remember { mutableIntStateOf(0) }
    fun go(t: Tab) { memories.getValue(t).let { it.pending = it.last }; if (t == Tab.SEARCH) typeNow.value = true; tab = t; m.values["tab"] = t; moved++ }
    // Its section turned out to be empty.
    if (tab !in tabs) go(tabs.first())
    // Without a menu to hold it meanwhile, the focus follows once the new section has something to give it to.
    LaunchedEffect(moved) {
        if (moved > 0) repeat(60) { n ->
            withFrameNanos { }; delay(30)
            if (focusIn) return@LaunchedEffect
            if (n > 8) memories.getValue(tab).pending = null
            if (n > 1) runCatching { content.requestFocus() }
        }
    }
    BackHandler {
        when {
            tiles -> if (tab == Tab.HOME) onExit() else go(Tab.HOME)
            Hand.touch -> if (tab == tabs.first()) onExit() else go(tabs.first())
            !inTabs -> runCatching { requesters.getValue(tab).requestFocus() }
            tab != tabs.first() -> { tab = tabs.first(); m.values["tab"] = tab; runCatching { requesters.getValue(tab).requestFocus() } }
            else -> onExit()
        }
    }
    var atTop by remember { mutableStateOf(true) }
    Box(Modifier.fillMaxSize()) {
        // The bar floats over the page, so the usual nearest-neighbour search cannot be trusted between them.
        Box(
            Modifier.fillMaxSize().onFocusChanged { focusIn = it.hasFocus }.focusRequester(content)
                .focusProperties { this.onExit = { if (requestedFocusDirection == FocusDirection.Left || requestedFocusDirection == FocusDirection.Right) cancelFocusChange() else if (tiles) cancelFocusChange() else if (requestedFocusDirection == FocusDirection.Down || requestedFocusDirection == FocusDirection.Up) requesters.getValue(tab).requestFocus() } }
                .focusRestorer().focusGroup(),
        ) {
            val from = remember { intArrayOf(tab.ordinal) }
            val side = remember(tab) { (tab.ordinal - from[0]).coerceIn(-1, 1).also { from[0] = tab.ordinal } }
            if (tab == Tab.SEARCH || tab == Tab.SETTINGS) Backdrop()
            Veil(tab)
            key(tab) { Appear(Unit, dx = 32.dp * side, modifier = Modifier.fillMaxSize()) {
                val report = { top: Boolean -> atTop = top }
                val toTabs = { runCatching { requesters.getValue(tab).requestFocus() }; Unit }
                when (tab) {
                    Tab.HOME -> HomeScreen(current, toTabs, ::go)
                    Tab.FILMS -> BrowseScreen(current, Kind.MOVIE, report, toTabs)
                    Tab.SERIES -> BrowseScreen(current, Kind.SERIES, report, toTabs)
                    Tab.LIVE -> LiveScreen(current, toTabs)
                    Tab.SEARCH -> SearchScreen(current, typeNow)
                    Tab.SETTINGS -> SettingsScreen(current, profiles, toTabs)
                }
            } }
        }
        val shown by animateFloatAsState(if (inTabs || atTop || tab == Tab.HOME || tab == Tab.LIVE || tab == Tab.SEARCH || tab == Tab.SETTINGS) 1f else 0f, tween(180), label = "tabs")
        // Rows pass underneath, so the menu stands on a shade of its own.
        if (bar && (tab == Tab.FILMS || tab == Tab.SERIES || tab == Tab.SEARCH || tab == Tab.SETTINGS || tab == Tab.LIVE && !above)) Box(Modifier.align(if (above) Alignment.TopCenter else Alignment.BottomCenter).fillMaxWidth().height(if (above) 74.dp else 132.dp).graphicsLayer { alpha = shown; if (above) rotationZ = 180f }.background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to Color.Transparent, .6f to Ink.ground.copy(alpha = .55f), 1f to Ink.ground.copy(alpha = .8f))))
        // One highlight slides from name to name.
        val spots = remember { mutableStateMapOf<Any, Rect>() }
        var hot by remember { mutableStateOf<Any?>(null) }
        val helper = LocalHelper.current
        val ball = helper?.inMenu == true
        var onBall by remember { mutableStateOf(false) }
        // It took the focus with it.
        LaunchedEffect(ball) { if (!ball && onBall) { onBall = false; withFrameNanos { }; runCatching { requesters.getValue(tab).requestFocus() } } }
        val spot = spots[if (inTabs && !onBall) hot ?: tab else tab]
        val x = remember(spot != null) { Animatable(spot?.left ?: 0f) }
        val w = remember(spot != null) { Animatable(spot?.width ?: 0f) }
        LaunchedEffect(spot) { if (spot != null) { launch { x.animateTo(spot.left, Follow) }; w.animateTo(spot.width, Follow) } }
        val mark = glideState(if (inTabs && !onBall) Ink.hi else Color(0x33FFFFFF))
        if (bar) Row(
            Modifier.align(if (above) Alignment.TopCenter else Alignment.BottomCenter).padding(top = 13.dp, bottom = 15.dp).height(IntrinsicSize.Min).graphicsLayer { alpha = shown }.onFocusChanged { inTabs = it.hasFocus }
                .onPreviewKeyEvent {
                    val away = it.key == Key.DirectionUp || it.key == Key.DirectionDown
                    if (away && it.type == KeyEventType.KeyDown) runCatching { content.requestFocus() }
                    away
                },
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Row(
            Modifier.pointedAt(MENU, false).glass().padding(4.dp).drawBehind { drawRoundRect(mark.value, Offset(x.value, 0f), Size(w.value, size.height), CornerRadius(size.height / 2)) },
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            val names = mapOf(Tab.HOME to R.string.home, Tab.FILMS to R.string.films, Tab.SERIES to R.string.series, Tab.LIVE to R.string.live, Tab.SEARCH to R.string.search, Tab.SETTINGS to R.string.settings)
            for (t in tabs) TabItem(requesters.getValue(t), t == tab, { spots[t] = it }, { hot = t }, stringResource(names.getValue(t)), if (t == Tab.SEARCH) Ph.Search else if (t == Tab.SETTINGS) Ph.Gear else null, {
                if (tab != t) { tab = t; m.values["tab"] = t; atTop = true }
            }) {
                if (Hand.touch) { atTop = true; go(t); return@TabItem }
                // OK goes straight into the screen, which is usually there already from passing over its name.
                atTop = true
                if (tab != t) go(t) else { if (t == Tab.SEARCH) typeNow.value = true else if (!runCatching { content.requestFocus() }.getOrDefault(false)) moved++ }
            }
          }
          if (ball) MenuBall(tab, Modifier.fillMaxHeight().aspectRatio(1f)) { onBall = it }
        }
    }
}

@Composable
private fun TabItem(requester: FocusRequester, selected: Boolean, onPlace: (Rect) -> Unit, onHot: () -> Unit, text: String?, icon: androidx.compose.ui.graphics.vector.ImageVector?, onSelect: () -> Unit, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    // A short pause, so sweeping across the bar does not build every screen on the way.
    if (focused) LaunchedEffect(Unit) { delay(140); onSelect() }
    val fg = if (focused) Ink.onHi else if (selected) Ink.text else Color(0xB3FFFFFF)
    Box(
        Modifier.focusRequester(requester).onFocusChanged { focused = it.isFocused; if (it.isFocused) onHot() }.onPlaced { onPlace(it.boundsInParent()) }
            .clickable(remember { MutableInteractionSource() }, null, onClick = onClick)
            .padding(horizontal = if (text == null || icon != null) 13.dp else 17.dp, vertical = 7.dp),
    ) {
        if (icon != null) Sign(icon, text, 18.dp, fg) else Words(text!!, style = Type.label, color = fg)
    }
}
