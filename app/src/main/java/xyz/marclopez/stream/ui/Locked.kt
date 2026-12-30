package xyz.marclopez.stream.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.Login
import xyz.marclopez.stream.source.Kind

val Kind.label get() = when (this) { Kind.MOVIE -> R.string.films; Kind.SERIES -> R.string.series; Kind.LIVE -> R.string.live }

/** Everything locked in this profile, and the PIN itself. */
@Composable
fun LockedScreen(m: ScreenMemory) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val p = LocalProfile.current
    val dao = app.repo.dao
    val categories = remember { dao.markedCategories(p.id) }.kept(m, "categories").value ?: return Loader()
    val titles = remember { dao.lockedTitles(p.id) }.kept(m, "titles").value ?: return Loader()
    val off = stringResource(R.string.pin_off); val ask = stringResource(R.string.pin_off_ask); val hidden = stringResource(R.string.hidden)
    Beside({
        Column(if (Hand.phone) Modifier.padding(top = 14.dp, bottom = 6.dp) else Modifier.width(300.dp).padding(top = 60.dp, end = 30.dp)) {
            Text(stringResource(R.string.locked), Modifier.padding(bottom = 14.dp), style = Type.title)
            Pill(m, "now", stringResource(R.string.lock_now), { app.shut(nav) }, icon = Ph.Lock, initial = true)
        }
    }) { rest ->
        Pivoted(.4f) {
            LazyColumn(rest, m.list("list"), contentPadding = PaddingValues(vertical = if (Hand.phone) 4.dp else 40.dp, horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                heading("c", R.string.pin_categories, true)
                items(categories, key = { "c/${it.kind}/${it.remoteId}" }) { c ->
                    Line(m, "c/${c.kind}/${c.remoteId}", c.label(), meta(stringResource(c.kind.label), hidden.takeIf { c.hidden }), { nav.push(if (c.kind == Kind.LIVE) Route.Guide(c.remoteId) else Route.All(c.kind, c)) }) { app.setLock(c, false) }
                }
                items(if (p.login == Login.FREE) listOf(Kind.LIVE) else Kind.entries, key = { "edit/$it" }) { k -> Setting(m, "edit/$k", stringResource(R.string.edit_categories), null, stringResource(k.label)) { nav.push(Route.Categories(k)) } }
                heading("t", R.string.pin_titles, titles.isNotEmpty())
                items(titles, key = { "t/${it.kind}/${it.key}" }) { i ->
                    Line(m, "t/${i.kind}/${i.key}", i.title, stringResource(i.kind.label), { if (i.kind == Kind.LIVE) app.scope.launch(Dispatchers.Main) { nav.push(dao.resume(i)) } else nav.push(Route.Details(i)) }) { app.setLock(i, false) }
                }
                heading("p", R.string.pin_lock, true)
                item(key = "change") { Setting(m, "change", stringResource(R.string.pin_change), null) { nav.push(Route.Pin(true) {}) } }
                item(key = "off") { Setting(m, "off", off, null) { nav.push(Route.Ask(ask, off, title = off, unlocking = true) { app.scope.launch(Dispatchers.Main) { if (app.locks.remove()) nav.pop() } }) } }
            }
        }
    }
}

private fun LazyListScope.heading(key: String, text: Int, shown: Boolean) {
    if (shown) item(key = "head/$key") { Text(stringResource(text), Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp), style = Type.row) }
}

@Composable
private fun Line(m: ScreenMemory, key: String, name: String, about: String, onOpen: () -> Unit, onUnlock: () -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Focusable(m, key, onOpen, Modifier.weight(1f), scale = 1.02f, lift = false) { focused ->
            Row(Modifier.fillMaxWidth().wash(if (focused) Ink.lit else Ink.raised).padding(horizontal = 18.dp, vertical = 11.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f), style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(about, style = Type.small, color = Ink.soft)
            }
        }
        RoundButton(m, "$key/open", Ph.Unlock, stringResource(R.string.unlock), onClick = onUnlock)
    }
