package xyz.marclopez.stream.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.Login
import xyz.marclopez.stream.catalog.Profile
import xyz.marclopez.stream.files.*
import xyz.marclopez.stream.source.Problem
import xyz.marclopez.stream.source.SourceException
import java.text.DateFormat
import java.util.Date

const val SERVER_HELP = "$SITE/server"

/** Stands in while a film from another app plays and there is no profile yet. */
val NOBODY = Profile(name = "", login = Login.FILES, base = "", secret = "")

fun filmTitle(name: String?) = name.orEmpty().filterNot { it.isISOControl() }.let { n -> if (Shelver.extension(n) in Shelver.video) n.substringBeforeLast('.') else n }.take(120)

/** Where somebody is while adding a place. */
private sealed interface Step {
    data object Kinds : Step
    data object Servers : Step
    data class Account(val place: Place) : Step
    data class Shares(val place: Place, val all: List<String>) : Step
    data class Folders(val place: Place, val path: String) : Step
}

@Composable
internal fun Page(title: String, text: String? = null, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = if (Hand.phone) 14.dp else 48.dp, bottom = if (Hand.touch) 40.dp else 220.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(if (Hand.phone) Modifier.fillMaxWidth().padding(horizontal = Side) else Modifier.width(560.dp), Arrangement.spacedBy(6.dp)) {
            Text(title, style = Type.title)
            if (text != null) Text(text, Modifier.padding(bottom = 8.dp), style = Type.body, color = Ink.soft)
            content()
        }
    }

