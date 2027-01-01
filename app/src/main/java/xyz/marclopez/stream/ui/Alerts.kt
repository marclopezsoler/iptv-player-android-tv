package xyz.marclopez.stream.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import xyz.marclopez.stream.Bell
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.marclopez.stream.due
import xyz.marclopez.stream.nextBell
import xyz.marclopez.stream.R
import xyz.marclopez.stream.StreamApp
import xyz.marclopez.stream.catalog.Item
import xyz.marclopez.stream.catalog.Profile
import xyz.marclopez.stream.catalog.Programme
import xyz.marclopez.stream.catalog.Reminder
import xyz.marclopez.stream.catalog.own
import xyz.marclopez.stream.catalog.sourceOf
import xyz.marclopez.stream.EARLY
import xyz.marclopez.stream.LATER
import xyz.marclopez.stream.files.Kept
import xyz.marclopez.stream.files.KeptState
import xyz.marclopez.stream.source.Kind
import java.util.Locale

/** An amount like "10 min", in the viewer's language. */
fun unit(n: Int, of: MeasureUnit): String = MeasureFormat.getInstance(Locale.getDefault(), MeasureFormat.FormatWidth.SHORT).format(Measure(n, of))
fun minutes(n: Int) = unit(n, MeasureUnit.MINUTE)

/** A length like "1 min, 30 sec", in the viewer's language. */
fun span(secs: Int): String {
    val parts = listOfNotNull(Measure(secs / 60, MeasureUnit.MINUTE).takeIf { secs >= 60 }, Measure(secs % 60, MeasureUnit.SECOND).takeIf { secs % 60 > 0 })
    return MeasureFormat.getInstance(Locale.getDefault(), MeasureFormat.FormatWidth.SHORT).formatMeasures(*parts.toTypedArray())
}

/** The next longer choice after what is left, or none after the longest. */
fun nextSleep(left: Int): Int = listOf(15, 30, 45, 60, 90, 120).firstOrNull { it > left } ?: 0

/** The programme starting soon and the sleep timer's last minute. Both take keys before the screen below does. */
class Alerts(private val app: StreamApp, private val nav: Navigator, private val scope: CoroutineScope) {
    var due by mutableStateOf<Reminder?>(null)
    /** Something locked: shown without its name. */
    var veiled by mutableStateOf(false)
    var shownAt = 0L
    /** Another device wants to play something here. */
    var visit by mutableStateOf<Visit?>(null)
    var sleepy by mutableStateOf(false)
    private var swallow: Key? = null

    fun key(e: KeyEvent, rtl: Boolean): Boolean {
        if (e.type == KeyEventType.KeyUp) return (swallow == e.key).also { if (it) swallow = null }
        if (e.key == swallow) return true // still held
        app.resting = false
        if (sleepy) { sleepy = false; app.sleepAt = null; swallow = e.key; return true }
        val ok = e.key == Key.DirectionCenter || e.key == Key.Enter
        visit?.let { v ->
            val by = when (e.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; Key.DirectionUp, Key.DirectionDown -> 0; else -> null }
            if (by != null) { v.at = (v.at + if (rtl) -by else by).coerceIn(v.choices.indices); return true }
            if (ok && (e.nativeKeyEvent.repeatCount > 0 || System.currentTimeMillis() - v.shownAt < 1200)) return false
            if (!ok && e.key != Key.Back) return false
            swallow = e.key
            v.answer.complete(if (ok) v.choices[v.at] else null)
            return true
        }
        val r = due ?: return false
        // It may have appeared in the very moment OK was pressed for something else.
        if (ok && System.currentTimeMillis() - shownAt < 1200) return false
        if (!ok && e.key != Key.Back) return false
        due = null; swallow = e.key
        if (ok) open(r)
        return true
    }

    fun touched() { app.resting = false; if (sleepy) { sleepy = false; app.sleepAt = null } }

    fun open(r: Reminder) {
        due = null
        scope.launch {
            val item = app.repo.dao.item(sourceOf(r.profile), Kind.LIVE, r.channel) ?: return@launch
            val to = Route.Channel(item, app.repo.dao.channels(item.profileId, item.categoryId))
            if (nav.top.route.video) nav.replaceTop(to) else nav.push(to)
        }
    }
}

@Composable
fun rememberAlerts(app: StreamApp, nav: Navigator, profile: Profile?): Alerts {
    val scope = rememberCoroutineScope()
    val alerts = remember { Alerts(app, nav, scope) }
    val rows by app.reminders.collectAsState()
    val list = if (Hand.touch) rows.filter(app.diary::rings) else rows
    LaunchedEffect(list, profile?.own, app.prefs.closed, app.prefs.told, app.seen) {
        // On a phone nobody would see the card then. The phone's own message may do it meanwhile.
        if (app.prefs.closed || Hand.touch && !app.seen) return@LaunchedEffect
        while (true) {
            val now = System.currentTimeMillis()
            val next = due(list, profile?.own, app.prefs.told, now).firstOrNull()
            if (next == null) { delay(((nextBell(list, profile?.own, app.prefs.told, now) ?: break) - now).coerceIn(1, 30_000)); continue }
            alerts.veiled = app.repo.dao.isShut(sourceOf(next.profile), Kind.LIVE, next.channel)
            alerts.due = next; alerts.shownAt = now
            app.prefs.tell(next) // starts this over with the rest
            break
        }
    }
    LaunchedEffect(alerts.due) { if (alerts.due != null) { delay(60_000); alerts.due = null } }
    LaunchedEffect(app.sleepAt) {
        alerts.sleepy = false
        val at = app.sleepAt ?: return@LaunchedEffect
        while (at - 60_000 > System.currentTimeMillis()) delay(minOf(at - 60_000 - System.currentTimeMillis(), 30_000).coerceAtLeast(1))
        alerts.sleepy = true
        delay(maxOf(0, at - System.currentTimeMillis()))
        app.resting = true
        xyz.marclopez.stream.RadioService.pause() // with the screen off nothing is taken down yet
        while (nav.stack.size > 1 && nav.top.route.video) nav.pop()
        app.sleepAt = null
    }
    return alerts
}

