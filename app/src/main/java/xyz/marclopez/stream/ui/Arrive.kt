package xyz.marclopez.stream.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import xyz.marclopez.stream.R
import xyz.marclopez.stream.StreamApp
import xyz.marclopez.stream.share.Answer
import xyz.marclopez.stream.share.Handed
import xyz.marclopez.stream.share.Paired

/** What to do with something another device sends while this one is playing. */
enum class Arrival(val label: Int) { ASK(R.string.arrive_ask), ADD(R.string.arrive_add), REPLACE(R.string.arrive_replace) }

/** A screen that plays: [picks] is what multiview would need to go on with it, empty if it cannot, and [add] puts one more beside it. */
class Showing(val busy: () -> Boolean, val picks: () -> List<Pick>, val add: ((Pick) -> Unit)? = null)

/** The question on the TV. [choices] go from left to right; the first one is no. */
class Visit(val name: String, val title: String?, val choices: List<Arrival?>, first: Arrival) {
    var at by mutableIntStateOf(choices.indexOf(first).coerceAtLeast(1))
    val answer = CompletableDeferred<Arrival?>()
    val shownAt = System.currentTimeMillis()
}

/** What happens to something that arrives: [Arrival.ASK] stands for a question, either to the phone or on this screen. */
fun settle(busy: Boolean, room: Boolean, wish: Arrival): Arrival = when {
    !busy -> Arrival.REPLACE
    wish == Arrival.ADD && !room -> Arrival.ASK // nothing is thrown out without a yes
    else -> wish
}

private fun Route.pick(): Pick? = when (this) {
    is Route.Channel -> Pick(channel)
    is Route.Film -> Pick(item, null, startMs)
    is Route.Show -> Pick(series, episode, startMs)
    else -> null
}

/** Where Back leads from something that was sent here: to its own page, not to what played before. */
private fun Route.page(): Route? = when (this) {
    is Route.Channel -> Route.Station(channel, list)
    is Route.Film -> Route.Details(item)
    is Route.Show -> Route.Details(series)
    else -> null
}

/** On a TV: plays what [who] sends, after asking if something else is playing. */
suspend fun StreamApp.arrive(nav: Navigator, alerts: Alerts, what: Handed, who: Paired, route: Route): Answer = withContext(Dispatchers.Main) {
    val pick = route.pick() ?: return@withContext Answer.MISSING
    val shut = repo.dao.isShut(pick.item.profileId, pick.item.kind, pick.item.key)
    val now = showing?.takeIf { it.busy() }
    val room = now != null && now.picks().size in 1 until MULTI_MOST
    var how = settle(now != null, room, prefs.arrival)
    if (how == Arrival.ASK) {
        if (what.how == Handed.ASKS) return@withContext if (room) Answer.BUSY else Answer.FULL
        if (alerts.visit != null) return@withContext Answer.DECLINED
        val v = Visit(who.name, pick.item.title.takeIf { !shut }, listOfNotNull(Arrival.REPLACE, Arrival.ADD.takeIf { room }).let { listOf(null) + it }, if (what.how == Handed.BESIDE) Arrival.ADD else Arrival.REPLACE)
        alerts.visit = v
        // An older phone does not wait as long.
        how = try { withTimeoutOrNull(if (what.how.isEmpty()) 18_000L else 60_000L) { v.answer.await() } } finally { alerts.visit = null } ?: return@withContext Answer.DECLINED
    }
    // The phone lets go of its stream first: many accounts allow only one.
    scope.launch(Dispatchers.Main) {
        delay(1200)
        resting = false
        val here = showing?.takeIf { how == Arrival.ADD }
        val beside = here?.picks().orEmpty()
        if (here == null || beside.isEmpty()) { nav.reset(Route.Main); route.page()?.let(nav::push); nav.push(route) }
        // Something locked goes the long way, past the PIN.
        else if (here.add != null && !shut) here.add.invoke(pick)
        else nav.replaceTop(Route.Multi(beside + pick))
    }
    Answer.PLAYING
}

@Composable
fun BoxScope.VisitCard(v: Visit) = Appear(v, dy = (-16).dp, modifier = Modifier.align(Alignment.TopCenter).padding(top = 28.dp)) {
    Column(Modifier.widthIn(max = 700.dp).glass(tone = .7f).padding(horizontal = 24.dp, vertical = 18.dp)) {
        Text(stringResource(R.string.arrive_wants, v.name), style = Type.label, color = Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (v.title != null) Text(v.title, Modifier.padding(top = 3.dp), style = Type.row, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.padding(top = 14.dp), Arrangement.spacedBy(10.dp)) {
            v.choices.forEachIndexed { i, c ->
                val on = i == v.at
                Text(stringResource(c?.label ?: R.string.cancel), Modifier.clip(CircleShape).wash(if (on) Ink.hi else Color(0x24FFFFFF)).clickable { v.answer.complete(c) }.padding(horizontal = 18.dp, vertical = 9.dp), style = Type.label, color = if (on) Ink.onHi else Ink.text, maxLines = 1)
            }
        }
    }
}