/** Buttons in a row, entered at the first and not at whichever is nearest. */
@Composable
private fun Buttons(modifier: Modifier = Modifier, content: @Composable RowScope.(first: Modifier) -> Unit) {
    val first = remember { FocusRequester() }
    Row(modifier.fillMaxWidth().focusRestorer(first).focusGroup(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { content(Modifier.focusRequester(first)) }
}

@Composable
fun AddPlaceScreen(m: ScreenMemory, editing: PlaceRow?) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val steps = remember { mutableStateListOf<Step>(if (editing != null) Step.Account(app.repo.place(editing)) else Step.Kinds) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Problem?>(null) }
    val mine = stringResource(R.string.my_files)
    val here = stringResource(R.string.place_this)

    fun go(s: Step) { problem = null; steps += s }
    BackHandler(steps.size > 1) { problem = null; steps.removeAt(steps.lastIndex) }

    fun add(type: PlaceType, place: Place) = app.scope.launch(Dispatchers.Main) {
        val before = app.repo.dao.profileIds()
        val id = app.repo.addPlace(type, place, mine)
        val p = app.repo.dao.place(id)?.profileId ?: return@launch
        app.repo.dao.touch(p, System.currentTimeMillis())
        nav.reset(Route.Main)
        if (p !in before) app.repo.profile(p)?.let { app.askWhose(nav, it) }
        app.refresh(p, force = true)
    }
    /** Runs one question to the computer at a time, and says what went wrong. */
    fun ask(block: suspend () -> Unit) {
        if (busy) return
        busy = true; problem = null
        scope.launch { try { block() } catch (e: SourceException) { problem = e.problem } finally { busy = false } }
    }
    fun enter(place: Place) = ask {
        val store = SmbStore(place)
        try {
            if (editing != null) {
                store.list("")
                app.repo.changePlace(editing.id) { place.copy(encrypted = store.encrypted) }
                nav.pop()
                app.refresh(editing.profileId, force = true)
            } else if (place.share.isNotEmpty()) { store.list(""); go(Step.Folders(place.copy(encrypted = store.encrypted), "")) }
            else { val all = store.shares(); go(Step.Shares(place.copy(encrypted = store.encrypted), all)) }
        } finally { withContext(Dispatchers.IO) { store.close() } }
    }

    val keep = Intent.FLAG_GRANT_READ_URI_PERMISSION
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u ->
        if (u != null && runCatching { context.contentResolver.takePersistableUriPermission(u, keep) }.isSuccess) {
            val name = android.provider.DocumentsContract.getTreeDocumentId(u).substringAfterLast('/').substringAfterLast(':').ifEmpty { here }
            add(PlaceType.FOLDER, Place(name, uri = u.toString()))
        } else if (u != null) problem = Problem.UNAVAILABLE
    }
    val film = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u != null) scope.launch {
            val name = withContext(Dispatchers.IO) { displayName(context.contentResolver, u) }?.takeIf(::plainName)
            val kept = runCatching { context.contentResolver.takePersistableUriPermission(u, keep) }.isSuccess
            if (name == null || !kept) problem = Problem.UNAVAILABLE
            else if (Shelver.extension(name) !in Shelver.video) problem = Problem.UNSUPPORTED
            else add(PlaceType.FILM, Place(filmTitle(name), path = name, uri = u.toString(), shelf = mine))
        }
    }
    fun videos() = scope.launch {
        val volumes = withContext(Dispatchers.IO) { VideoStore.volumes(context) }
        if (volumes.size == 1) add(PlaceType.FOLDER, Place(volumes[0].second ?: here, uri = MEDIA + volumes[0].first))
        else nav.push(Route.Choose(context.getString(R.string.place_videos), volumes.map { Option(it.first, it.second ?: here) }, "") { v -> add(PlaceType.FOLDER, Place(volumes.first { it.first == v }.second ?: here, uri = MEDIA + v)) })
    }
    val permission = VideoStore.permission
    val allow = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) videos() else problem = Problem.UNAVAILABLE }

    val step = steps.last()
    // Every step remembers its own focus.
    val sm = remember(step) { ScreenMemory() }
    Returning(Hand.touch && nav.stack.size == 1) { key(step) { when (step) {
        Step.Kinds -> {
            val tree = remember { canPick(context, Intent.ACTION_OPEN_DOCUMENT_TREE) }
            val one = remember { canPick(context, Intent.ACTION_OPEN_DOCUMENT) }
            Page(stringResource(R.string.add_place)) {
                Line(sm, "server", Ph.Server, stringResource(R.string.place_server), stringResource(R.string.place_server_desc), true) { go(Step.Servers) }
                if (tree) Line(sm, "folder", Ph.Folder, stringResource(R.string.place_folder), stringResource(R.string.place_folder_desc)) { runCatching { folder.launch(null) }.onFailure { problem = Problem.UNAVAILABLE } }
                else Line(sm, "videos", Ph.Folder, stringResource(R.string.place_videos), null) { if (context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) videos() else allow.launch(permission) }
                if (one) Line(sm, "film", Ph.Film, stringResource(R.string.place_film), stringResource(R.string.place_film_desc)) { runCatching { film.launch(arrayOf("video/*", "application/octet-stream")) }.onFailure { problem = Problem.UNAVAILABLE } }
                Line(sm, "help", Ph.Info, stringResource(R.string.place_help), null, onClick = rememberServerHelp())
                Wrong(problem, false)
            }
        }
        Step.Servers -> {
            val found by remember { Finder(context).servers() }.collectAsState(emptyList())
            var typed by remember { mutableStateOf("") }
            Page(stringResource(R.string.place_server)) {
                for (f in found) Line(sm, f.host, Ph.Server, f.name, f.host) { go(Step.Account(Place(f.name, host = f.host))) }
                Row(Modifier.padding(vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Spinner(size = 18.dp); Text(stringResource(R.string.place_searching), style = Type.small, color = Ink.soft) }
                Field(sm, "address", stringResource(R.string.place_address), typed, { typed = it }, url = true, initial = true, hint = "192.168.1.20")
                Spacer(Modifier.height(6.dp))
                Buttons { first ->
                    Pill(sm, "next", stringResource(R.string.place_next), {
                        val t = Typed.parse(typed)
                        if (t == null) problem = Problem.UNREACHABLE else go(Step.Account(Place(t.host, host = t.host, share = t.share, path = t.path)))
                    }, first, enabled = typed.isNotBlank())
                    Pill(sm, "help", stringResource(R.string.place_help), rememberServerHelp(), icon = Ph.Info)
                }
                Wrong(problem, true)
            }
        }
        is Step.Account -> {
            Unseen()
            var user by remember { mutableStateOf(step.place.user) }
            var pass by remember { mutableStateOf("") }
            // Which computer gets the login: a name alone may come from another device.
            val from = app.nearby.trusted.find { it.id == step.place.peer }?.let { stringResource(R.string.share_from, it.name) }
            Page(stringResource(R.string.place_login, step.place.name), meta(step.place.host, from) + "\n" + stringResource(R.string.place_login_desc)) {
                Field(sm, "user", stringResource(R.string.username), user, { user = it }, initial = true)
                Field(sm, "pass", stringResource(R.string.password), pass, { pass = it }, secret = true)
                Spacer(Modifier.height(6.dp))
                Buttons { first ->
                    Pill(sm, "go", stringResource(if (busy) R.string.connecting else R.string.connect), {
                        // "HOME\anna" is how Windows writes a user of a domain.
                        val domain = user.substringBefore('\\', "")
                        enter(step.place.copy(user = user.substringAfter('\\').trim(), domain = domain, pass = pass, guest = false))
                    }, first, enabled = user.isNotBlank())
                    Pill(sm, "guest", stringResource(R.string.place_guest), { enter(step.place.copy(user = "", pass = "", domain = "", guest = true)) })
                    if (busy) Spinner(size = 22.dp)
                }
                Wrong(problem, true)
            }
        }
        is Step.Shares -> {
            var typed by remember { mutableStateOf("") }
            fun open(share: String) = ask {
                val place = step.place.copy(share = share)
                val store = SmbStore(place)
                try { store.list("") } finally { withContext(Dispatchers.IO) { store.close() } }
                go(Step.Folders(place, ""))
            }
            Page(stringResource(R.string.place_pick), step.place.name) {
                step.all.forEachIndexed { n, s -> Line(sm, "s$s", Ph.Folder, s, null, n == 0) { open(s) } }
                Spacer(Modifier.height(8.dp))
                // Hidden ones are not in the list, and some computers give none.
                Field(sm, "share", stringResource(R.string.place_share), typed, { typed = it }, initial = step.all.isEmpty())
                Spacer(Modifier.height(6.dp))
                Buttons { first ->
                    Pill(sm, "next", stringResource(R.string.place_next), { open(typed.trim()) }, first, enabled = plainName(typed.trim()))
                    if (busy) Spinner(size = 22.dp)
                }
                Wrong(problem, true)
            }
        }
        is Step.Folders -> {
            var inside by remember { mutableStateOf<List<String>?>(null) }
            LaunchedEffect(Unit) {
                val store = SmbStore(step.place)
                try { inside = store.list(step.path).filter { it.folder && !it.name.startsWith(".") && !it.name.startsWith("$") }.map { it.name }.sortedWith(String.CASE_INSENSITIVE_ORDER) }
                catch (e: SourceException) { problem = e.problem }
                finally { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { store.close() } }
            }
            val whole = listOf(step.place.path, step.path).filter { it.isNotEmpty() }.joinToString("/")
            Page(stringResource(R.string.place_pick), (listOf(step.place.name, step.place.share) + whole.split('/')).filter { it.isNotEmpty() }.joinToString("  ›  ")) {
                Row(Modifier.padding(bottom = 8.dp)) { Pill(sm, "use", stringResource(R.string.place_use), {
                    add(PlaceType.SMB, step.place.copy(name = whole.substringAfterLast('/').ifEmpty { step.place.share }, path = whole))
                }, icon = Ph.Check, initial = true, enabled = inside != null) }
                val l = inside
                if (l == null && problem == null) Spinner(Modifier.padding(14.dp), 22.dp)
                else if (l?.isEmpty() == true) Text(stringResource(R.string.place_empty), style = Type.body, color = Ink.soft)
                l?.forEach { f -> Line(sm, "f$f", Ph.Folder, f, null) { go(Step.Folders(step.place, if (step.path.isEmpty()) f else "${step.path}/$f")) } }
                Wrong(problem, true)
            }
        }
    } } }
}

