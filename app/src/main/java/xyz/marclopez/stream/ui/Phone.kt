package xyz.marclopez.stream.ui

import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.net.Uri
import android.media.AudioManager
import android.provider.Settings
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import kotlin.math.roundToInt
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
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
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
import xyz.marclopez.stream.of
import xyz.marclopez.stream.on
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
        touch = fingers(context)
        phone = touch && context.resources.configuration.smallestScreenWidthDp < 600
    }
    /** The same without a screen. Many TV boxes do not say that they are one, so the remote counts too. */
    fun fingers(context: Context): Boolean {
        val c = context.resources.configuration
        fun has(feature: String) = context.packageManager.hasSystemFeature(feature)
        val tv = (context.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            has("android.software.leanback") || has("amazon.hardware.fire_tv") || c.navigation == Configuration.NAVIGATION_DPAD
        return !tv && c.touchscreen == Configuration.TOUCHSCREEN_FINGER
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
/** What the floating menu covers at the bottom of a phone. */
val PhoneBar = 72.dp

@Composable
fun PhoneMain(m: ScreenMemory, profiles: List<Profile>, onExit: () -> Unit) {
    val tabs = LocalProfile.current.tabs
    var tab by remember { mutableStateOf((m.values["tab"] as Tab?)?.takeIf { it in tabs } ?: tabs.first()) }
    @Suppress("UNCHECKED_CAST")
    val memories = remember { m.values.getOrPut("tabs") { Tab.entries.associateWith { ScreenMemory() } } as Map<Tab, ScreenMemory> }
    val typeNow = remember { mutableStateOf(false) }
    fun go(t: Tab) { if (t == Tab.SEARCH) typeNow.value = true; tab = t; m.values["tab"] = t }
    // Its section turned out to be empty.
    if (tab !in tabs) go(tabs.first())
    BackHandler { if (tab != tabs.first()) go(tabs.first()) else onExit() }
    val current = memories.getValue(tab)
    Box(Modifier.fillMaxSize()) {
        if (tab == Tab.SETTINGS || tab == Tab.SEARCH || tab == Tab.LIVE) Backdrop() else GlassGround()
        key(tab) { Appear(Unit, dy = 10.dp, modifier = Modifier.fillMaxSize().imePadding()) {
            when (tab) {
                Tab.HOME -> HomeScreen(current, {}, ::go)
                Tab.FILMS -> BrowseScreen(current, Kind.MOVIE, {}, {})
                Tab.SERIES -> BrowseScreen(current, Kind.SERIES, {}, {})
                Tab.LIVE -> LiveScreen(current) {}
                Tab.SEARCH -> SearchScreen(current, typeNow)
                Tab.SETTINGS -> SettingsScreen(current, profiles, {})
            }
        } }
        // It stays in its place while somebody types: the keyboard covers it and uncovers it again.
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(PhoneBar + 24.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xD9060608)))))
        val ball = LocalHelper.current?.inMenu == true
        Row(Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp).padding(bottom = 8.dp).widthIn(max = 420.dp).fillMaxWidth().height(50.dp), Arrangement.spacedBy(10.dp)) {
          Row(Modifier.weight(1f).fillMaxHeight().pointedAt(MENU, false).glass(25.dp).padding(4.dp)) {
            for (t in tabs) {
                val on = t == tab
                val (icon, name) = when (t) {
                    Tab.HOME -> (if (on) Ph.HomeOn else Ph.Home) to R.string.home; Tab.FILMS -> (if (on) Ph.FilmOn else Ph.Film) to R.string.films; Tab.SERIES -> (if (on) Ph.SeriesOn else Ph.Series) to R.string.series
                    Tab.LIVE -> (if (on) Ph.TvOn else Ph.Tv) to R.string.live; Tab.SEARCH -> (if (on) Ph.SearchOn else Ph.Search) to R.string.search; Tab.SETTINGS -> (if (on) Ph.GearOn else Ph.Gear) to R.string.settings
                }
                Box(Modifier.weight(1f).fillMaxHeight().clip(CircleShape).wash(if (on) Color(0x3DFFFFFF) else Color(0x00FFFFFF)).clickable(remember { MutableInteractionSource() }, null, role = Role.Tab) { go(t) }.semantics { selected = on }, Alignment.Center) {
                    Sign(icon, stringResource(name), 23.dp, if (on) Ink.text else Color(0xB8FFFFFF))
                }
            }
          }
          if (ball) MenuBall(tab, Modifier.size(50.dp))
        }
    }
}

