package xyz.marclopez.stream.ui

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalUriHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.ui.draw.clip
import android.animation.ValueAnimator
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.widget.ImageView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.Image
import xyz.marclopez.stream.ownName
import androidx.compose.ui.platform.LocalConfiguration
import androidx.activity.compose.LocalActivity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.Login
import xyz.marclopez.stream.catalog.Profile
import xyz.marclopez.stream.catalog.Viewer
import xyz.marclopez.stream.source.*
import kotlinx.coroutines.launch

@Composable
fun LoginScreen(m: ScreenMemory, editing: Profile?) {
    var way by remember { mutableStateOf(editing?.login) }
    var xtream by remember { mutableStateOf<ServerUrl?>(null) }
    if (way != null && editing == null) BackHandler { way = null; xtream = null }
    // Pushed over another screen the arrow is there already.
    Returning(Hand.touch && way != null && editing == null && LocalNav.current.stack.size == 1) { when (way) {
        null -> Choose { way = it }
        Login.FILE -> Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            Text(stringResource(R.string.m3u_file), style = Type.title)
            Spacer(Modifier.height(14.dp))
            Text(stringResource(R.string.m3u_file_help), Modifier.padding(horizontal = Side).widthIn(max = 520.dp), style = Type.row, color = Ink.soft)
            if (Hand.touch) {
                val incoming = LocalIncoming.current
                val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) incoming.value = it }
                Spacer(Modifier.height(22.dp))
                Pill(m, "pick", stringResource(R.string.m3u_file), { pick.launch(arrayOf("*/*")) }, icon = Ph.Folder)
            }
        }
        Login.FREE -> {
            val app = LocalApp.current
            val nav = LocalNav.current
            val scope = rememberCoroutineScope()
            val options = remember { countryOptions(FreeSource.COUNTRIES) }
            CountryScreen(m, stringResource(R.string.free_pick), stringResource(R.string.free_note, FreeSource.CREDIT), options, editing?.base) { code ->
                scope.launch {
                    val p = app.repo.addFree(code, countryName(code), editing)
                    nav.reset(Route.Main); if (editing == null) app.askWhose(nav, p)
                    app.refresh(p.id, force = true)
                }
            }
        }
        else -> key(way, xtream) { Form(m, way!!, editing, xtream) { way = Login.XTREAM; xtream = it } }
    } }
}

/** The first screen. */
@Composable
private fun Choose(onPick: (Login) -> Unit) {
    val m = remember { ScreenMemory() }
    val nav = LocalNav.current
    Host({
            Text(stringResource(R.string.welcome), style = Type.display(if (Hand.phone) 38 else 46))
            // A TV has just enough height for all of it, down to the last line.
            Text(stringResource(R.string.choose_login), Modifier.padding(top = 4.dp, bottom = if (Hand.phone) 20.dp else 10.dp), style = Type.row, color = Ink.soft)
            Way(m, "free", Ph.World, R.string.free, R.string.free_desc, true) { onPick(Login.FREE) }
            Way(m, "x", Ph.Server, R.string.xtream, R.string.xtream_desc) { onPick(Login.XTREAM) }
            Way(m, "l", Ph.Link, R.string.m3u_link, R.string.m3u_link_desc) { onPick(Login.LINK) }
            Way(m, "f", Ph.File, R.string.m3u_file, if (Hand.touch) null else R.string.m3u_file_desc) { onPick(Login.FILE) }
            val app = LocalApp.current
            Way(m, "files", Ph.Folder, R.string.my_files, R.string.my_files_desc) { app.ifOpen(nav) { nav.push(Route.AddPlace()) } }
            Way(m, "move", Ph.Swap, R.string.move_in, if (Hand.touch) R.string.move_in_desc else null) { app.ifOpen(nav) { nav.push(Route.Import) } }
            Way(m, "how", Ph.Qr, R.string.how, null, onClick = rememberHow())
            Way(m, "language", Ph.Language, null, null, onClick = rememberLanguageChoice())
            Text(stringResource(R.string.only_player), Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp), style = Type.small, color = Ink.soft)
    }, Modifier.padding(start = Side, end = if (Hand.phone) Side else 40.dp), Arrangement.Center)
}

/** The character beside what it presents, or on a phone below it. */
@Composable
private fun Host(content: @Composable ColumnScope.() -> Unit, inside: Modifier, arrangement: Arrangement.Vertical) {
    if (Hand.phone) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Column(inside.fillMaxWidth().padding(top = 26.dp), content = content)
        Box(Modifier.fillMaxWidth().height(250.dp), Alignment.Center) { Character(Modifier.requiredSize(400.dp).graphicsLayer { scaleX = .58f; scaleY = .58f }) }
    } else Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1.15f).fillMaxHeight().then(inside), arrangement, content = content)
        Box(Modifier.weight(1f).fillMaxHeight(), Alignment.BottomCenter) { Character(Modifier.requiredSize(400.dp).offset(y = 34.dp)) }
    }
}

