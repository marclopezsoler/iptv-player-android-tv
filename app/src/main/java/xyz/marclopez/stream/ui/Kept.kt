package xyz.marclopez.stream.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.files.*
import xyz.marclopez.stream.source.Kind
import xyz.marclopez.stream.source.Problem

/** Everything saved here or about to be: how far it is, and a way to stop or delete it. */
@Composable
fun KeptScreen(m: ScreenMemory) {
    val app = LocalApp.current; val nav = LocalNav.current; val context = LocalContext.current
    val all by app.keeper.rows.collectAsState()
    // Sources of other viewers are their own business.
    val mine by remember { app.repo.profiles() }.collectAsState(emptyList())
    // What is left of a source that was deleted can still be deleted here.
    val gone by produceState(emptySet<Long>(), all) { value = all.mapTo(HashSet()) { it.source }.filterTo(HashSet()) { app.repo.profile(it) == null } }
    val (tapes, rows) = all.filter { x -> x.source in gone || mine.any { it.id == x.source } }.partition { it.recording && (it.state == KeptState.WAITING || it.state == KeptState.RUNNING) }
    val plans = rememberPlans().filter { x -> x.source in gone || mine.any { it.id == x.source } }; val taping = rememberTaping()
    LaunchedEffect(Unit) { app.plans.look() }
    var chosen by remember { mutableStateOf(m.values["chosen"] as String?) }
    LaunchedEffect(chosen) { m.values["chosen"] = chosen }
    var open by remember { mutableStateOf(m.values["open"] as Long?) }
    LaunchedEffect(open) { m.values["open"] = open }
    val now = minuteClock(); val no = stringResource(R.string.save_nowhere)
    Page(stringResource(R.string.kept), stringResource(R.string.kept_none).takeIf { rows.isEmpty() && plans.isEmpty() }) {
        // Of this device and the others, in the order they begin.
        if (plans.isNotEmpty()) Text(stringResource(R.string.record_list), Modifier.padding(top = 12.dp, bottom = 2.dp), style = Type.row)
        for (x in plans) {
            val id = "p${x.device.orEmpty()}/${x.id}"
            val size = tapes.find { x.device == null && it.id == x.id && it.done > 0 }?.let { Formatter.formatShortFileSize(context, it.done) }
            val at = if (x.running) meta(stringResource(R.string.kept_recording), size, stringResource(R.string.record_until, clock(x.stop))) else dayClock(x.start, now) + " – " + clock(x.stop)
            Setting(m, id, x.title, meta(x.channel, at, x.where.ifEmpty { stringResource(R.string.place_this) }), "", icon = Ph.Record) { chosen = if (chosen == id) null else id }
            if (chosen == id) Buttons(Modifier.fillMaxWidth().padding(start = 14.dp, top = 6.dp, bottom = 10.dp), gap = 12.dp) {
                Pill(m, "c$id", stringResource(if (x.running) R.string.record_stop else R.string.record_cancel), { taping.cancel(x) }, icon = Ph.Stop, danger = !x.running)
            }
        }
        if (plans.isNotEmpty() && rows.isNotEmpty()) Text(stringResource(R.string.saved_list), Modifier.padding(top = 14.dp, bottom = 2.dp), style = Type.row)
        for (x in rows) {
            val size = Formatter.formatShortFileSize(context, x.done)
            val state = when (x.state) {
                KeptState.DONE -> size
                KeptState.FAILED -> problemText(x.problem ?: Problem.UNAVAILABLE)
                KeptState.WAITING -> stringResource(R.string.kept_waiting)
                KeptState.RUNNING -> meta(stringResource(R.string.kept_saving), if (x.size > 0) "${x.done * 100 / x.size} %" else size)
            }
            Setting(m, "k${x.id}", x.title, meta(x.detail.ifEmpty { null }, state), "", icon = if (x.recording) Ph.Record else Ph.Save) { open = if (open == x.id) null else x.id }
            if (open == x.id) Buttons(Modifier.fillMaxWidth().padding(start = 14.dp, top = 6.dp, bottom = 10.dp), gap = 12.dp) {
                if (x.state == KeptState.DONE) Pill(m, "play${x.id}", stringResource(R.string.play), { app.scope.launch {
                    val at = app.repo.dao.keptPlace() ?: return@launch
                    val file = FileKey.make(at.id, x.path); val film = app.repo.dao.item(at.profileId, Kind.MOVIE, file)
                    withContext(Dispatchers.Main) { nav.push(Route.File(xyz.marclopez.stream.player.fileUri(file).toString(), film?.title ?: x.title)) }
                } }, icon = Ph.Play)
                if (x.state == KeptState.FAILED && !x.recording) Pill(m, "again${x.id}", stringResource(R.string.retry), { app.scope.launch { app.keeper.again(x) } }, icon = Ph.Again)
                val ask = stringResource(R.string.kept_gone, x.title); val yes = stringResource(R.string.delete); val cancel = stringResource(R.string.cancel)
                if (x.state == KeptState.DONE) Pill(m, "del${x.id}", yes, { nav.push(Route.Ask(ask, yes, key = x.title, danger = true) { app.scope.launch { app.keeper.remove(x) } }) }, danger = true)
                else Pill(m, "del${x.id}", if (x.state == KeptState.FAILED) yes else cancel, { app.scope.launch { app.keeper.remove(x) } }, danger = true)
            }
        }
        val roots = remember { keptRoots(context) }
        val here = stringResource(R.string.place_this); val title = stringResource(R.string.kept_where); val note = stringResource(R.string.kept_where_desc)
        val drives = remember { (context.getSystemService(android.content.Context.STORAGE_SERVICE) as android.os.storage.StorageManager) }
        val options = roots.mapIndexed { n, r -> Option(r.path, (if (n == 0) here else drives.getStorageVolume(r.parentFile ?: r)?.getDescription(context) ?: r.path) + "  ·  " + stringResource(R.string.kept_free, Formatter.formatShortFileSize(context, (r.parentFile ?: r).usableSpace))) }
        val to = options.find { it.key == app.prefs.keepOn } ?: options.firstOrNull()
        Setting(m, "where", title, meta(note, to?.label ?: no), "", icon = Ph.Folder) { if (options.size > 1) nav.push(Route.Choose(title, options, to?.key.orEmpty(), note = note) { app.prefs.keepOn = it }) }
        val place by remember { app.repo.dao.keptPlaceFlow() }.collectAsState(null)
        place?.let { ShareSwitch(m, it.id, it.shared, false); if (it.shared) ShareClosed(m) }
    }
}