/** Sets a reminder or takes it back. On a phone with calendars turned on it asks where to instead, unless the channel must not get into one. */
@Composable
fun rememberRemind(): (Item, Programme) -> Unit {
    val app = LocalApp.current; val nav = LocalNav.current
    val reminded = stringResource(if (Hand.touch) R.string.reminder_told else R.string.reminder_set); val forgotten = stringResource(R.string.reminder_off)
    val viewer = LocalProfile.current.viewer; val kid = LocalKid.current
    val remindMe = stringResource(R.string.remind); val recordIt = stringResource(R.string.record);
    val planned = stringResource(R.string.record_planned); val off = stringResource(R.string.record_off); val single = stringResource(R.string.record_one); val nowhere = stringResource(R.string.save_nowhere)
    return { c, x ->
        val r = Reminder(own(c.profileId, viewer), c.key, c.title, x.title, x.start)
        fun remind() = app.scope.launch {
            if (Hand.touch && app.diary.on.isNotEmpty() && app.repo.mayShow(c)) withContext(Dispatchers.Main) { nav.push(Route.Remind(r)) }
            else app.notice.value = if (app.repo.remind(r)) reminded else forgotten
        }
        fun record(on: Kept?) = app.scope.launch {
            app.notice.value = if (on != null) { app.keeper.remove(on); off } else if (!app.keeper.record(c, x.title, x.start - EARLY, x.stop + LATER)) nowhere
                else if (app.repo.profile(c.profileId)?.maxConnections == 1) "$planned $single" else planned
        }
        app.scope.launch {
            // What may not be shown to everybody is not kept in a file either.
            if (kid || !app.repo.mayShow(c)) { remind(); return@launch }
            val set = app.repo.dao.reminderRows(r.profile).any { it.key == r.key }
            val on = app.keeper.rows.value.find { it.recording && it.source == c.profileId && it.key == c.key && it.start == x.start - EARLY && it.state == KeptState.WAITING }
            val options = listOf(Option("bell", if (set) "$remindMe  ✓" else remindMe), Option("record", if (on != null) "$recordIt  ✓" else recordIt))
            withContext(Dispatchers.Main) { nav.push(Route.Choose(x.title, options, "", note = meta(c.title, clock(x.start) + " – " + clock(x.stop))) { if (it == "bell") remind() else record(on) }) }
        }
    }
}

/** Asks once, as soon as there is a reminder, to be allowed to tell about it. Not over a film. */
@Composable
fun BellPermission(app: StreamApp, nav: Navigator, profile: Profile?) {
    val list by app.reminders.collectAsState()
    val title = stringResource(R.string.reminders); val text = stringResource(R.string.exact_ask); val yes = stringResource(R.string.settings)
    fun exact() {
        if (Build.VERSION.SDK_INT < 31 || Bell.exact(app)) return
        nav.push(Route.Ask(text, yes, title = title, ringing = true) {
            try { app.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${app.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: ActivityNotFoundException) { }
        })
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) exact() }
    val wanted = !app.prefs.bellAsked && !app.prefs.closed && app.seen && !nav.top.route.video && nav.top.route !is Route.Remind && list.any { app.diary.rings(it) && it.profile == profile?.own && it.start > System.currentTimeMillis() }
    LaunchedEffect(wanted) {
        if (!wanted) return@LaunchedEffect
        app.prefs.bellAsked = true
        if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else exact()
    }
}

@Composable
fun BoxScope.AlertCards(a: Alerts) {
    if (a.sleepy) Toast(stringResource(R.string.sleep_soon), Modifier.align(Alignment.BottomCenter))
    a.visit?.let { return VisitCard(it) }
    a.due?.let { r ->
        Appear(r, dy = (-16).dp, modifier = Modifier.align(Alignment.TopCenter).padding(top = 28.dp)) {
            Row(Modifier.then(if (Hand.touch) Modifier.safeDrawingPadding().padding(horizontal = 16.dp).clickable { a.open(r) } else Modifier).widthIn(max = 620.dp).glass(tone = .6f).padding(horizontal = 22.dp, vertical = 14.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                Sign(Ph.BellOn, null, 24.dp, Ink.text)
                Column(Modifier.weight(1f, fill = false)) {
                    Text(if (a.veiled) stringResource(R.string.reminder_private) else r.title, style = Type.row, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(meta(clock(r.start), r.name.takeIf { !a.veiled }), style = Type.label, color = Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!Hand.touch) Text(stringResource(R.string.reminder_keys), Modifier.padding(top = 4.dp), style = Type.small, color = Ink.soft)
                }
                if (Hand.touch) Mover(Ph.Close) { a.due = null }
            }
        }
    }
}
