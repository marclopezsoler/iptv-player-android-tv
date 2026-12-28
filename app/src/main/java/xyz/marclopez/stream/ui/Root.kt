package xyz.marclopez.stream.ui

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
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
import xyz.marclopez.stream.StreamApp
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.Login
import xyz.marclopez.stream.catalog.ShelfLink
import xyz.marclopez.stream.source.Kind
import xyz.marclopez.stream.source.SourceException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import android.provider.OpenableColumns

@Composable
fun Root(app: StreamApp, incoming: MutableState<Uri?>, chosen: MutableState<ShelfLink?>, onExit: () -> Unit) {
    val nav = remember { Navigator() }
    val profiles by app.repo.profiles().collectAsState(null)
    val list = profiles ?: return Box(Modifier.fillMaxSize().background(Ink.ground))
    var notice by app.notice
    if (nav.stack.isEmpty()) nav.reset(if (list.isEmpty()) Route.Login() else if (app.prefs.closed) Route.Profiles else Route.Main)

    val badFile = stringResource(R.string.err_bad_data)
    val filesName = stringResource(R.string.m3u_file)
    val addName = stringResource(R.string.add_profile)
    // Not keyed on the file: clearing the key would cancel the import it had just started.
    LaunchedEffect(Unit) {
        snapshotFlow { incoming.value }.filterNotNull().collect { uri ->
            incoming.value = null
            val editing = (nav.top.route as? Route.Login)?.editing?.takeIf { it.login == Login.FILE }
            val name = withContext(Dispatchers.IO) { fileName(app, uri) }
            // Any app can send a file, so nothing is added without a yes.
            nav.push(Route.Ask(listOfNotNull(filesName, name).joinToString("\n"), addName) { app.scope.launch(Dispatchers.Main) { try {
                val stream = withContext(Dispatchers.IO) { app.contentResolver.openInputStream(uri) }
                if (stream == null) { notice = badFile; return@launch }
                val p = app.repo.addFile(editing?.name ?: name ?: filesName, stream, editing)
                nav.reset(Route.Main)
                app.refresh(p.id, force = true)
            } catch (_: SourceException) { notice = badFile } catch (_: java.io.IOException) { notice = badFile } catch (_: SecurityException) { notice = badFile } } })
        }
    }
    LaunchedEffect(Unit) {
        snapshotFlow { chosen.value }.filterNotNull().collect { link ->
            chosen.value = null
            if (app.prefs.closed) return@collect // choosing a profile comes first
            val p = app.repo.profiles().first().firstOrNull()?.takeIf { it.id == link.profileId } ?: return@collect
            val item = app.repo.dao.item(p.id, link.kind, link.key) ?: return@collect
            val route = app.repo.dao.resume(item)
            nav.reset(Route.Main); nav.push(route)
        }
    }
    LaunchedEffect(notice) { if (notice != null) { delay(6000); notice = null } }

    val profile = list.firstOrNull()
    LaunchedEffect(profile?.id, app.prefs.closed) { profile?.let { app.refresh(it.id) } }
    // Only when the last profile goes. A first login leaves its screen slightly before the new profile shows up here.
    LaunchedEffect(profile == null) { if (profile == null && nav.stack.none { it.route is Route.Login }) nav.reset(Route.Login()) }

    MaterialTheme(darkColorScheme(background = Ink.ground, surface = Ink.ground, onSurface = Ink.text)) {
        CompositionLocalProvider(LocalNav provides nav, LocalApp provides app, LocalIncoming provides incoming) {
            val alerts = rememberAlerts(app, nav, profile)
            Box(Modifier.fillMaxSize().background(Ink.ground).onPreviewKeyEvent(alerts::key).then(if (Hand.touch) Modifier.pointerInput(alerts) { awaitPointerEventScope { while (true) { awaitPointerEvent(PointerEventPass.Initial); alerts.touched() } } } else Modifier)) {
                val entry = nav.top
                Posture(entry.route.video)
                BackHandler { if (nav.stack.size > 1) nav.pop() else onExit() }
                CompositionLocalProvider(LocalBehind provides remember(profile?.id) { Behind() }) {
                if (!entry.route.video) Veil(entry)
                key(entry, profile?.id) {
                    val video = entry.route.video
                    Appear(Unit, dx = if (video) 0.dp else 44.dp * nav.direction, modifier = if (Hand.touch && !video) Modifier.fillMaxSize().safeDrawingPadding() else Modifier.fillMaxSize()) {
                        if (entry.route is Route.Login) LoginScreen(entry.memory, entry.route.editing)
                        else if (entry.route is Route.Profiles) ProfilesScreen(entry.memory, list)
                        else if (entry.route is Route.How) HowScreen()
                        else if (entry.route is Route.Ask) AskScreen(entry.memory, entry.route)
                        else if (entry.route is Route.Choose) entry.route.let { r -> ChoiceScreen(entry.memory, r.title, null, r.options, r.selected) { nav.pop(); r.onPick(it) } }
                        else if (profile != null) CompositionLocalProvider(LocalProfile provides profile) { Screen(entry, list, onExit) }
                    }
                } }
                notice?.let { Toast(it, Modifier.align(Alignment.BottomCenter)) }
                AlertCards(alerts)
            }
        }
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
    text, modifier.padding(horizontal = 16.dp).padding(bottom = if (Hand.phone) 96.dp else 40.dp).clip(CircleShape).background(Ink.glass).border(1.dp, Ink.edge, CircleShape).padding(horizontal = 22.dp, vertical = 11.dp), style = Type.label,
)

@Composable
private fun Screen(entry: Entry, profiles: List<xyz.marclopez.stream.catalog.Profile>, onExit: () -> Unit) {
    val m = entry.memoryFor(LocalProfile.current.id)
    val nav = LocalNav.current
    when (val r = entry.route) {
        Route.Main -> if (Hand.phone) PhoneMain(m, profiles, onExit) else Main(m, profiles, onExit)
        is Route.Details -> DetailsScreen(m, r.item)
        is Route.All -> AllScreen(m, r.kind, r.category)
        is Route.Categories -> CategoriesScreen(m, r.kind)
        is Route.Guide -> LeftToRight { GuideScreen(m, r.category) }
        is Route.CatchUp -> CatchUpScreen(m, r.channel)
        Route.Now -> NowScreen(m)
        is Route.Multi -> LeftToRight { MultiScreen(r.start) }
        Route.Settings -> SettingsScreen(m, profiles)
        // Time runs left to right on a player, whatever the language.
        is Route.Film, is Route.Show, is Route.Channel, is Route.Past -> LeftToRight { PlayerScreen(r) }
        is Route.Ask, is Route.Choose, is Route.Login, Route.Profiles, Route.How -> Unit
    }
}

@Composable
private fun AskScreen(m: ScreenMemory, r: Route.Ask) {
    val nav = LocalNav.current
    Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(r.text, Modifier.padding(horizontal = Side).widthIn(max = 560.dp), style = Type.row, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(26.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Pill(m, "no", stringResource(R.string.cancel), { nav.pop() }, initial = true)
            Pill(m, "yes", r.yes, { nav.pop(); r.action() })
        }
    }
}

@Composable
private fun Main(m: ScreenMemory, profiles: List<xyz.marclopez.stream.catalog.Profile>, onExit: () -> Unit) {
    val nav = LocalNav.current
    // Free channels come without films or series, so there is only one place to go.
    val tabs = if (LocalProfile.current.login == Login.FREE) listOf(Tab.LIVE, Tab.SEARCH, Tab.SETTINGS) else Tab.entries
    // Another layout starts afresh, at its own home.
    remember(Look.view) { if (m.values.put("view", Look.view) != Look.view && m.values["tabs"] != null) { for (k in listOf("tabs", "tab", "left")) m.values.remove(k); m.pending = null } }
    var tab by remember { mutableStateOf(m.values["tab"] as Tab? ?: tabs.first()) }
    val tiles = Look.view == View.TILES && tabs.size == Tab.entries.size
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
                    Tab.SETTINGS -> SettingsScreen(current, profiles, tab = true)
                }
            } }
        }
        val shown by animateFloatAsState(if (inTabs || atTop || tab == Tab.HOME || tab == Tab.LIVE || tab == Tab.SEARCH || tab == Tab.SETTINGS) 1f else 0f, tween(180), label = "tabs")
        // Rows pass underneath, so the menu stands on a shade of its own.
        if (bar && (tab == Tab.FILMS || tab == Tab.SERIES || tab == Tab.SEARCH || tab == Tab.SETTINGS || tab == Tab.LIVE && !above)) Box(Modifier.align(if (above) Alignment.TopCenter else Alignment.BottomCenter).fillMaxWidth().height(if (above) 74.dp else 132.dp).graphicsLayer { alpha = shown; if (above) rotationZ = 180f }.background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to Color.Transparent, .55f to Ink.ground.copy(alpha = .93f), 1f to Ink.ground)))
        // One highlight slides from name to name.
        val spots = remember { mutableStateMapOf<Any, Rect>() }
        var hot by remember { mutableStateOf<Any?>(null) }
        val spot = spots[if (inTabs) hot ?: tab else tab]
        val x = remember(spot != null) { Animatable(spot?.left ?: 0f) }
        val w = remember(spot != null) { Animatable(spot?.width ?: 0f) }
        LaunchedEffect(spot) { if (spot != null) { launch { x.animateTo(spot.left, Follow) }; w.animateTo(spot.width, Follow) } }
        val mark = glideState(if (inTabs) Ink.hi else Color(0x33FFFFFF))
        if (bar) Row(
            Modifier.align(if (above) Alignment.TopCenter else Alignment.BottomCenter).padding(top = 15.dp, bottom = 15.dp).graphicsLayer { alpha = shown }.onFocusChanged { inTabs = it.hasFocus }
                .drawBehind { drawRoundRect(mark.value, Offset(x.value, 0f), Size(w.value, size.height), CornerRadius(size.height / 2)) }
                .onPreviewKeyEvent {
                    val away = it.key == Key.DirectionUp || it.key == Key.DirectionDown
                    if (away && it.type == KeyEventType.KeyDown) runCatching { content.requestFocus() }
                    away
                },
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val names = mapOf(Tab.HOME to R.string.home, Tab.FILMS to R.string.films, Tab.SERIES to R.string.series, Tab.LIVE to R.string.live, Tab.SEARCH to R.string.search, Tab.SETTINGS to R.string.settings)
            for (t in tabs) TabItem(requesters.getValue(t), t == tab, { spots[t] = it }, { hot = t }, stringResource(names.getValue(t)), if (t == Tab.SEARCH) Icons.Rounded.Search else if (t == Tab.SETTINGS) Icons.Rounded.Settings else null, {
                if (tab != t) { tab = t; m.values["tab"] = t; atTop = true }
            }) {
                if (Hand.touch) { atTop = true; go(t); return@TabItem }
                runCatching { requesters.getValue(t).requestFocus() }
                if (t == Tab.SEARCH) { tab = t; m.values["tab"] = t; typeNow.value = true }
                if (t == Tab.SETTINGS) go(t)
            }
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
