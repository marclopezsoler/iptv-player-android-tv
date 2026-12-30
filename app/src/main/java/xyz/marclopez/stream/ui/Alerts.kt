package xyz.marclopez.stream.ui

import androidx.compose.foundation.clickable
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.marclopez.stream.R
import xyz.marclopez.stream.StreamApp
import xyz.marclopez.stream.catalog.Profile
import xyz.marclopez.stream.catalog.Reminder
import xyz.marclopez.stream.source.Kind
import java.util.Locale

private const val AHEAD = 5 * 60_000L

/** Minutes until the sleep timer ends, in the viewer's language. */
fun minutes(n: Int): String = MeasureFormat.getInstance(Locale.getDefault(), MeasureFormat.FormatWidth.SHORT).format(Measure(n, MeasureUnit.MINUTE))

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
    var sleepy by mutableStateOf(false)
    private var swallow: Key? = null

    fun key(e: KeyEvent): Boolean {
        if (e.type == KeyEventType.KeyUp) return (swallow == e.key).also { if (it) swallow = null }
        if (e.key == swallow) return true // still held
        app.resting = false
        if (sleepy) { sleepy = false; app.sleepAt = null; swallow = e.key; return true }
        val r = due ?: return false
        val ok = e.key == Key.DirectionCenter || e.key == Key.Enter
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
            val item = app.repo.dao.item(r.profile, Kind.LIVE, r.channel) ?: return@launch
            val to = Route.Channel(item, app.repo.dao.channels(item.profileId, item.categoryId))
            if (nav.top.route.video) nav.replaceTop(to) else nav.push(to)
        }
    }
}

@Composable
fun rememberAlerts(app: StreamApp, nav: Navigator, profile: Profile?): Alerts {
    val scope = rememberCoroutineScope()
    val alerts = remember { Alerts(app, nav, scope) }
    val list = app.prefs.reminders
    LaunchedEffect(list, profile?.id, app.prefs.closed) {
        if (app.prefs.closed) return@LaunchedEffect
        while (true) {
            val now = System.currentTimeMillis()
            val next = list.filter { it.profile == profile?.id && it.start > now - 2 * 60_000 }.minByOrNull { it.start } ?: break
            if (next.start - AHEAD <= now) {
                alerts.veiled = app.repo.dao.isShut(next.profile, Kind.LIVE, next.channel)
                alerts.due = next; alerts.shownAt = now
                app.prefs.reminders = list - next // starts this over with the rest
                break
            }
            delay(minOf(next.start - AHEAD - now, 30_000))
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
        while (nav.stack.size > 1 && nav.top.route.video) nav.pop()
        app.sleepAt = null
    }
    return alerts
}

@Composable
fun BoxScope.AlertCards(a: Alerts) {
    if (a.sleepy) Toast(stringResource(R.string.sleep_soon), Modifier.align(Alignment.BottomCenter))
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