/** [server]: SMB 1 is the only thing a computer can offer that is not supported. */
@Composable
private fun Wrong(p: Problem?, server: Boolean) {
    if (p != null) Text(if (server && p == Problem.UNSUPPORTED) stringResource(R.string.place_old) else problemText(p, Login.FILES), Modifier.padding(top = 8.dp), style = Type.label, color = Ink.live)
}

/** The places of the profile with the viewer's own files. */
@Composable
fun PlacesScreen(m: ScreenMemory, profile: Long) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val rows = remember(profile) { app.repo.dao.placesFlow(profile) }.collectAsState(null).value ?: return Loader()
    val trouble by app.repo.trouble.collectAsState()
    val refresh by app.repo.refresh.collectAsState()
    val places by produceState<List<Pair<PlaceRow, Place>>?>(null, rows) { value = withContext(Dispatchers.IO) { rows.map { it to app.repo.place(it) } } }
    // Still open after coming back from a question.
    var open by remember { mutableStateOf(m.values["open"] as String?) }
    LaunchedEffect(open) { m.values["open"] = open }
    val moment = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    Page(stringResource(R.string.places)) {
        for ((row, place) in places.orEmpty()) {
            val bad = trouble[row.id]
            val note = if (bad != null) if (row.type == PlaceType.SMB && bad == Problem.UNSUPPORTED) stringResource(R.string.place_old) else if (row.type == PlaceType.PEER) stringResource(R.string.place_away) else problemText(bad, Login.FILES)
                else meta(app.nearby.trusted.find { it.id == place.peer }?.let { stringResource(R.string.share_from, it.name) }, place.host.ifEmpty { null }, if (row.scannedAt > 0) stringResource(R.string.place_seen, moment.format(Date(row.scannedAt))) else null, if (row.type == PlaceType.SMB && !place.encrypted) stringResource(R.string.place_open) else null, if (row.hidden) stringResource(R.string.share_hidden) else if (row.shared) stringResource(R.string.share_on) else null)
            Setting(m, row.id, place.name, note, icon = when (row.type) { PlaceType.SMB -> Ph.Server; PlaceType.FILM -> Ph.Film; PlaceType.PEER -> Ph.Mobile; PlaceType.FOLDER -> Ph.Folder; PlaceType.KEPT -> Ph.Save }) { if (row.type == PlaceType.KEPT) return@Setting nav.push(Route.Kept); open = if (open == row.id) null else row.id }
            if (open == row.id) Buttons(Modifier.padding(start = 14.dp, top = 6.dp, bottom = 10.dp)) { first ->
                if (row.type == PlaceType.SMB) Pill(m, "login${row.id}", stringResource(R.string.place_login_change), { nav.push(Route.AddPlace(row)) }, first)
                if (place.peer.isNotEmpty()) {
                    Pill(m, "hide${row.id}", stringResource(if (row.hidden) R.string.share_show else R.string.share_hide), { app.scope.launch { app.repo.hidePlace(row.id, !row.hidden); if (row.hidden) app.refresh(profile, force = true) } }, if (row.type == PlaceType.SMB) Modifier else first)
                } else {
                val sure = stringResource(R.string.place_remove, place.name); val yes = stringResource(R.string.remove_channel)
                Pill(m, "del${row.id}", yes, { nav.push(Route.Ask(sure, yes, key = place.name, danger = true) { app.removePlace(row) }) }, if (row.type == PlaceType.SMB) Modifier else first, danger = true)
                }
            }
            if (open == row.id && place.peer.isEmpty()) ShareSwitch(m, row.id, row.shared, row.type == PlaceType.SMB && !place.guest)
        }
        if (rows.any { it.shared && it.type != PlaceType.SMB }) ShareClosed(m)
        Setting(m, "add", stringResource(R.string.add_place), null, icon = Ph.Add) { nav.push(Route.AddPlace()) }
        if (rows.isNotEmpty()) Setting(m, "again", stringResource(R.string.refresh_now), null, if (refresh.busy.isNotEmpty()) "…" else "", Ph.Again) { app.refresh(profile, force = true) }
        Setting(m, "help", stringResource(R.string.place_help), null, icon = Ph.Info, onClick = rememberServerHelp())
    }
}

