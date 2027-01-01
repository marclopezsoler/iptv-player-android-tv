package xyz.marclopez.stream.ui

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.marclopez.stream.R
import xyz.marclopez.stream.StreamApp
import xyz.marclopez.stream.catalog.CatalogDao
import xyz.marclopez.stream.catalog.Category
import xyz.marclopez.stream.catalog.Viewer
import xyz.marclopez.stream.catalog.Tried.Right
import xyz.marclopez.stream.catalog.Tried.Wait
import xyz.marclopez.stream.catalog.Tried.Wrong
import xyz.marclopez.stream.catalog.Item
import xyz.marclopez.stream.catalog.Lock
import xyz.marclopez.stream.catalog.Locks
import xyz.marclopez.stream.source.Kind

/** Something a screen shows that may be locked. */
data class Held(val profile: Long, val kind: Kind, val key: String, val category: Boolean = false)

/** What has to be open for this screen to be shown. Lists leave out by themselves what is locked. */
fun Route.holds(profile: Long): List<Held> {
    fun Item.held() = listOf(Held(profileId, kind, key))
    return when (this) {
        is Route.Details -> item.held()
        is Route.Film -> item.held()
        is Route.Show -> series.held()
        is Route.Channel -> channel.held()
        is Route.Past -> channel.held()
        is Route.CatchUp -> channel.held()
        is Route.Station -> channel.held()
        is Route.Multi -> start.flatMap { it.item.held() }
        is Route.Lists -> item?.held().orEmpty()
        is Route.Naming -> item?.held().orEmpty()
        is Route.All -> listOfNotNull(category?.let { Held(it.profileId, kind, it.remoteId, true) })
        is Route.Guide -> listOfNotNull(category?.let { Held(profile, Kind.LIVE, it, true) })
        else -> emptyList()
    }
}

/** Screens that change what is locked, or name it. */
val Route.keeper get() = this is Route.Categories || this is Route.See || this is Route.SeeKind || this is Route.ForWhom || this == Route.Locked || this is Route.Places

/** Screens where another device can be let in on what somebody watches. */
val Route.pairs get() = this == Route.Sync || this is Route.WhoIsWho

suspend fun CatalogDao.asks(r: Route, profile: Long): Boolean =
    gate()?.shut == true && (r.keeper || r.pairs && viewers().any { it.locked || it.kids } || r.holds(profile).any { if (it.category) isCategoryShut(it.profile, it.kind, it.key) else isShut(it.profile, it.kind, it.key) })

/** This screen shows something that whoever is watching does not get to see. */
suspend fun CatalogDao.away(r: Route, profile: Long) = r.holds(profile).any { if (it.category) isCategoryAway(it.profile, it.kind, it.key) else isAway(it.profile, it.kind, it.key) }

/** Shows the screen, or the PIN pad in its place, however the screen was reached. */
@Composable
fun Guarded(r: Route, content: @Composable () -> Unit) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val p = LocalProfile.current
    if (remember(r) { !r.keeper && !r.pairs && r.holds(p.id).isEmpty() }) return content()
    if (LocalKid.current || p.limited) {
        val away by produceState<Boolean?>(null, r) { value = app.repo.dao.away(r, p.id) }
        // No PIN opens it here. Nothing leads here either, except from outside, such as a reminder set before.
        if (away != false) { LaunchedEffect(away) { if (away == true) nav.pop() }; return }
    }
    val gate by app.gate.collectAsState()
    if (gate?.shut == false) return content()
    val asks by produceState<Boolean?>(null, gate) { value = null; value = app.repo.dao.asks(r, p.id) }
    when (asks) { null -> Unit; true -> PinScreen(false, { nav.pop() }) {}; false -> content() }
}

/** Does [then] once the PIN has been entered, or chosen if there is none yet. */
fun StreamApp.withPin(nav: Navigator, then: () -> Unit) {
    scope.launch(Dispatchers.Main) {
        val gate = repo.dao.gate()
        if (gate == null || gate.shut) nav.push(Route.Pin(gate == null, then)) else then()
    }
}

/** Does [then], after the PIN if there is one and it has not been entered. */
fun StreamApp.ifOpen(nav: Navigator, then: () -> Unit) {
    scope.launch(Dispatchers.Main) { if (repo.dao.gate()?.shut == true) nav.push(Route.Pin(false, then)) else then() }
}

/** For somebody who has just entered the PIN, and is not asked again. */
fun StreamApp.setLock(v: Viewer, on: Boolean) { inside += v.id; scope.launch { repo.dao.lockViewer(v.id, on) } }
fun StreamApp.setKids(v: Viewer, on: Boolean) { scope.launch { repo.dao.setKids(v.id, on); repo.changed() } }
fun StreamApp.setLock(c: Category, on: Boolean) { scope.launch { repo.dao.lock(Lock(c.profileId, c.kind, true, c.remoteId, on)); repo.changed() } }
fun StreamApp.setLock(i: Item, on: Boolean) { scope.launch { repo.dao.lockTitle(i, on); repo.changed() } }

