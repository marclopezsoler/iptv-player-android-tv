package xyz.marclopez.stream.ui

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import xyz.marclopez.stream.R
import xyz.marclopez.stream.StreamApp
import xyz.marclopez.stream.catalog.Crate
import xyz.marclopez.stream.catalog.CrateException
import xyz.marclopez.stream.files.canPick
import xyz.marclopez.stream.share.Tv
import java.io.IOException

private enum class Way { NONE, FILE, DEVICE }
private enum class Now { READY, BUSY, DONE, FAILED, WRONG }

@Composable
private fun Said(now: Now) = when (now) {
    Now.BUSY -> Spinner(Modifier.padding(top = 10.dp), 24.dp)
    Now.DONE -> Text(stringResource(R.string.move_done), Modifier.padding(top = 10.dp), style = Type.row)
    Now.FAILED -> Text(stringResource(R.string.move_failed), Modifier.padding(top = 10.dp), style = Type.label, color = Ink.live)
    Now.WRONG -> Text(stringResource(R.string.move_wrong), Modifier.padding(top = 10.dp), style = Type.label, color = Ink.live)
    Now.READY -> Unit
}

private fun StreamApp.picks(open: () -> Unit): Boolean { picking = SystemClock.elapsedRealtime(); return runCatching(open).isSuccess }

/** Everything of this device, into a file or straight to another one. */
@Composable
fun ExportScreen() {
    val app = LocalApp.current
    val context = LocalContext.current
    var way by remember { mutableStateOf(Way.NONE) }
    var now by remember { mutableStateOf(Now.READY) }
    val m = remember(way) { ScreenMemory() }
    Unseen()
    BackHandler(way != Way.NONE && now != Now.BUSY) { way = Way.NONE; now = Now.READY }
    when (way) {
        Way.NONE -> Page(stringResource(R.string.move_out), stringResource(R.string.move_out_desc) + "\n" + stringResource(R.string.move_left_out)) {
            Line(m, "device", Ph.Cast, stringResource(R.string.move_device), null, true) { way = Way.DEVICE }
            if (remember { canPick(context, Intent.ACTION_OPEN_DOCUMENT) }) Line(m, "file", Ph.File, stringResource(R.string.move_file), null) { way = Way.FILE }
        }
        Way.FILE -> {
            var pass by remember { mutableStateOf("") }
            var again by remember { mutableStateOf("") }
            val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
                if (uri == null) return@rememberLauncherForActivityResult
                now = Now.BUSY
                app.scope.launch { now = if (app.save(uri, pass)) Now.DONE else Now.FAILED }
            }
            Page(stringResource(R.string.move_file), stringResource(R.string.move_password_desc)) {
                Field(m, "pass", stringResource(R.string.password), pass, { pass = it; now = Now.READY }, secret = true, initial = true)
                Field(m, "again", stringResource(R.string.move_again), again, { again = it; now = Now.READY }, secret = true)
                Spacer(Modifier.height(6.dp))
                Pill(m, "save", stringResource(R.string.move_save), {
                    if (!app.picks { save.launch("stream-${java.time.LocalDate.now()}.stream") }) now = Now.FAILED
                }, enabled = now != Now.BUSY && pass.length >= Crate.SHORTEST && pass == again)
                Said(now)
            }
        }
        Way.DEVICE -> {
            var there by remember { mutableStateOf<List<Tv>>(emptyList()) }
            val scope = rememberCoroutineScope()
            LaunchedEffect(Unit) { app.mover.look { there = it } }
            DisposableEffect(Unit) { onDispose { app.mover.asking?.answer?.complete(false) } }
            val asking = app.mover.asking
            Page(stringResource(R.string.move_device), stringResource(R.string.move_send_help, stringResource(R.string.move_in), stringResource(R.string.move_device))) {
                if (asking != null) SameNumber(remember(asking) { ScreenMemory() }, asking)
                else {
                    if (now != Now.BUSY) for (tv in there) Line(m, tv.id, Ph.Cast, tv.name, null) { now = Now.BUSY; scope.launch { now = if (app.mover.give(tv) { app.moving.pack(it) }) Now.DONE else Now.FAILED } }
                    if (now == Now.READY) Spinner(Modifier.padding(14.dp), 22.dp)
                    Said(now)
                }
            }
        }
    }
}