/** The way back, for hands without a remote. Does what the system's own back does. */
@Composable
fun BackArrow(modifier: Modifier = Modifier) {
    val system = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val own = remember { ScreenMemory() }
    Box(modifier) { RoundButton(own, "back", Ph.Back, stringResource(R.string.back)) { system?.onBackPressed() } }
}

/** A screen with the way back above it. */
@Composable
fun Returning(arrow: Boolean, content: @Composable () -> Unit) {
    if (!arrow) return content()
    Column(Modifier.fillMaxSize()) { BackArrow(Modifier.padding(start = Side, top = 10.dp)); Box(Modifier.fillMaxWidth().weight(1f)) { content() } }
}

/** Stands for every category at once. */
const val EVERY = "\u0000all"

/** What a section is called, and the button that chooses one of its categories. */
@Composable
fun SectionHead(m: ScreenMemory, title: String, options: List<Option>, chosen: String, onPick: (String) -> Unit, back: Boolean = false, extras: (@Composable RowScope.() -> Unit)? = null) {
    val nav = LocalNav.current
    val pick: @Composable () -> Unit = {
        Focusable(m, "pick", { nav.push(Route.Choose(title, options, chosen) { onPick(it) }) }, shape = CircleShape, lift = false) {
            Row(Modifier.glass().padding(start = 16.dp, end = 13.dp, top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                Words(options.find { it.key == chosen }?.label.orEmpty(), Modifier.widthIn(max = if (extras == null) 170.dp else 270.dp), Type.label, Ink.text)
                Sign(Ph.Down, null, 15.dp, Ink.soft)
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(start = Side, end = Side, top = 10.dp, bottom = 8.dp), Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            if (back) BackArrow()
            Text(title, Modifier.weight(1f), style = Type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (extras == null) pick() else extras()
        }
        if (extras != null) pick()
    }
}

/** What scrolls away under a heading fades out instead of being cut. */
fun Modifier.fadeTop(at: () -> Int): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val h = 30.dp.toPx()
    val gone = (at() / h).coerceIn(0f, 1f)
    if (gone > 0) drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 1 - gone), Color.Black), 0f, h), size = Size(size.width, h), blendMode = BlendMode.DstIn)
}
fun Modifier.fadeTop(s: LazyListState) = fadeTop { if (s.firstVisibleItemIndex > 0) Int.MAX_VALUE else s.firstVisibleItemScrollOffset }
fun Modifier.fadeTop(s: LazyGridState) = fadeTop { if (s.firstVisibleItemIndex > 0) Int.MAX_VALUE else s.firstVisibleItemScrollOffset }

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
    // What was being watched leads the page, whichever row comes first.
    val lead = rows.sortedBy { it.first != R.string.continue_watching }.firstNotNullOfOrNull { r -> r.second.firstOrNull { it.item.kind != Kind.LIVE } }
    // What was watched last joins at the start, where a list that keeps its place would hide it.
    val newest = rows.first().let { "${it.first}/${it.second.first().key}" }
    LaunchedEffect(newest) { if (m.values.put("newest", newest) != newest) m.row("${rows.first().first}", 7).scrollToItem(0) }
    LazyColumn(Modifier.fillMaxSize(), m.list("phone"), contentPadding = PaddingValues(bottom = PhoneBar)) {
        if (lead != null) item(key = "lead") {
            val detail by loaded(m, "detail/${lead.key}", lead.key) { try { app.repo.detail(p, lead.item) } catch (_: SourceException) { null } }
            Column(Modifier.clickable(remember { MutableInteractionSource() }, null, onClickLabel = stringResource(R.string.details)) { nav.push(Route.Details(lead.item)) }) {
                PhoneArt(detail?.backdrop ?: lead.wide ?: lead.frame ?: lead.item.poster, lead.item.title)
                Column(Modifier.padding(horizontal = Side)) {
                    BigTitle(lead.item.title, 380.dp, largest = 40)
                    Text(meta((detail?.year ?: lead.item.year)?.toString(), detail?.genre, length(detail?.durationSecs ?: 0), lead.item.quality), Modifier.padding(top = 6.dp, bottom = 14.dp), style = Type.label, color = Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Pill(m, "play", stringResource(if (lead.progress != null) R.string.resume else R.string.play), {
                            if (lead.progress != null || lead.item.kind != Kind.MOVIE) scope.start(lead, app, nav, channels, null) else nav.push(Route.Film(lead.item, 0))
                        }, icon = Ph.Play)
                        Pill(m, "more", stringResource(R.string.details), { nav.push(Route.Details(lead.item)) }, icon = Ph.Info)
                    }
                }
            }
        }
        items(rows, key = { it.first }) { (id, list) ->
            val wide = id == R.string.continue_watching || id == R.string.favourite_channels || id == R.string.your_channels
            val name = rowName(id, list)
            CardRow(m, "$id", name, list, { it.key }, all = { nav.push(wholeOf(id, list, name)) }) { d, k -> HomeCard(m, k, d, wide, { scope.start(d, app, nav, (id to list).channels(channels), null) }) }
        }
    }
}