/** Whether a title is locked, and what a press on its lock does. */
@Composable
fun rememberLock(item: Item): Pair<Boolean, () -> Unit> {
    val app = LocalApp.current
    val nav = LocalNav.current
    val dao = app.repo.dao
    val marked by remember(item.key) { dao.isLocked(item.profileId, item.kind, item.key) }.collectAsState(false)
    val stays = stringResource(R.string.category_locked)
    return marked to {
        app.withPin(nav) {
            app.scope.launch {
                if (marked && dao.isCategoryMarked(item.profileId, item.kind, item.categoryId)) app.notice.value = stays
                else app.setLock(item, !marked)
            }
        }
    }
}

@Composable
fun LockButton(m: ScreenMemory, item: Item) {
    val (on, press) = rememberLock(item)
    RoundButton(m, "lock", if (on) Ph.Lock else Ph.Unlock, stringResource(if (on) R.string.unlock else R.string.pin_lock_it), onClick = press)
}

/** Stands where a locked category would be. */
@Composable
fun Door(m: ScreenMemory, key: String, modifier: Modifier = Modifier, onFocus: () -> Unit = {}) {
    val nav = LocalNav.current
    Pill(m, key, stringResource(R.string.pin_enter), { nav.push(Route.Pin(false) {}) }, modifier, icon = Ph.Lock, onFocus = onFocus)
}

/** Keeps what is typed out of screenshots, recordings and casts. */
@Composable
fun Unseen() {
    val window = LocalActivity.current!!.window
    DisposableEffect(Unit) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

/** Asks for the PIN or, to [make] one, for a new one twice. Takes the number keys of a remote as well. */
@Composable
fun PinScreen(make: Boolean, onCancel: () -> Unit, onDone: () -> Unit) {
    Unseen()
    val locks = LocalApp.current.locks
    val scope = rememberCoroutineScope()
    val m = remember { ScreenMemory() }
    var typed by remember { mutableStateOf("") }
    var first by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var different by remember { mutableStateOf(false) }
    var left by remember { mutableStateOf<Int?>(null) }
    var wait by remember { mutableLongStateOf(0) }
    var tries by remember { mutableIntStateOf(0) }
    if (!make) LaunchedEffect(tries) { while (true) { wait = locks.waiting(); if (wait <= 0) break; delay(minOf(wait, 500)) } }

    fun check(pin: String) {
        busy = true
        scope.launch {
            if (!make) when (val e = locks.open(pin)) {
                Right -> onDone()
                is Wrong -> left = e.left
                is Wait -> { left = null; wait = e.ms }
            } else if (first == null) { first = pin; different = false }
            else if (first == pin) { if (locks.set(pin)) onDone() else onCancel() }
            else { first = null; different = true }
            typed = ""; busy = false; tries++
        }
    }
    fun type(d: Char) { if (!busy && wait <= 0 && typed.length < Locks.DIGITS) { typed += d; if (typed.length == Locks.DIGITS) check(typed) } }
    fun erase() { if (!busy) typed = typed.dropLast(1) }

    Box(
        Modifier.fillMaxSize().padding(horizontal = Side).onPreviewKeyEvent {
            val n = it.nativeKeyEvent.number.takeIf { c -> c in '0'..'9' }
            if (n == null && it.key != Key.Backspace) false
            else { if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) if (n != null) type(n) else erase(); true }
        },
        Alignment.Center,
    ) {
        Column(Modifier.widthIn(max = 360.dp).fillMaxWidth().glass(28.dp).padding(horizontal = 24.dp, vertical = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(if (!make) R.string.pin_enter else if (first == null) R.string.pin_new else R.string.pin_again), style = Type.row, textAlign = TextAlign.Center)
            Row(Modifier.padding(vertical = 14.dp).semantics { contentDescription = "${typed.length}/${Locks.DIGITS}" }, Arrangement.spacedBy(14.dp)) {
                repeat(Locks.DIGITS) { Box(Modifier.size(13.dp).border(2.dp, Ink.text, CircleShape).background(if (it < typed.length) Ink.text else Color.Transparent, CircleShape)) }
            }
            val note = when {
                wait > 0 -> stringResource(R.string.pin_wait, android.text.format.DateUtils.formatElapsedTime((wait + 999) / 1000))
                different -> stringResource(R.string.pin_different)
                left != null -> stringResource(R.string.pin_wrong, left!!)
                make -> stringResource(R.string.pin_forgotten)
                else -> null
            }
            if (note != null) Text(note, Modifier.padding(bottom = 14.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = Type.small, color = if (wait > 0 || different || left != null) Color(0xFFFF6961) else Ink.soft, textAlign = TextAlign.Center)
            LeftToRight { Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                for (line in listOf("123", "456", "789", "x0<")) Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    for (c in line) Focusable(m, "pin$c", { when (c) { 'x' -> onCancel(); '<' -> erase(); else -> type(c) } }, Modifier.weight(1f), initial = c == '1', scale = 1.04f, shape = corner(14.dp), ring = false, lift = false) { f ->
                        Box(Modifier.fillMaxWidth().height(if (Hand.touch) 54.dp else 44.dp).wash(if (f) Ink.hi else Color(0x24FFFFFF)), Alignment.Center) {
                            val ink = if (f) Ink.onHi else Ink.text
                            when (c) {
                                'x' -> Sign(Ph.Close, stringResource(R.string.cancel), 20.dp, ink)
                                '<' -> Sign(Ph.Erase, stringResource(R.string.delete), 22.dp, ink)
                                else -> Text("$c", style = Type.row, color = ink)
                            }
                        }
                    }
                }
            } }
        }
    }
}