/** Lets the viewer's other devices use this place. With a [login] it asks whether that goes along. */
@Composable
fun ShareSwitch(m: ScreenMemory, id: String, shared: Boolean, login: Boolean) {
    val app = LocalApp.current; val nav = LocalNav.current
    val friends = app.nearby.trusted.filter { it.sync }.joinToString(", ") { it.name }
    val shareTitle = stringResource(R.string.share_ask); val warning = stringResource(R.string.share_warning, friends); val shareYes = stringResource(R.string.share_yes)
    val loginTitle = stringResource(R.string.share_login); val loginNote = stringResource(R.string.share_login_note); val loginNo = stringResource(R.string.share_login_no); val loginYes = stringResource(R.string.share_login_yes)
    Setting(m, "share$id", stringResource(R.string.share_places), if (friends.isEmpty()) stringResource(R.string.share_nobody) else stringResource(R.string.share_with, friends), on = shared) {
        fun share(on: Boolean, login: Boolean) = app.scope.launch { app.repo.sharePlace(id, on, login); app.syncSoon() }
        if (shared) share(false, false)
        else if (friends.isEmpty()) nav.push(Route.Sync)
        else nav.push(Route.Ask(warning, shareYes, title = shareTitle) {
            if (!login) share(true, false)
            else nav.push(Route.Choose(loginTitle, listOf(Option("no", loginNo), Option("yes", loginYes)), "no", note = loginNote) { share(true, it == "yes") })
        })
    }
}