/** A TV shows a code to scan. A phone opens the website in its browser, only when this is pressed. */
@Composable
fun rememberHow(): () -> Unit {
    val nav = LocalNav.current
    val browser = LocalUriHandler.current
    return { if (Hand.touch) runCatching { browser.openUri("https://$SITE") } else nav.push(Route.How) }
}

/** Where the website is. The app only shows it; nothing here connects to it. */
const val SITE = "stream.marclopez.xyz"

/** Leads to the website, large enough to scan from the sofa. */
@Composable
fun HowScreen() = Row(Modifier.fillMaxSize().padding(horizontal = Side), Arrangement.spacedBy(56.dp), Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Text(stringResource(R.string.how), style = Type.display(46))
        Text(stringResource(R.string.how_scan), Modifier.padding(top = 10.dp, bottom = 22.dp), style = Type.row, color = Ink.soft)
        Text(SITE, style = Type.title)
    }
    Image(painterResource(R.drawable.qr), SITE, Modifier.size(400.dp).clip(corner(18.dp)))
}

/** Shown when Stream opens on a device with several viewers. */
@Composable
fun WhoScreen(m: ScreenMemory, viewers: List<Viewer>, now: Long?, pin: Boolean, first: Long?) {
    val app = LocalApp.current
    val nav = LocalNav.current
    // Outlives the screen for the PIN.
    @Suppress("UNCHECKED_CAST")
    var picked by remember { m.values.getOrPut("picked") { mutableStateOf<Long?>(null) } as MutableState<Long?> }
    // Going on earlier would show what belongs to the one before.
    LaunchedEffect(picked, now) { if (picked != null && picked == now) nav.reset(Route.Main) }
    fun pick(v: Viewer) {
        val go = { picked = v.id; app.watchAs(v.id) }
        if (v.locked) app.ifOpen(nav, go) else go()
    }
    // Whoever this device opens with is chosen by itself, once: going back from their PIN leaves the choice.
    LaunchedEffect(Unit) {
        val v = viewers.find { it.id == first }?.takeIf { app.entering || it.id == now }
        app.entering = false
        if (v != null && m.values.put("asked", true) == null) pick(v)
    }
    Host({
            Text(stringResource(R.string.who), Modifier.padding(bottom = 20.dp), style = Type.display(46))
            for (v in viewers) Line(m, "v${v.id}", Ph.User, called(v.name), if (v.kids) stringResource(R.string.kids) else stringResource(R.string.locked).takeIf { pin && v.locked }, v.id == now) { pick(v) }
    }, if (Hand.phone) Modifier.padding(horizontal = Side) else Modifier.verticalScroll(rememberScrollState()).padding(start = Side, end = 40.dp, top = 60.dp, bottom = 60.dp), Arrangement.Top)
}

/** Shown while the session is closed. Nothing connects until one is chosen. [several]: then it is asked who is watching. */
@Composable
fun ProfilesScreen(m: ScreenMemory, profiles: List<Profile>, several: Boolean) {
    val app = LocalApp.current
    val nav = LocalNav.current
    var picked by remember { mutableStateOf<Long?>(null) }
    // The chosen one is current once it is first in the list; opening earlier would connect to the previous one.
    LaunchedEffect(picked, profiles.firstOrNull()?.id) {
        if (picked != null && picked == profiles.firstOrNull()?.id) { app.prefs.closed = false; nav.reset(if (several) Route.Who else Route.Main) }
    }
    Host({
            Text(stringResource(R.string.profiles), Modifier.padding(bottom = 20.dp), style = Type.display(46))
            for ((i, x) in profiles.withIndex()) {
                Line(m, "p${x.id}", x.login.icon, if (x.login == Login.FREE) countryName(x.base) else x.name, stringResource(x.login.label), i == 0) {
                    picked = x.id
                    app.scope.launch { app.repo.dao.touch(x.id, System.currentTimeMillis()) }
                }
            }
            Line(m, "add", Ph.Add, stringResource(R.string.add_profile), null) { nav.push(Route.Login()) }
    }, if (Hand.phone) Modifier.padding(horizontal = Side) else Modifier.verticalScroll(rememberScrollState()).padding(start = Side, end = 40.dp, top = 60.dp, bottom = 60.dp), Arrangement.Top)
}

/** The ball, with a film playing on its glasses. The film stays off when the TV has animations turned off. */
@Composable
private fun Character(modifier: Modifier) = Box(modifier) {
    Image(painterResource(R.drawable.ball), null, Modifier.fillMaxSize())
    if (ValueAnimator.areAnimatorsEnabled()) {
        val resources = LocalContext.current.resources
        val film by produceState<AnimatedImageDrawable?>(null) {
            value = withContext(Dispatchers.IO) { runCatching { ImageDecoder.decodeDrawable(ImageDecoder.createSource(resources, R.drawable.lens)) as? AnimatedImageDrawable }.getOrNull() }
        }
        film?.let { f ->
            DisposableEffect(f) { f.start(); onDispose { f.stop() } }
            // Where the lenses are in the picture of the ball
            AndroidView({ ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_XY; isFocusable = false; setImageDrawable(f) } }, Modifier.offset(45.1.dp, 120.8.dp).size(309.9.dp, 98.4.dp))
        }
    }
}