private const val HOUR = 3_600_000L

/** The guide for fingers: each channel with what is on and what follows. The TV's grid moves with arrow keys. */
@Composable
fun TouchGuide(m: ScreenMemory, r: Route.Guide) {
    val category = r.category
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
    val reminders by app.reminders.collectAsState()
    // Once, at the programme of a reminder, below the channel before it.
    LaunchedEffect(Unit) {
        val at = list.indexOfFirst { it.key == r.channel }
        if (at >= 0 && m.values.put("came", true) == null) m.list("guide").scrollToItem(at)
    }
    val set = remember(reminders) { reminders.filter { it.profile == p.own }.mapTo(HashSet()) { it.channel to it.start } }
    val reminded = stringResource(R.string.reminder_told); val ring = rememberRemind(); val plans = rememberPlans(); val taping = rememberTaping()
    LazyColumn(Modifier.fillMaxSize(), m.list("guide"), contentPadding = PaddingValues(top = 14.dp, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "title") { Text(meta(stringResource(R.string.guide), named?.name), Modifier.padding(horizontal = Side), style = Type.title, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        items(list, key = { it.key }) { c ->
            val guide by loaded(m, "guide/${c.key}", version, now / HOUR) { repo.guide(p, c, now, now + 24 * HOUR, whole = true) }
            val ahead = guide.orEmpty().filter { it.stop > now }; val may = mayRecord(c)
            if (c.key == r.channel && r.start > 0 && ahead.isNotEmpty()) LaunchedEffect(Unit) {
                val past = if (c.archiveDays > 0 && p.login == Login.XTREAM) 1 else 0
                val at = ahead.indexOfFirst { it.start == r.start }
                if (at >= 0 && m.values.put("came/row", true) == null) m.list("row/${c.key}").scrollToItem(at + past)
            }
            // One strip per channel: who it is, and what it shows, without a gap between them.
            Row(Modifier.padding(start = Side).fillMaxWidth().height(82.dp).clip(RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp)).background(Ink.raised), verticalAlignment = Alignment.CenterVertically) {
                Column(
                    Modifier.width(88.dp).fillMaxHeight().tap({ nav.push(Route.Station(c, list)) }) { nav.push(Route.Channel(c, list)) }.padding(horizontal = 8.dp),
                    Arrangement.Center, Alignment.CenterHorizontally,
                ) {
                    Logo(c, Modifier.size(54.dp, 36.dp).clip(corner(7.dp)))
                    Text(c.title, Modifier.padding(top = 5.dp), style = Type.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (guide == null) Placeholders(200.dp, 82.dp, 2)
                else if (ahead.isEmpty()) Text(stringResource(R.string.no_guide), Modifier.padding(start = 14.dp), style = Type.small, color = Ink.soft)
                else LazyRow(Modifier.fillMaxSize(), m.list("row/${c.key}"), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                    if (c.archiveDays > 0 && p.login == Login.XTREAM) item(key = "past") {
                        Box(Modifier.width(44.dp).fillMaxHeight().background(Ink.lit).clickable(remember { MutableInteractionSource() }, null) { nav.push(Route.CatchUp(c)) }, Alignment.Center) { Sign(Ph.History, stringResource(R.string.catch_up), 20.dp, Ink.text) }
                    }
                    items(ahead, key = { it.start }) { x ->
                        val on = x.start <= now
                        val bell = c.key to x.start in set
                        val tape = plans.of(p.id, c.key, x) ?: plans.on(p.id, c.key)?.takeIf { on && it.running }
                        Box { Column(
                            (if (on) Modifier else Modifier.pointedAt("${c.key}/${x.start}", true)).width(if (on) 214.dp else 190.dp).fillMaxHeight().background(if (on) Ink.lit else Color(0xFF29292E)).clickable(remember { MutableInteractionSource() }, null) {
                                if (on) nav.push(Route.Channel(c, list))
                                else ring(c, x)
                            }.padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                                Text(clock(x.start) + " – " + clock(x.stop), style = Type.small, color = Ink.soft)
                                if (!on) Sign(if (bell) Ph.BellOn else Ph.Bell, reminded.takeIf { bell }, 16.dp, if (bell) Ink.text else Ink.soft)
                            }
                            Text(x.title, Modifier.weight(1f).padding(top = 4.dp, end = if (may) 30.dp else 0.dp), style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (on) Bar((now - x.start).toFloat() / (x.stop - x.start), Modifier.fillMaxWidth(), 3.dp, Ink.live)
                        }
                            if (may) RecordButton(m, "r/${c.key}/${x.start}", tape != null, Modifier.align(Alignment.BottomEnd).padding(bottom = if (on) 8.dp else 0.dp)) { if (on) taping.press(c) else taping.press(c, x) }
                        }
                    }
                }
            }
        }
    }
}

/** What a finger moving up or down over the video is changing. */
class Level(val sound: Boolean, val value: Float)

/** Up and down on the left half is brightness, on the right half volume. The edges belong to the system. */
fun Modifier.swipes(activity: Activity, onLevel: (Level) -> Unit): Modifier = composed {
    val told by rememberUpdatedState(onLevel)
    val audio = remember { activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    // The screen's own brightness comes back with the end of the video.
    DisposableEffect(Unit) { onDispose { activity.window.attributes = activity.window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE } } }
    pointerInput(Unit) {
        var sound = false; var value = -1f
        val most = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        detectVerticalDragGestures(onDragStart = { at ->
            sound = at.x > size.width / 2
            val edge = 40.dp.toPx()
            value = if (at.y < edge || at.y > size.height - edge) -1f
                else if (sound) audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / most
                else activity.window.attributes.screenBrightness.takeIf { it >= 0 } ?: (Settings.System.getInt(activity.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f)
        }) { change, by ->
            if (value < 0) return@detectVerticalDragGestures
            change.consume()
            value = (value - by / (size.height * .75f)).coerceIn(0f, 1f)
            // Some phones keep the volume to themselves while they are set not to disturb.
            if (sound) try { audio.setStreamVolume(AudioManager.STREAM_MUSIC, (value * most).roundToInt(), 0) } catch (_: SecurityException) { }
            else activity.window.attributes = activity.window.attributes.apply { screenBrightness = value.coerceAtLeast(.01f) }
            told(Level(sound, value))
        }
    }
}

@Composable
fun LevelCard(level: Level, modifier: Modifier) = Row(modifier.glass().padding(horizontal = 18.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    Sign(if (level.sound) Ph.Sound else Ph.Sun, stringResource(if (level.sound) R.string.volume else R.string.brightness), 20.dp, Ink.text)
    Bar(level.value, Modifier.width(130.dp), 5.dp)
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