/** Half a file is of no use to anybody, and is not left behind. */
private suspend fun StreamApp.save(uri: Uri, password: String): Boolean = withContext(Dispatchers.IO) {
    try {
        (contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no file")).buffered(1 shl 16).use { o -> Crate.write(o, password) { runBlocking { moving.pack(it) } } }
        true
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        runCatching { DocumentsContract.deleteDocument(contentResolver, uri) }
        false
    }
}

/** What [ExportScreen] made, here. Also before there is any profile. */
@Composable
fun ImportScreen() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val context = LocalContext.current
    var way by remember { mutableStateOf(Way.NONE) }
    var now by remember { mutableStateOf(Now.READY) }
    var file by remember { mutableStateOf<Uri?>(null) }
    val m = remember(way) { ScreenMemory() }
    val done = stringResource(R.string.move_done)
    Unseen()
    BackHandler(way != Way.NONE && now != Now.BUSY) { way = Way.NONE; now = Now.READY }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) { file = it; way = Way.FILE } }
    suspend fun arrived(profile: Long?) = withContext(Dispatchers.Main) {
        if (profile == null) { now = Now.WRONG; return@withContext }
        app.notice.value = done
        nav.reset(Route.Main)
        app.refresh(profile, force = true)
    }
    when (way) {
        Way.NONE -> Page(stringResource(R.string.move_in), stringResource(R.string.move_in_desc)) {
            Line(m, "device", Ph.Cast, stringResource(R.string.move_device), null, true) { way = Way.DEVICE }
            if (remember { canPick(context, Intent.ACTION_OPEN_DOCUMENT) }) Line(m, "file", Ph.File, stringResource(R.string.move_file), null) { if (!app.picks { pick.launch(arrayOf("*/*")) }) now = Now.FAILED }
            Said(now)
        }
        Way.FILE -> {
            var pass by remember { mutableStateOf("") }
            Page(stringResource(R.string.move_file)) {
                Field(m, "pass", stringResource(R.string.password), pass, { pass = it; now = Now.READY }, secret = true, initial = true)
                Spacer(Modifier.height(6.dp))
                Pill(m, "go", stringResource(R.string.move_in), {
                    val uri = file
                    if (uri != null) { now = Now.BUSY; app.scope.launch(Dispatchers.IO) {
                        try { arrived((context.contentResolver.openInputStream(uri) ?: throw IOException("no file")).buffered(1 shl 16).use { app.moving.unpack(Crate.read(it, pass)) }) }
                        catch (_: CrateException) { now = Now.WRONG } catch (e: CancellationException) { throw e } catch (_: Exception) { now = Now.FAILED }
                    } }
                }, enabled = now != Now.BUSY && pass.isNotEmpty())
                Said(now)
            }
        }
        Way.DEVICE -> {
            LaunchedEffect(Unit) {
                var profile: Long? = null
                try { app.mover.take({ now = Now.FAILED }) { profile = app.moving.unpack(it) }; app.scope.launch { arrived(profile) } } catch (_: IOException) { now = Now.FAILED }
            }
            DisposableEffect(Unit) { onDispose { app.mover.asking?.answer?.complete(false) } }
            val asking = app.mover.asking
            Page(stringResource(R.string.move_device), stringResource(R.string.move_take_help, stringResource(R.string.settings), stringResource(R.string.move_out), stringResource(R.string.move_device))) {
                if (asking != null) SameNumber(remember(asking) { ScreenMemory() }, asking)
                else { Spinner(Modifier.padding(14.dp), 22.dp); if (!app.mover.moving && now != Now.READY) Said(now) }
            }
        }
    }
}