/** One way in. Without a [title], the choice of language. */
@Composable
private fun Way(m: ScreenMemory, key: String, icon: ImageVector, title: Int?, text: Int?, initial: Boolean = false, onClick: () -> Unit) =
    Line(m, key, icon, if (title == null) ownName(LocalConfiguration.current.locales[0].toLanguageTag()) else stringResource(title), text?.let { stringResource(it) }, initial, onClick)

@Composable
internal fun Line(m: ScreenMemory, key: String, icon: ImageVector, title: String, text: String?, initial: Boolean = false, onClick: () -> Unit) =
    Focusable(m, key, onClick, initial = initial, scale = 1.02f, shape = corner(14.dp), ring = false) { focused ->
        val fg = if (focused) Ink.onHi else Ink.text
        Row(Modifier.fillMaxWidth().background(if (focused) Ink.hi else Color.Transparent).padding(horizontal = 14.dp, vertical = 9.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(24.dp), tint = fg)
            Column {
                Text(title, style = Type.row, color = fg)
                if (text != null) Text(text, style = Type.small, color = fg)
            }
        }
    }

@Composable
private fun Form(m: ScreenMemory, way: Login, editing: Profile?, prefill: ServerUrl?, onXtream: (ServerUrl) -> Unit) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val old = remember { editing?.let { runCatching { app.repo.credentials(it) }.getOrNull() } }
    var name by remember { mutableStateOf(editing?.name ?: "") }
    var server by remember { mutableStateOf(editing?.base?.takeIf { way == Login.XTREAM } ?: prefill?.base ?: "") }
    var user by remember { mutableStateOf(old?.username ?: prefill?.username ?: "") }
    var pass by remember { mutableStateOf(old?.password ?: prefill?.password ?: "") }
    var link by remember { mutableStateOf(old?.playlistUrl ?: "") }
    var guide by remember { mutableStateOf(old?.guideUrl ?: "") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Problem?>(null) }
    var offer by remember { mutableStateOf(false) }

    Unseen()

    fun connect() {
        if (busy) return
        busy = true; problem = null
        scope.launch {
            try {
                val p = if (way == Login.XTREAM) app.repo.addXtream(name, server, user, pass, editing) else app.repo.addLink(name, link, guide, editing)
                nav.reset(Route.Main); if (editing == null) app.askWhose(nav, p)
                app.refresh(p.id, force = true)
            } catch (e: SourceException) { problem = e.problem } finally { busy = false }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = if (Hand.phone) 14.dp else 34.dp, bottom = if (Hand.touch) 40.dp else 220.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(if (Hand.phone) Modifier.fillMaxWidth().padding(horizontal = Side) else Modifier.width(500.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(if (way == Login.XTREAM) R.string.xtream else R.string.m3u_link), style = Type.title)
            if (way == Login.XTREAM) {
                Field(m, "server", stringResource(R.string.server), server, { v ->
                    // A whole pasted link fills in the other boxes too.
                    val parsed = if (v.contains("username=")) ServerUrl.parse(v) else null
                    if (parsed?.username != null) { server = parsed.base; user = parsed.username; pass = parsed.password.orEmpty() } else server = v
                }, url = true, initial = true, hint = "example.com:8080")
                Field(m, "user", stringResource(R.string.username), user, { user = it }, hint = "user123")
                Field(m, "pass", stringResource(R.string.password), pass, { pass = it }, secret = true, hint = "••••••••")
            } else {
                Field(m, "link", stringResource(R.string.playlist_link), link, { link = it; offer = false }, url = true, initial = true, hint = "example.com/list.m3u")
                Field(m, "guide", stringResource(R.string.guide_link), guide, { guide = it }, url = true, hint = "example.com/guide.xml")
            }
            Field(m, "name", stringResource(R.string.profile_name), name, { name = it }, hint = stringResource(R.string.home))
            if (offer) {
                Text(stringResource(R.string.use_xtream), style = Type.body, color = Ink.soft)
                Buttons(gap = 12.dp) {
                    Pill(m, "yes", stringResource(R.string.use_xtream_yes), { ServerUrl.parse(link)?.let(onXtream) })
                    Pill(m, "no", stringResource(R.string.use_xtream_no), { connect() })
                }
            } else Pill(m, "go", stringResource(if (busy) R.string.connecting else R.string.connect), {
                if (way == Login.LINK && ServerUrl.looksLikeXtream(link)) offer = true else connect()
            }, enabled = if (way == Login.XTREAM) server.isNotBlank() && user.isNotBlank() else link.isNotBlank())
            if (busy) Spinner(size = 26.dp)
            problem?.let { Text(problemText(it), style = Type.label, color = Ink.live) }
        }
    }
}
