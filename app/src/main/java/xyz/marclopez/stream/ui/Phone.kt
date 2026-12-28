package xyz.marclopez.stream.ui

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.source.Kind
import xyz.marclopez.stream.source.SourceException
import kotlinx.coroutines.launch

/** What the viewer holds: a remote control, or the screen itself. Anything with a remote keeps the TV's interface. */
object Hand {
    /** Used with fingers: a phone or a tablet. */
    var touch by mutableStateOf(false); private set
    /** Too narrow for the TV's layouts, so it has its own, upright. */
    var phone by mutableStateOf(false); private set

    fun read(context: Context) {
        val c = context.resources.configuration
        fun has(feature: String) = context.packageManager.hasSystemFeature(feature)
        val tv = (context.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            has("android.software.leanback") || has("amazon.hardware.fire_tv") || c.navigation == Configuration.NAVIGATION_DPAD
        touch = !tv && c.touchscreen == Configuration.TOUCHSCREEN_FINGER
        phone = touch && c.smallestScreenWidthDp < 600
    }
}

/** A playlist file chosen on a phone goes the same way as one sent by another app. */
val LocalIncoming = staticCompositionLocalOf<MutableState<Uri?>> { error("incoming") }

/** A phone is upright until something plays; the bars of the system leave while it does. */
@Composable
fun Posture(video: Boolean) {
    val activity = LocalActivity.current ?: return
    val touch = Hand.touch; val phone = Hand.phone
    LaunchedEffect(video, touch, phone) { if (touch) hold(activity, video, phone) }
}

private fun hold(activity: Activity, video: Boolean, phone: Boolean) {
    activity.requestedOrientation = if (phone && !video) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    val window = activity.window
    @Suppress("DEPRECATION") run {
        window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        window.statusBarColor = android.graphics.Color.TRANSPARENT; window.navigationBarColor = android.graphics.Color.TRANSPARENT
    }
    window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
    WindowCompat.setDecorFitsSystemWindows(window, false)
    WindowInsetsControllerCompat(window, window.decorView).apply {
        isAppearanceLightStatusBars = false; isAppearanceLightNavigationBars = false
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (video) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
    }
}

/** A heading beside what it belongs to, or above it where there is no room. */
@Composable
fun Beside(head: @Composable () -> Unit, content: @Composable (Modifier) -> Unit) {
    if (Hand.phone) Column(Modifier.fillMaxSize().padding(horizontal = 6.dp)) { Box(Modifier.padding(horizontal = 10.dp)) { head() }; content(Modifier.weight(1f)) }
    else Row(Modifier.fillMaxSize().padding(horizontal = Side)) { head(); content(Modifier.weight(1f)) }
}

/** The sections, with the menu within reach of a thumb. */
@Composable
fun PhoneMain(m: ScreenMemory, profiles: List<Profile>, onExit: () -> Unit) {
    val tabs = if (LocalProfile.current.login == Login.FREE) listOf(Tab.LIVE, Tab.SEARCH, Tab.SETTINGS) else Tab.entries
    var tab by remember { mutableStateOf((m.values["tab"] as Tab?)?.takeIf { it in tabs } ?: tabs.first()) }
    @Suppress("UNCHECKED_CAST")
    val memories = remember { m.values.getOrPut("tabs") { Tab.entries.associateWith { ScreenMemory() } } as Map<Tab, ScreenMemory> }
    val typeNow = remember { mutableStateOf(false) }
    fun go(t: Tab) { if (t == Tab.SEARCH) typeNow.value = true; tab = t; m.values["tab"] = t }
    BackHandler { if (tab != tabs.first()) go(tabs.first()) else onExit() }
    val current = memories.getValue(tab)
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            key(tab) { Appear(Unit, dy = 10.dp, modifier = Modifier.fillMaxSize()) {
                when (tab) {
                    Tab.HOME -> HomeScreen(current, {}, ::go)
                    Tab.FILMS -> BrowseScreen(current, Kind.MOVIE, {}, {})
                    Tab.SERIES -> BrowseScreen(current, Kind.SERIES, {}, {})
                    Tab.LIVE -> LiveScreen(current) {}
                    Tab.SEARCH -> SearchScreen(current, typeNow)
                    Tab.SETTINGS -> SettingsScreen(current, profiles, tab = true)
                }
            } }
        }
        if (WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) == 0) Row(Modifier.fillMaxWidth().background(Ink.ground).padding(top = 6.dp, bottom = 4.dp)) {
            for (t in tabs) {
                val (icon, name) = when (t) {
                    Tab.HOME -> Icons.Rounded.Home to R.string.home; Tab.FILMS -> Icons.Rounded.Movie to R.string.films; Tab.SERIES -> Icons.Rounded.VideoLibrary to R.string.series
                    Tab.LIVE -> Icons.Rounded.LiveTv to R.string.live; Tab.SEARCH -> Icons.Rounded.Search to R.string.search; Tab.SETTINGS -> Icons.Rounded.Settings to R.string.settings
                }
                val color = if (t == tab) Ink.text else Ink.soft
                Column(Modifier.weight(1f).clickable(remember { MutableInteractionSource() }, null) { go(t) }.padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Sign(icon, null, 24.dp, color)
                    Text(stringResource(name), Modifier.padding(top = 3.dp, start = 2.dp, end = 2.dp), style = Type.small, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Artwork that runs into the page below it. */
@Composable
fun PhoneArt(url: Any?, title: String) = Box(Modifier.fillMaxWidth().aspectRatio(4f / 3)) {
    Picture(url, title, Modifier.fillMaxSize(), plain = false, high = true)
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.45f to Color.Transparent, 1f to Ink.ground)))
}

/** Everything under one thumb: what to go on with, then each row below the other. */
@Composable
fun PhoneHome(m: ScreenMemory, rows: List<Pair<Int, List<DockItem>>>, channels: List<Item>) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val p = LocalProfile.current
    val scope = rememberCoroutineScope()
    val lead = rows.firstNotNullOfOrNull { r -> r.second.firstOrNull { it.item.kind != Kind.LIVE } }
    // What was watched last joins at the start, where a list that keeps its place would hide it.
    val newest = rows.first().let { "${it.first}/${it.second.first().key}" }
    LaunchedEffect(newest) { if (m.values.put("newest", newest) != newest) m.row("${rows.first().first}", 7).scrollToItem(0) }
    LazyColumn(Modifier.fillMaxSize(), m.list("phone"), contentPadding = PaddingValues(bottom = 20.dp)) {
        if (lead != null) item(key = "lead") {
            val detail by loaded(m, "detail/${lead.key}", lead.key) { try { app.repo.detail(p, lead.item) } catch (_: SourceException) { null } }
            Column {
                PhoneArt(detail?.backdrop ?: lead.wide ?: lead.frame ?: lead.item.poster, lead.item.title)
                Column(Modifier.padding(horizontal = Side)) {
                    BigTitle(lead.item.title, 380.dp, largest = 40)
                    Text(meta((detail?.year ?: lead.item.year)?.toString(), detail?.genre, length(detail?.durationSecs ?: 0), lead.item.quality), Modifier.padding(top = 6.dp, bottom = 14.dp), style = Type.label, color = Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Pill(m, "play", stringResource(if (lead.progress != null) R.string.resume else R.string.play), {
                            if (lead.progress != null || lead.item.kind != Kind.MOVIE) scope.start(lead, app, nav, channels, null) else nav.push(Route.Film(lead.item, 0))
                        }, icon = Icons.Rounded.PlayArrow)
                        Pill(m, "more", stringResource(R.string.details), { nav.push(Route.Details(lead.item)) }, icon = Icons.Rounded.Info)
                    }
                }
            }
        }
        items(rows, key = { it.first }) { (id, list) ->
            val wide = id == R.string.continue_watching || id == R.string.favourite_channels
            CardRow(m, "$id", stringResource(id), list, { it.key }) { d, k -> HomeCard(m, k, d, wide, { scope.start(d, app, nav, channels, null) }) }
        }
    }
}

