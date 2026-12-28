package xyz.marclopez.stream.ui

import xyz.marclopez.stream.ownName
import androidx.compose.ui.platform.LocalConfiguration
import androidx.activity.compose.LocalActivity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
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
import xyz.marclopez.stream.source.*
import kotlinx.coroutines.launch

@Composable
fun LoginScreen(m: ScreenMemory, editing: Profile?) {
    var way by remember { mutableStateOf(editing?.login) }
    var xtream by remember { mutableStateOf<ServerUrl?>(null) }
    if (way != null && editing == null) BackHandler { way = null; xtream = null }
    when (way) {
        null -> Choose { way = it }
        Login.FILE -> Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            Text(stringResource(R.string.m3u_file), style = Type.title)
            Spacer(Modifier.height(14.dp))
            Text(stringResource(R.string.m3u_file_help), Modifier.widthIn(max = 520.dp), style = Type.row, color = Ink.soft)
        }
        Login.FREE -> {
            val app = LocalApp.current
            val nav = LocalNav.current
            val scope = rememberCoroutineScope()
            val options = remember { countryOptions(FreeSource.COUNTRIES) }
            ChoiceScreen(m, stringResource(R.string.free_pick), stringResource(R.string.free_note, FreeSource.CREDIT), options, editing?.base) { code ->
                scope.launch {
                    val p = app.repo.addFree(code, countryName(code), editing)
                    nav.reset(Route.Main)
                    app.refresh(p.id, force = true)
                }
            }
        }
        else -> key(way, xtream) { Form(m, way!!, editing, xtream) { way = Login.XTREAM; xtream = it } }
    }
}

@Composable
private fun Choose(onPick: (Login) -> Unit) {
    val m = remember { ScreenMemory() }
    Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(stringResource(R.string.welcome), style = Type.display(46))
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.choose_login), style = Type.row, color = Ink.soft)
        Spacer(Modifier.height(38.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Way(m, "free", Icons.Rounded.Public, R.string.free, R.string.free_desc, true) { onPick(Login.FREE) }
            Way(m, "x", Icons.Rounded.Dns, R.string.xtream, R.string.xtream_desc) { onPick(Login.XTREAM) }
            Way(m, "l", Icons.Rounded.Link, R.string.m3u_link, R.string.m3u_link_desc) { onPick(Login.LINK) }
            Way(m, "f", Icons.Rounded.Description, R.string.m3u_file, R.string.m3u_file_desc) { onPick(Login.FILE) }
        }
        Spacer(Modifier.height(30.dp))
        Pill(m, "language", ownName(LocalConfiguration.current.locales[0].toLanguageTag()), rememberLanguageChoice(), icon = Icons.Rounded.Translate)
    }
}

@Composable
private fun Way(m: ScreenMemory, key: String, icon: ImageVector, title: Int, text: Int, initial: Boolean = false, onClick: () -> Unit) =
    Focusable(m, key, onClick, initial = initial, scale = 1.06f) { focused ->
        Column(Modifier.size(202.dp, 156.dp).background(if (focused) Ink.lit else Ink.raised).padding(18.dp), Arrangement.SpaceBetween) {
            Icon(icon, null, Modifier.size(28.dp), tint = Ink.text)
            Column { Text(stringResource(title), style = Type.row); Text(stringResource(text), style = Type.small, color = Ink.soft) }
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

    // Keeps logins out of screenshots, recordings and casts.
    val window = LocalActivity.current!!.window
    DisposableEffect(Unit) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    fun connect() {
        if (busy) return
        busy = true; problem = null
        scope.launch {
            try {
                val p = if (way == Login.XTREAM) app.repo.addXtream(name, server, user, pass, editing) else app.repo.addLink(name, link, guide, editing)
                nav.reset(Route.Main)
                app.refresh(p.id, force = true)
            } catch (e: SourceException) { problem = e.problem } finally { busy = false }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 34.dp, bottom = 220.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.width(500.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(if (way == Login.XTREAM) R.string.xtream else R.string.m3u_link), style = Type.title)
            if (way == Login.XTREAM) {
                Field(m, "server", stringResource(R.string.server), server, { v ->
                    // A whole pasted link fills in the other boxes too.
                    val parsed = if (v.contains("username=")) ServerUrl.parse(v) else null
                    if (parsed?.username != null) { server = parsed.base; user = parsed.username; pass = parsed.password.orEmpty() } else server = v
                }, url = true, initial = true)
                Field(m, "user", stringResource(R.string.username), user, { user = it })
                Field(m, "pass", stringResource(R.string.password), pass, { pass = it }, secret = true)
            } else {
                Field(m, "link", stringResource(R.string.playlist_link), link, { link = it; offer = false }, url = true, initial = true)
                Field(m, "guide", stringResource(R.string.guide_link), guide, { guide = it }, url = true)
            }
            Field(m, "name", stringResource(R.string.profile_name), name, { name = it })
            if (offer) {
                Text(stringResource(R.string.use_xtream), style = Type.body, color = Ink.soft)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
