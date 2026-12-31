package xyz.marclopez.stream.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import xyz.marclopez.stream.R
import xyz.marclopez.stream.PHONE
import xyz.marclopez.stream.told
import xyz.marclopez.stream.catalog.Item
import xyz.marclopez.stream.catalog.Reminder
import xyz.marclopez.stream.catalog.Viewer
import xyz.marclopez.stream.catalog.nameKey
import xyz.marclopez.stream.catalog.listName

/** A card near the top, clear of the keyboard. */
@Composable
private fun Card(title: String, about: String?, lines: Int = 1, content: @Composable ColumnScope.() -> Unit) = Box(Modifier.fillMaxSize().padding(horizontal = Side)) {
    Column(Modifier.align(Alignment.TopCenter).padding(top = if (Hand.phone) 14.dp else 76.dp, bottom = 24.dp).widthIn(max = 420.dp).fillMaxWidth().glass(28.dp).padding(18.dp)) {
        Text(title, Modifier.padding(horizontal = 6.dp), style = Type.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (about != null) Text(about, Modifier.padding(start = 6.dp, end = 6.dp, top = 3.dp), style = Type.label, color = Ink.soft, maxLines = lines, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(12.dp))
        content()
    }
}

@Composable
private fun Entry(m: ScreenMemory, key: String, icon: ImageVector, name: String, value: String?, on: Boolean?, initial: Boolean, note: String? = null, onClick: () -> Unit) =
    Focusable(m, key, onClick, scale = 1f, shape = corner(14.dp), ring = false, initial = initial, lift = false) { focused ->
        val ink = if (focused) Ink.onHi else Ink.text
        Row(Modifier.fillMaxWidth().wash(if (focused) Ink.hi else Color(0x00FFFFFF)).padding(horizontal = 14.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            Sign(icon, null, 22.dp, ink)
            Column(Modifier.padding(horizontal = 14.dp).weight(1f)) {
                Text(name, style = Type.label, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (note != null) Text(note, Modifier.padding(top = 2.dp), style = Type.small, color = if (focused) Color(0xB30B0B0D) else Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (value != null) Text(value, style = Type.label, color = ink)
            if (on == true) Sign(Ph.Check, stringResource(R.string.on), 20.dp, ink)
        }
    }

/** The viewer's own lists: with an [item], to put it in or take it out; without one, to rename or delete them. */
@Composable
fun ListsScreen(m: ScreenMemory, item: Item?) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val p = LocalProfile.current
    val dao = app.repo.dao
    val lists by remember { dao.lists(p.own) }.kept(m, "lists")
    val all by remember { dao.listed(p.own) }.kept(m, "all")
    val within by remember { if (item == null) kotlinx.coroutines.flow.flowOf(emptyList()) else dao.listsWith(p.own, item.kind, item.key) }.kept(m, "within")
    val have = lists ?: return
    val inside = within ?: return
    Card(stringResource(if (item == null) R.string.my_lists else R.string.add_to_list), item?.title) {
        LazyColumn(Modifier.weight(1f, fill = false), m.list("lists"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(have, key = { it.id }) { l ->
                Entry(m, "l${l.id}", Ph.List, l.name, if (item == null) "${all.orEmpty().count { it.listId == l.id }}" else null, l.id in inside, l === have.first()) {
                    if (item == null) nav.push(Route.Naming(l)) else app.scope.launch { app.repo.toggleListed(l.id, item.kind, item.key) }
                }
            }
            item(key = "new") { Entry(m, "new", Ph.Add, stringResource(R.string.new_list), null, null, have.isEmpty()) { nav.push(Route.Naming(item = item)) } }
        }
    }
}

/** Where this phone tells about a reminder. Each place is turned on or off by itself; without any, the reminder is gone. */
@Composable
fun RemindScreen(m: ScreenMemory, r: Reminder) {
    val app = LocalApp.current
    val rows by app.reminders.collectAsState()
    val set = rows.any { it.told == r.told }
    val at = if (set) app.diary.places(r) else emptySet()
    fun press(place: String) { app.scope.launch { app.diary.toggle(r, place) } }
    Card(stringResource(R.string.remind_where), meta(r.title.ifEmpty { r.name }, clock(r.start))) {
        LazyColumn(Modifier.weight(1f, fill = false), m.list("places"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item(key = PHONE) { Entry(m, PHONE, Ph.Bell, stringResource(R.string.remind_phone), null, PHONE in at, true) { press(PHONE) } }
            items(app.diary.on, key = { it.id }) { x -> Entry(m, "c${x.id}", Ph.Guide, x.name, null, "${x.id}" in at, false, app.diary.about(x)) { press("${x.id}") } }
        }
    }
}

/** The calendars of the phone, each with the service and the account it belongs to. */
@Composable
fun CalendarsScreen(m: ScreenMemory) {
    val app = LocalApp.current; val prefs = app.prefs
    val all by loaded(m, "calendars") { app.diary.calendars() }
    val have = all ?: return
    Card(stringResource(R.string.calendar_title), stringResource(R.string.calendar_note), 6) {
        LazyColumn(Modifier.weight(1f, fill = false), m.list("calendars"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(have, key = { it.id }) { x ->
                val on = prefs.calendars.any { it.id == x.id }
                Entry(m, "c${x.id}", Ph.Guide, x.name, null, on, x === have.first(), app.diary.about(x)) {
                    // Those of an account that is gone are let go of here.
                    prefs.calendars = have.filter { h -> if (h.id == x.id) !on else prefs.calendars.any { it.id == h.id } }
                    app.scope.launch { app.diary.keep() }
                }
            }
        }
    }
}

@Composable
fun NamingScreen(m: ScreenMemory, r: Route.Naming) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val p = LocalProfile.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(m.values["name"] as String? ?: r.list?.name.orEmpty()) }
    val typeNow = remember { mutableStateOf(r.list == null && m.values.put("asked", true) == null) }
    fun save() {
        val n = listName(name) ?: return
        scope.launch {
            if (r.list != null) app.repo.renameList(r.list.id, n)
            else {
                val id = app.repo.listNamed(p.own, n) ?: return@launch
                // A list of that name may already hold it, and must not lose it here.
                r.item?.let { i -> if (id !in app.repo.dao.listsWith(p.own, i.kind, i.key).first()) app.repo.toggleListed(id, i.kind, i.key) }
            }
            nav.pop()
        }
    }
    Card(r.list?.name ?: stringResource(R.string.new_list), r.item?.title) {
        Field(m, "name", "", name, { name = it.take(40); m.values["name"] = name }, initial = true, typeNow = typeNow, hint = stringResource(R.string.new_list))
        Row(Modifier.padding(top = 16.dp), Arrangement.spacedBy(10.dp)) {
            Pill(m, "save", stringResource(R.string.save), ::save, enabled = listName(name) != null)
            if (r.list != null) {
                val ask = stringResource(R.string.delete_list, r.list.name); val yes = stringResource(R.string.delete)
                Pill(m, "delete", yes, { nav.push(Route.Ask(ask, yes, key = r.list.name, danger = true) { nav.pop(); app.scope.launch { app.repo.deleteList(r.list.id) } }) }, danger = true)
            }
        }
    }
}

/** A name for somebody who watches here. The first one asked for is that of whoever has been watching until now. */
@Composable
fun ViewerNameScreen(m: ScreenMemory, editing: Viewer?) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val viewers = remember { app.repo.viewers }.collectAsState(null).value ?: return
    val first = remember { editing == null && viewers.isEmpty() }
    var name by remember { mutableStateOf(m.values["name"] as String? ?: editing?.name.orEmpty()) }
    val typeNow = remember { mutableStateOf(editing == null && m.values.put("asked", true) == null) }
    var busy by remember { mutableStateOf(false) }
    val n = listName(name)
    val taken = n != null && viewers.any { it.id != editing?.id && nameKey(it.name) == nameKey(n) }
    fun save() {
        if (n == null || taken || busy) return
        busy = true
        scope.launch {
            val done = if (editing != null) app.repo.renameViewer(editing.id, n) else app.repo.addViewer(n)
            busy = false
            // With a name for the first, it is the turn of whoever was to be added.
            if (done) { if (first) nav.replaceTop(Route.ViewerName()) else nav.pop() }
        }
    }
    val about = if (taken && !busy) stringResource(R.string.viewer_taken) else stringResource(if (first) R.string.viewer_first_desc else R.string.viewers_desc)
    Card(editing?.name ?: stringResource(if (first) R.string.viewer_first else R.string.add_viewer), about, 4) {
        Field(m, "name", "", name, { name = it.take(40); m.values["name"] = name }, initial = true, typeNow = typeNow, hint = stringResource(R.string.viewer_name))
        Row(Modifier.padding(top = 16.dp), Arrangement.spacedBy(10.dp)) { Pill(m, "save", stringResource(R.string.save), ::save, enabled = n != null && !taken) }
    }
}