private const val HOUR = 3_600_000L

/** The guide for fingers: each channel with what is on and what follows. The TV's grid moves with arrow keys. */
@Composable
fun TouchGuide(m: ScreenMemory, category: String?) {
    val app = LocalApp.current
    val repo = app.repo
    val nav = LocalNav.current
    val p = LocalProfile.current
    val now = minuteClock()
    val channels by loaded(m, "channels") { repo.guideChannels(p.id, category, now) }
    val list = channels ?: return Loader()
    if (list.isEmpty()) return Message(stringResource(R.string.empty_section))
    val named by loaded(m, "name") { repo.dao.categoriesOnce(p.id, Kind.LIVE).find { it.remoteId == category } }
    val version by repo.guideVersion.collectAsState()
    // Playlist guides arrive in one download, so a newly opened category may need it now.
    LaunchedEffect(Unit) { if (p.login != Login.XTREAM && list.take(20).all { repo.guide(p, it, now, now + HOUR / 2).isEmpty() }) repo.refreshGuide(p.id, force = true) }
    val set = remember(app.prefs.reminders) { app.prefs.reminders.filter { it.profile == p.id }.mapTo(HashSet()) { it.channel to it.start } }
    val reminded = stringResource(R.string.reminder_set); val forgotten = stringResource(R.string.reminder_off)
    LazyColumn(Modifier.fillMaxSize(), m.list("guide"), contentPadding = PaddingValues(top = 14.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        item(key = "title") { Text(meta(stringResource(R.string.guide), named?.name), Modifier.padding(horizontal = Side), style = Type.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        items(list, key = { it.key }) { c ->
            val guide by loaded(m, "guide/${c.key}", version, now / HOUR) { repo.guide(p, c, now, now + 24 * HOUR, whole = true) }
            val ahead = guide.orEmpty().filter { it.stop > now }
            Column {
                Row(Modifier.fillMaxWidth().padding(horizontal = Side), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).clickable(remember { MutableInteractionSource() }, null) { nav.push(Route.Channel(c, list)) }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Logo(c, Modifier.size(56.dp, 40.dp).clip(corner(7.dp)))
                        Text(c.title, style = Type.row, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (c.archiveDays > 0 && p.login == Login.XTREAM) RoundButton(m, "past/${c.key}", Icons.Rounded.History, stringResource(R.string.catch_up)) { nav.push(Route.CatchUp(c)) }
                }
                if (guide == null) Placeholders(210.dp, 76.dp, 3, Modifier.padding(start = Side, top = 9.dp))
                else if (ahead.isEmpty()) Text(stringResource(R.string.no_guide), Modifier.padding(start = Side, top = 9.dp), style = Type.small, color = Ink.soft)
                else LazyRow(Modifier.padding(top = 9.dp), m.list("row/${c.key}"), contentPadding = PaddingValues(horizontal = Side), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(ahead, key = { it.start }) { x ->
                        val on = x.start <= now
                        Focusable(m, "${c.key}/${x.start}", {
                            if (on) nav.push(Route.Channel(c, list))
                            else app.notice.value = if (app.prefs.remind(Reminder(p.id, c.key, c.title, x.title, x.start))) reminded else forgotten
                        }) {
                            Column(Modifier.size(210.dp, 76.dp).background(if (on) Ink.lit else Ink.raised).padding(horizontal = 12.dp, vertical = 9.dp)) {
                                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                                    Text(clock(x.start) + " – " + clock(x.stop), style = Type.small, color = Ink.soft)
                                    if (!on) Sign(if (c.key to x.start in set) Icons.Rounded.NotificationsActive else Icons.Rounded.NotificationsNone, stringResource(R.string.reminder_set).takeIf { c.key to x.start in set }, 16.dp, if (c.key to x.start in set) Ink.text else Ink.soft)
                                }
                                Text(x.title, Modifier.weight(1f).padding(top = 4.dp), style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (on) Bar((now - x.start).toFloat() / (x.stop - x.start), Modifier.fillMaxWidth(), 3.dp, Ink.live)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A tap shows or hides the controls; two on one half of the picture go back or forward. */
fun Modifier.taps(onTap: () -> Unit, onTwice: (Int) -> Unit): Modifier = composed {
    val tap by rememberUpdatedState(onTap); val twice by rememberUpdatedState(onTwice)
    pointerInput(Unit) { detectTapGestures(onDoubleTap = { twice(if (it.x < size.width / 2) -1 else 1) }) { tap() } }
}

/** The bar of a film, which a finger can take hold of. */
@Composable
fun SeekBar(fraction: Float, onSeek: (Float) -> Unit) {
    val seek by rememberUpdatedState(onSeek)
    if (!Hand.touch) return Bar(fraction, Modifier.fillMaxWidth(), 6.dp)
    fun part(x: Float, width: Int) = (x / width).coerceIn(0f, 1f)
    Box(
        Modifier.fillMaxWidth().height(32.dp)
            .pointerInput(Unit) { detectTapGestures { seek(part(it.x, size.width)) } }
            .pointerInput(Unit) { detectHorizontalDragGestures { change, _ -> change.consume(); seek(part(change.position.x, size.width)) } },
        Alignment.Center,
    ) { Bar(fraction, Modifier.fillMaxWidth(), 6.dp) }
}

/** One arrow of a pair that moves a line of a list. */
@Composable
fun Mover(icon: ImageVector, onClick: () -> Unit) = Box(Modifier.size(44.dp).clickable(remember { MutableInteractionSource() }, null, onClick = onClick), Alignment.Center) { Sign(icon, null, 24.dp, Ink.text) }
