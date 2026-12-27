package app.finestra.tv.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.finestra.tv.R
import app.finestra.tv.catalog.*
import app.finestra.tv.source.Kind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

private const val HALF = 1_800_000L
private const val SPAN = 6 * HALF
private const val DAY = 86_400_000L
private const val ROWS = 7

/** The whole grid is one focus target with its own cursor: moving never scrolls or refocuses hundreds of nodes. */
@Composable
fun GuideScreen(m: ScreenMemory, category: String?) {
    val app = LocalApp.current
    val repo = app.repo
    val nav = LocalNav.current
    val p = LocalProfile.current
    val now = minuteClock()
    val channels by loaded(m, "channels") {
        if (category == null) repo.dao.favourites(p.id, Kind.LIVE).first().ifEmpty { repo.page(p.id, Kind.LIVE, null, Sort.TITLE, 0, 200) }
        else { repo.dao.opened(p.id, Kind.LIVE, category, now); repo.dao.channels(p.id, category) }
    }
    val list = channels ?: return Loader()
    if (list.isEmpty()) return Message(stringResource(R.string.empty_section))
    var row by remember { mutableIntStateOf(m.values["row"] as Int? ?: 0) }
    var cursor by remember { mutableLongStateOf(m.values["cursor"] as Long? ?: now) }
    var left by remember { mutableLongStateOf(m.values["left"] as Long? ?: (now - now % HALF)) }
    val top = (row - ROWS / 2).coerceIn(0, maxOf(0, list.size - ROWS))
    val visible = list.subList(top, minOf(list.size, top + ROWS))
    val guides = remember { mutableStateMapOf<String, List<Programme>>().apply { @Suppress("UNCHECKED_CAST") (m.values["guides"] as Map<String, List<Programme>>?)?.let { putAll(it) } } }
    // Playlist guides arrive in one download, so a newly opened category may need it now.
    LaunchedEffect(Unit) {
        if (p.login != Login.XTREAM && list.take(20).all { repo.guide(p, it, now, now + HALF).isEmpty() }) { repo.refreshGuide(p.id, force = true); guides.clear() }
    }
    LaunchedEffect(top, guides.isEmpty()) {
        delay(150)
        for (c in visible) if (c.key !in guides) guides[c.key] = repo.guide(p, c, now - 3 * DAY, now + 3 * DAY, whole = true)
        m.values["guides"] = guides.toMap()
    }
    fun at(r: Int, t: Long) = guides[list[r].key]?.firstOrNull { it.start <= t && it.stop > t }
    fun show(t: Long) {
        cursor = t.coerceIn(now - 3 * DAY, now + 3 * DAY)
        if (cursor < left || cursor >= left + SPAN - HALF) left = cursor - cursor % HALF - if (cursor < left) 2 * HALF else HALF
        m.values["cursor"] = cursor; m.values["left"] = left
    }
    val selected = at(row, cursor)
    val channel = list[row]
    val focus = remember { FocusRequester() }
    focus.once { true }
    // The grid jumps to its new place at once and then slides there from where it was.
    val was = remember { longArrayOf(left, top.toLong()) }
    val side = slip(left) { ((left - was[0]).toFloat() / HALF).also { was[0] = left } }
    val rise = slip(top) { (top - was[1]).toFloat().also { was[1] = top.toLong() } }
    val named by loaded(m, "name") { repo.dao.categoriesOnce(p.id, Kind.LIVE).find { it.remoteId == category } }
    Crumbs(stringResource(R.string.live), stringResource(R.string.guide), named?.label(), at = row + 1, of = list.size)
    Column(
        Modifier.fillMaxSize().focusRequester(focus).onKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
            when (e.key) {
                Key.DirectionUp -> if (row > 0) { row--; m.values["row"] = row }
                Key.DirectionDown -> if (row < list.lastIndex) { row++; m.values["row"] = row }
                Key.DirectionRight -> show(selected?.stop ?: (cursor + HALF))
                Key.DirectionLeft -> show((selected?.start ?: cursor) - 1)
                Key.DirectionCenter, Key.Enter -> when {
                    selected == null || (selected.start <= now && selected.stop > now) -> nav.push(Route.Channel(channel, list))
                    selected.stop <= now && channel.archiveDays > 0 && p.login == Login.XTREAM -> nav.push(Route.Past(channel, selected))
                }
                else -> return@onKeyEvent false
            }
            true
        }.focusable().padding(start = Side, end = Side, top = 56.dp),
    ) {
        Column(Modifier.height(100.dp)) {
            Text(selected?.title ?: channel.title, style = Type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(meta(channel.title, selected?.let { clock(it.start) + " – " + clock(it.stop) }), style = Type.label, color = Ink.soft)
            Spacer(Modifier.height(6.dp))
            Text(selected?.desc ?: "", style = Type.body, color = Ink.soft, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val names = 160.dp
            val perHalf = (maxWidth - names) / 6
            Column {
                Row(Modifier.height(26.dp).padding(start = names)) { for (i in 0 until 6) Text(clock(left + i * HALF), Modifier.width(perHalf), style = Type.small, color = Ink.soft) }
                visible.forEachIndexed { n, c ->
                    val here = top + n == row
                    Row(Modifier.fillMaxWidth().height(46.dp).graphicsLayer { translationY = rise.value * 46.dp.toPx() }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Words(c.title, Modifier.width(names).padding(end = 10.dp), style = Type.label, color = if (here) Ink.text else Ink.soft)
                        Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(6.dp)).graphicsLayer { translationX = side.value * perHalf.toPx() }) {
                            val inView = guides[c.key].orEmpty().filter { it.stop > left && it.start < left + SPAN }
                            if (c.key !in guides) Placeholders(660.dp, 42.dp, 1)
                            else if (inView.isEmpty()) Cell(stringResource(R.string.no_guide), here, false, Modifier.fillMaxWidth())
                            for (x in inView) {
                                val a = maxOf(x.start, left); val b = minOf(x.stop, left + SPAN)
                                Cell(x.title, here && x === selected, x.start <= now && x.stop > now, Modifier.offset(x = perHalf * ((a - left).toFloat() / HALF)).width(perHalf * ((b - a).toFloat() / HALF)))
                            }
                        }
                    }
                }
            }
            if (now in left..(left + SPAN)) Box(Modifier.offset(x = names + perHalf * ((now - left).toFloat() / HALF), y = 24.dp).width(2.dp).height(46.dp * visible.size).background(Ink.live))
        }
    }
}

@Composable
private fun slip(on: Any, by: () -> Float): Animatable<Float, *> {
    val before = remember { arrayOfNulls<Animatable<Float, *>>(1) }
    val at = remember(on) { Animatable(by() + ((before[0]?.value as Float?) ?: 0f)).also { before[0] = it } }
    LaunchedEffect(on) { at.animateTo(0f, Follow) }
    return at
}

@Composable
private fun Cell(text: String, selected: Boolean, current: Boolean, modifier: Modifier) {
    val shape = RoundedCornerShape(6.dp)
    Box(modifier.fillMaxHeight().padding(end = 3.dp).clip(shape).wash(if (selected) Color.White else if (current) Ink.lit else Ink.raised).border(1.dp, Ink.edge, shape).padding(horizontal = 9.dp), Alignment.CenterStart) {
        Words(text, style = Type.small, color = if (selected) Color.Black else if (current) Ink.text else Ink.soft)
    }
}
