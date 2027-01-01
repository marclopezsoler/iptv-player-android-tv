package xyz.marclopez.stream.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import xyz.marclopez.stream.*
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.Item
import xyz.marclopez.stream.catalog.Programme
import xyz.marclopez.stream.share.Outcome

/** Everything a record button does, wherever it is: plan, ask until when and on which device, stop, take back. */
class Taping(private val app: StreamApp, private val nav: Navigator) {
    private fun text(id: Int, vararg a: Any) = app.spoken().getString(id, *a)
    private fun show(r: Route) { app.scope.launch(Dispatchers.Main) { nav.push(r) } }

    /** Which device is to record. Without another one that answers there is nothing to ask. */
    fun where(c: Item, title: String, then: (String?) -> Unit) { app.scope.launch {
        val others = app.plans.othersNow(c.profileId)
        if (others.isEmpty()) then(null)
        else show(Route.Choose(text(R.string.record_where), listOf(Option("", text(R.string.place_this))) + others.map { Option(it.id, it.name) }, "", note = title) { k -> then(k.ifEmpty { null }) })
    } }

    /** Records on [device], or here. Returns whether it will, and says how it went. */
    suspend fun add(device: String?, c: Item, title: String, start: Long, stop: Long): Boolean {
        val single = app.repo.profile(c.profileId)?.maxConnections == 1
        if (device == null) {
            val done = app.keeper.record(c, title, start, stop)
            app.notice.value = if (!done) text(R.string.save_nowhere) else text(if (start <= System.currentTimeMillis()) R.string.record_started else R.string.record_planned) + if (single) " " + text(R.string.record_one) else ""
            return done
        }
        val name = app.nearby.trusted.find { it.id == device }?.name.orEmpty()
        val how = app.plans.add(device, c, title, start, stop)
        app.notice.value = when (how) {
            Outcome.DONE -> text(R.string.record_there, name) + if (single) " " + text(R.string.record_there_one) else ""
            Outcome.UNKNOWN -> text(R.string.record_unknown, name)
            Outcome.NOWHERE -> text(R.string.save_nowhere)
            null -> text(R.string.record_silent, name)
        }
        return how == Outcome.DONE
    }

    fun cancel(x: Planned) { app.scope.launch { app.notice.value = if (app.plans.cancel(x)) text(if (x.running) R.string.record_stopped else R.string.record_off) else text(R.string.record_silent, x.where) } }

    /** The button of a programme. One that only lies within a longer recording is not ended by it. */
    fun press(c: Item, x: Programme) {
        val on = app.plans.all.value.of(c.profileId, c.key, x)
        if (on != null) return if (on.isFor(x)) cancel(on) else nav.push(Route.Kept)
        where(c, meta(x.title, c.title, clock(x.start))) { d -> app.scope.launch { add(d, c, x.title, x.start - EARLY, x.stop + LATER) } }
    }

    /** The button of a channel: what is on now. */
    fun press(c: Item) {
        app.plans.all.value.on(c.profileId, c.key)?.takeIf { it.running }?.let { return cancel(it) }
        app.scope.launch {
            val now = System.currentTimeMillis()
            val on = withTimeoutOrNull(1500) { app.repo.profile(c.profileId)?.let { app.repo.guide(it, c, now, now + 1) }?.firstOrNull { it.start <= now && it.stop > now } }
            val options = listOfNotNull(on?.let { Option("end", text(R.string.record_until, clock(it.stop))) }) + listOf(30, 60, 120, 180).map { Option("$it", minutes(it)) }
            show(Route.Choose(text(R.string.record), options, options.first().key, note = meta(c.title, on?.title)) { k ->
                val until = if (k == "end") on!!.stop + LATER else System.currentTimeMillis() + k.toInt() * 60_000L
                where(c, meta(on?.title, c.title)) { d -> app.scope.launch { add(d, c, on?.title ?: c.title, System.currentTimeMillis(), until) } }
            })
        }
    }
}

@Composable
fun rememberTaping(): Taping { val app = LocalApp.current; val nav = LocalNav.current; return remember(nav) { Taping(app, nav) } }

/** Every recording planned or running, on any device. */
@Composable
fun rememberPlans(): List<Planned> = LocalApp.current.plans.all.collectAsState().value

/** Not for a child, and nothing that is locked or hidden: a file can be opened by anybody. */
@Composable
fun mayRecord(c: Item?): Boolean {
    val app = LocalApp.current; val kid = LocalKid.current
    val may by produceState(false, c?.key, c?.profileId) { value = c != null && app.repo.mayShow(c) }
    return may && !kid
}

/** What to say about one: until when, or from when, and where. */
@Composable
fun planText(x: Planned): String = if (x.running) meta(stringResource(R.string.kept_recording), stringResource(R.string.record_until, clock(x.stop)), x.where)
    else meta(stringResource(R.string.record_will), dayClock(x.start, minuteClock()) + " – " + clock(x.stop), x.where)

/** Beside what will be recorded: red while it is. */
@Composable
fun PlanSign(x: Planned, size: Dp = 15.dp, lit: Boolean = false) = Sign(Ph.Record, stringResource(if (x.running) R.string.kept_recording else R.string.record_will), size, if (x.running || !lit) Ink.live else Ink.onHi)

/** The record button at the end of a row. On a TV it is reached by going on past the row. */
@Composable
fun RecordButton(m: ScreenMemory, key: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val label = stringResource(if (on) R.string.record_cancel else R.string.record)
    if (Hand.touch) Box(modifier.pointedAt(key, false).size(44.dp).clip(CircleShape).clickable(onClick = onClick), Alignment.Center) { Sign(Ph.Record, label, 20.dp, if (on) Ink.live else Ink.soft) }
    else Box(modifier) { RoundButton(m, key, Ph.Record, label, small = true, tint = Ink.live.takeIf { on }, onClick = onClick) }
}