/** Whether they can also read files of this device when nobody has Stream open on it. */
@Composable
fun ShareClosed(m: ScreenMemory) {
    val app = LocalApp.current
    // Without it Android hides the notification, but sharing works all the same.
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) xyz.marclopez.stream.share.Ears.settle(app) }
    Setting(m, "closed", stringResource(R.string.share_closed), stringResource(R.string.share_closed_desc), on = app.prefs.shareClosed) {
        app.prefs.shareClosed = !app.prefs.shareClosed
        if (app.prefs.shareClosed && Hand.touch && Build.VERSION.SDK_INT >= 33) notify.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

/** Instead of an empty home screen. */
@Composable
fun NoFiles(m: ScreenMemory, p: Profile) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val refresh by app.repo.refresh.collectAsState()
    val problem = refresh.problems.values.firstOrNull()
    Column(Modifier.fillMaxSize().padding(horizontal = Side), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(if (problem != null) problemText(problem, p.login) else stringResource(R.string.place_none), Modifier.widthIn(max = 520.dp), style = Type.row, color = Ink.soft)
        Spacer(Modifier.height(20.dp))
        Buttons(gap = 12.dp) {
            if (problem != null) Pill(m, "retry", stringResource(R.string.retry), { app.refresh(p.id, force = true) }, initial = true)
            Pill(m, "add", stringResource(R.string.add_place), { app.ifOpen(nav) { nav.push(Route.AddPlace()) } }, icon = Ph.Add, initial = problem == null)
            Pill(m, "help", stringResource(R.string.place_help), rememberServerHelp(), icon = Ph.Info)
        }
    }
}

/** A phone opens the guide in its browser; a TV shows the steps and a code to scan. */
@Composable
fun rememberServerHelp(): () -> Unit {
    val nav = LocalNav.current
    val browser = LocalUriHandler.current
    return { if (Hand.touch) runCatching { browser.openUri("https://$SERVER_HELP") } else nav.push(Route.ServerHelp) }
}

@Composable
fun ServerHelpScreen() = Row(Modifier.fillMaxSize().padding(horizontal = Side), Arrangement.spacedBy(56.dp), Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Text(stringResource(R.string.place_help), style = Type.display(40))
        Text(stringResource(R.string.server_steps), Modifier.padding(top = 14.dp, bottom = 22.dp), style = Type.body)
        Text(stringResource(R.string.server_scan), style = Type.body, color = Ink.soft)
        Text(SERVER_HELP, Modifier.padding(top = 6.dp), style = Type.title)
    }
    Image(painterResource(R.drawable.qr_server), SERVER_HELP, Modifier.size(320.dp).clip(corner(18.dp)))
}