/** Saves a film, or episodes of a series, on a phone or tablet. */
@Composable
fun SaveButton(m: ScreenMemory, item: Item, next: Episode? = null, episodes: List<Episode> = emptyList()) {
    if (!Hand.touch || LocalKid.current) return
    val app = LocalApp.current; val nav = LocalNav.current; val p = LocalProfile.current
    val can by produceState(false, item.key) {
        // What is on this device already needs no copy.
        val near = p.login == Login.FILES && FileKey.split((episodes.firstOrNull()?.key ?: item.key))?.first?.let { app.repo.dao.place(it)?.type }.let { it != PlaceType.SMB && it != PlaceType.PEER }
        value = !near && app.repo.mayShow(item)
    }
    if (!can || item.kind == Kind.SERIES && next == null) return
    val rows by app.keeper.rows.collectAsState()
    val x = rows.find { it.source == p.id && it.kind == Kind.MOVIE && item.kind == Kind.MOVIE && it.key == item.key && it.state != KeptState.FAILED }
    val begun = stringResource(R.string.save_started); val no = stringResource(R.string.save_nowhere)
    val notify = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
    // Only while this page is on the screen: once the choice of a season has taken its place, Android refuses to ask.
    fun ask() { if (android.os.Build.VERSION.SDK_INT >= 33) notify.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
    fun save(l: List<Episode?>) {
        app.scope.launch { app.notice.value = if (l.all { app.keeper.download(p, item, it) }) begun else no }
    }
    val save = stringResource(R.string.keep)
    if (item.kind == Kind.MOVIE) RoundButton(m, "save", if (x?.state == KeptState.DONE) Ph.Check else Ph.Save, stringResource(if (x == null) R.string.keep else if (x.state == KeptState.DONE) R.string.saved else R.string.kept_saving)) { if (x == null) { ask(); save(listOf(null)) } else nav.push(Route.Kept) }
    else {
        val options = listOf(Option("", save + "  " + stringResource(R.string.season_episode, next!!.season, next.number))) + episodes.map { it.season }.distinct().map { Option("$it", stringResource(R.string.save_season, it)) }
        RoundButton(m, "save", Ph.Save, save) { ask(); nav.push(Route.Choose(item.title, options, "") { k -> save(if (k.isEmpty()) listOf(next) else episodes.filter { "${it.season}" == k }) }) }
    }
}
