package xyz.marclopez.stream.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.*
import xyz.marclopez.stream.source.Kind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch

@Composable
fun Category.label() = name.ifBlank { stringResource(R.string.other) }

@Composable
fun BrowseScreen(m: ScreenMemory, kind: Kind, onTop: (Boolean) -> Unit, toTabs: () -> Unit) {
    val repo = LocalApp.current.repo
    val nav = LocalNav.current
    val p = LocalProfile.current
    val refresh by repo.refresh.collectAsState()
    val all by remember(p.id) { repo.dao.ownCategories(p.id, kind) }.kept(m, "categories")
    val stored = all?.filter { !it.hidden } ?: return Loader()
    val liked = remember(p.own) { repo.dao.favourites(p.own, kind) }.kept(m, "liked").value ?: return Loader()
    val closed by remember(p.id) { repo.dao.shutCategories(p.id) }.kept(m, "shut")
    val shut = remember(closed) { closed.orEmpty().filter { it.kind == kind }.mapTo(HashSet()) { it.remoteId } }
    // What is liked comes first, as if it were a category.
    val likedName = stringResource(R.string.favourites)
    val list = remember(stored, liked.isEmpty(), likedName) { if (liked.isEmpty() || stored.isEmpty()) stored else listOf(Category(p.id, kind, FAVOURITES, likedName, -1)) + stored }
    if (list.isEmpty() && kind in refresh.busy) return Loader(text = stringResource(R.string.loading_catalogue))
    if (list.isEmpty()) return Message(refresh.problems[kind]?.let { problemText(it, LocalProfile.current.login) } ?: stringResource(if (LocalKid.current) R.string.kids_none else R.string.empty_section))
    val state = m.list("rows")
    ReportTop(state, onTop)
    var focused by remember { mutableStateOf(m.values["focused"] as Item?) }
    Stage(null, settled(focused)?.poster)
    // The category being looked at, whether from the menu or from its row.
    var looked by remember { mutableStateOf(m.values["here"] as String? ?: list.first().remoteId) }
    val here = if (list.any { it.remoteId == looked }) looked else list.first().remoteId
    fun look(id: String) { looked = id; m.values["here"] = id }
    // The films of the next rows are read before those rows are built, so they are never built twice.
    LaunchedEffect(list, refresh.version) {
        snapshotFlow { state.firstVisibleItemIndex }.collectLatest { at ->
            for (c in list.subList(maxOf(0, at - 2).coerceAtMost(list.size), minOf(list.size, at + 6)))
                if (c.remoteId != FAVOURITES) m.values.getOrPut("row/${c.remoteId}") { repo.dao.row(p.id, kind, c.remoteId, 24) }
        }
    }
    // And so are their posters: first along the row being looked at, then the beginning of the rows below.
    val context = LocalContext.current
    val card = with(LocalDensity.current) { 118.dp.roundToPx() }
    LaunchedEffect(list, refresh.version, shut, liked) {
        suspend fun row(id: String) = when (id) { in shut -> emptyList(); FAVOURITES -> liked.take(24); else -> repo.dao.row(p.id, kind, id, 24) }
        snapshotFlow { val id = looked.takeIf { l -> list.any { it.remoteId == l } } ?: list.first().remoteId; Triple(id, m.row(id, 7).layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1, state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1) }
            .mapLatest { (id, at, low) -> (row(id).after(at, 10) + list.after(low, 3).flatMap { row(it.remoteId).take(8) }).mapNotNull { it.poster } }
            .ahead { context.fetchPoster(it, card, card * 3 / 2) }
    }
    val names = remember { HashMap<String, FocusRequester>() }
    val rows = remember { HashMap<String, FocusRequester>() }
    val scope = rememberCoroutineScope()
    val kid = LocalKid.current
    var wanted by remember { mutableStateOf<String?>(null) }

    suspend fun show(id: String) {
        val n = list.indexOfFirst { it.remoteId == id }
        if (n < 0) return
        // Far away it starts next door, so only the last step is seen moving.
        val from = state.firstVisibleItemIndex
        if (n > from + 2) state.scrollToItem(n - 1) else if (n < from - 2) state.scrollToItem(n + 1)
        state.animateScrollToItem(n)
    }
    // A short pause, so sweeping down the menu does not load every row on the way.
    LaunchedEffect(wanted) { wanted?.let { delay(140); show(it) } }

    fun enter(id: String) {
        scope.launch {
            wanted = null
            state.scrollToItem(maxOf(0, list.indexOfFirst { it.remoteId == id }))
            rows.getOrPut(id) { FocusRequester() }.eventually { here == id }
        }
    }
    val away: FocusEnterExitScope.() -> Unit = { if (requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down) toTabs() }
    // The favourite last used is one no longer: the focus goes to the others, or to the menu.
    if (!Hand.touch) LaunchedEffect(liked) {
        val was = m.last?.takeIf { it.startsWith("$FAVOURITES/") } ?: return@LaunchedEffect
        if (was == "$FAVOURITES/more" || liked.any { was == "$FAVOURITES/${it.key}" }) return@LaunchedEffect
        m.pending = null; m.last = null
        if (liked.isNotEmpty()) rows.getOrPut(FAVOURITES) { FocusRequester() }.eventually { true }
        else { look(list.first().remoteId); state.scrollToItem(0); names.getOrPut(list.first().remoteId) { FocusRequester() }.eventually { true } }
    }

    if (Hand.phone) LaunchedEffect(list) { snapshotFlow { if (state.isScrollInProgress) state.firstVisibleItemIndex else -1 }.collect { at -> list.getOrNull(at)?.let { look(it.remoteId) } } }
    // On a phone: every category in rows, or one of them whole.
    var only by remember { mutableStateOf(m.values["only"] as String? ?: EVERY) }
    val alone = if (Hand.phone) list.find { it.remoteId == only } else null
    fun choose(id: String) { only = id; m.values["only"] = id }
    BackHandler(alone != null) { choose(EVERY) }
    Column(Modifier.fillMaxSize()) {
    if (Hand.phone) SectionHead(m, stringResource(if (kind == Kind.MOVIE) R.string.films else R.string.series), listOf(Option(EVERY, stringResource(R.string.all_kinds))) + list.map { Option(it.remoteId, it.label()) } + listOfNotNull(Option(EDIT, stringResource(R.string.edit_categories)).takeIf { !kid }), alone?.remoteId ?: EVERY, { if (it == EDIT) nav.push(Route.Categories(kind)) else choose(it) }, back = alone != null)
    if (alone != null && alone.remoteId in shut) { Box(Modifier.fillMaxSize(), Alignment.Center) { Door(m, "door") }; return@Column }
    if (alone != null) { key(alone.remoteId) { AllGrid(m, kind, alone, null, "only/${alone.remoteId}/") }; return@Column }
    Box(Modifier.fillMaxWidth().weight(1f).focusRestorer(names.getOrPut(here) { FocusRequester() }).focusGroup()) {
        // The rows use the whole width and pass under the menu.
        Box(Modifier.fillMaxSize().focusProperties { onExit = away }.focusGroup()) {
            Pivoted(.3f) {
                LazyColumn(if (Hand.phone) Modifier.fillMaxSize().fadeTop(state) else Modifier.fillMaxSize(), state, contentPadding = PaddingValues(top = if (Hand.phone) 0.dp else 26.dp + TopSpace, bottom = if (Hand.phone) PhoneBar else 90.dp)) {
                    items(list, key = { it.remoteId }) { c ->
                        val row by loaded(m, "row/${c.remoteId}", refresh.version) { repo.dao.row(p.id, kind, c.remoteId, 24) }
                        val items = if (c.remoteId == FAVOURITES) liked.take(24) else row
                        // Keeps its height while loading so rows below do not jump.
                        if (c.remoteId in shut) Column(Modifier.padding(bottom = 22.dp)) { RowTitle(c.label(), RowStart); Door(m, "${c.remoteId}/door", Modifier.padding(start = RowStart, top = 12.dp).focusRequester(rows.getOrPut(c.remoteId) { FocusRequester() })) { look(c.remoteId) } }
                        else if (items == null) Column(Modifier.height(266.dp)) { RowTitle(c.label(), RowStart); Placeholders(118.dp, 177.dp, 5, Modifier.padding(start = RowStart, top = 12.dp)) }
                        else if (items.isNotEmpty()) CardRow(m, c.remoteId, c.label(), items, { it.key }, start = RowStart, enter = rows.getOrPut(c.remoteId) { FocusRequester() }, all = { nav.push(Route.All(kind, c)) }, more = if (items.size < 24) null else ({
                            Focusable(m, "${c.remoteId}/more", { nav.push(Route.All(kind, c)) }, onFocus = { look(c.remoteId) }, lift = false) { it ->
                                SeeAll(items.last().poster, it)
                            }
                        })) { i, k -> PosterCard(m, k, i, { nav.push(Route.Details(i)) }, onFocus = { look(c.remoteId); focused = i; m.values["focused"] = i }) }
                    }
                    if (!kid) item(key = "edit") {
                        Box(Modifier.padding(start = RowStart, top = 20.dp)) { Pill(m, "edit", stringResource(R.string.edit_categories), { nav.push(Route.Categories(kind)) }, icon = Ph.Tune) }
                    }
                }
            }
        }
        if (!Hand.phone) SideMenu(m, list.map { it.remoteId }, here, names, { id -> list.find { it.remoteId == id }?.label().orEmpty() }, Modifier.focusProperties { onExit = away }, locked = shut, onLook = { if (it != here) { look(it); wanted = it } }, onEnter = ::enter)
    }
    }
}

private val RowStart get() = if (Hand.phone) Side else MenuWidth + 20.dp

/** The end of a row: a hint of what comes next, and the way to it. */
@Composable
fun SeeAll(next: String?, focused: Boolean) = Box(Modifier.width(118.dp).height(177.dp).background(Ink.raised), Alignment.Center) {
    if (!next.isNullOrEmpty()) { Picture(next, "", Modifier.fillMaxSize(), plain = false); Box(Modifier.fillMaxSize().background(Color(0xB308080A))) }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(46.dp).clip(CircleShape).wash(if (focused) Ink.hi else Color(0x33FFFFFF)), Alignment.Center) { Sign(Ph.Forward, null, 22.dp, if (focused) Ink.onHi else Ink.text) }
        Text(stringResource(R.string.see_all), Modifier.padding(start = 10.dp, end = 10.dp, top = 12.dp), style = Type.label, textAlign = TextAlign.Center)
    }
}

private const val PAGE = 120
private const val EDIT = "\u0000edit"

@Composable
fun AllScreen(m: ScreenMemory, kind: Kind, category: Category?, year: Int?) {
    val nav = LocalNav.current
    val title = category?.label() ?: if (year != null) stringResource(if (kind == Kind.MOVIE) R.string.films else R.string.series) + " $year" else stringResource(if (kind == Kind.MOVIE) R.string.recent_films else R.string.recent_series)
    Column(Modifier.fillMaxSize()) {
        if (Hand.phone) Row(Modifier.fillMaxWidth().padding(start = Side, end = Side, top = 10.dp, bottom = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            BackArrow()
            Text(title, Modifier.weight(1f), style = Type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        AllGrid(m, kind, category, year, "", title)
    }
}

/** What [i] was sorted by, to read under its name. The name itself needs no repeating. */
fun sortedBy(i: Item, sort: Sort, added: Long): String? = when (sort) {
    // Providers count in seconds, files in milliseconds.
    Sort.ADDED -> added.takeIf { it > 0 }?.let { java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(if (it < 100_000_000_000L) it * 1000 else it)) }
    Sort.TITLE -> null
    Sort.YEAR -> i.year?.toString()
    Sort.RATING -> stars(i.rating?.takeIf { it > 0 })
}

/** All of it in a grid, read page by page. [id] keeps several apart in one memory. */
@Composable
fun AllGrid(m: ScreenMemory, kind: Kind, category: Category?, year: Int?, id: String, title: String = "") {
    val repo = LocalApp.current.repo
    val nav = LocalNav.current
    val p = LocalProfile.current
    var sort by remember { mutableStateOf(m.values["${id}sort"] as Sort? ?: Sort.ADDED) }
    var text by remember { mutableStateOf(m.values["${id}text"] as String? ?: "") }
    // What is being shown follows the typing after a short pause.
    var asked by remember { mutableStateOf(text) }
    LaunchedEffect(text) { if (text != asked) { delay(150); asked = text; m.values["${id}text"] = text } }
    val at = "$sort/$asked"
    @Suppress("UNCHECKED_CAST")
    val items = remember(at) { (m.values["${id}items/$at"] as androidx.compose.runtime.snapshots.SnapshotStateList<Item>?) ?: mutableStateListOf<Item>().also { m.values["${id}items/$at"] = it } }
    val grid = m.grid("${id}grid/$at")
    val wanted by remember(at) { derivedStateOf { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) + 40 } }
    var fetched by remember(at) { mutableStateOf(items.isNotEmpty()) }
    // Favourites are few and already read, so they are sorted and searched here.
    val mine = category?.remoteId == FAVOURITES
    /** When each favourite was added, which is what they are sorted by, and not when the provider added it. */
    var since by remember { mutableStateOf(emptyMap<String, Long>()) }
    if (mine) {
        val liked by remember(p.own) { repo.dao.favourites(p.own, kind) }.kept(m, "${id}liked")
        LaunchedEffect(at, liked) {
            val all = liked ?: return@LaunchedEffect
            since = repo.dao.favouriteRows(p.own).filter { it.kind == kind }.associate { it.key to it.addedAt }
            val found = all.filter { i -> asked.isBlank() || asked.trim().split(' ').all { i.title.contains(it, true) || i.searchText.contains(it, true) } }
            val sorted = when (sort) {
                Sort.ADDED -> found
                Sort.TITLE -> found.sortedBy { it.searchText }
                Sort.YEAR -> found.sortedByDescending { it.year ?: 0 }
                Sort.RATING -> found.sortedByDescending { it.rating ?: 0.0 }
            }
            if (items.toList() != sorted) { items.clear(); items += sorted }
            fetched = true
        }
    }
    LaunchedEffect(at, wanted > items.size) {
        if (mine) return@LaunchedEffect
        while (items.size < wanted) {
            val next = repo.page(p.id, kind, category?.remoteId, sort, items.size, PAGE, year, asked)
            items += next
            fetched = true
            if (next.size < PAGE) break
        }
    }
    val context = LocalContext.current
    LaunchedEffect(at) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.let { l -> Triple(l.size.width, l.index, items.size) } }.filterNotNull()
            .map { (w, last, _) -> items.toList().after(last, 24).mapNotNull { i -> i.poster?.let { it to w } } }
            .ahead { (url, w) -> context.fetchPoster(url, w, w * 3 / 2) }
    }
    Column(Modifier.fillMaxSize()) {
        if (Hand.phone) SearchLine(m, text, { text = it }, Modifier.padding(start = Side, end = Side, bottom = 10.dp), hint = stringResource(R.string.search))
        Row(if (Hand.phone) Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Side) else Modifier.padding(start = Side, end = Side, top = 30.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (Hand.touch && !Hand.phone) BackArrow()
            if (!Hand.phone) Text(title, Modifier.weight(1f), style = Type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!Hand.phone) SearchLine(m, text, { text = it }, Modifier.width(165.dp), hint = stringResource(R.string.search))
            for ((s, n) in listOf(Sort.ADDED to R.string.sort_added, Sort.TITLE to R.string.sort_title, Sort.YEAR to R.string.sort_year, Sort.RATING to R.string.sort_rating).filter { year == null || it.first != Sort.YEAR })
                Pill(m, "sort/$s", stringResource(n), { sort = s; m.values["${id}sort"] = s }, selected = s == sort)
        }
        if (!fetched) Loader()
        else if (items.isEmpty()) Message(stringResource(if (asked.isBlank()) R.string.empty_section else R.string.no_results))
        else Appear(sort, dy = 18.dp) { Pivoted(.25f) {
            LazyVerticalGrid(if (Hand.phone) GridCells.Adaptive(100.dp) else GridCells.Fixed(6), if (Hand.phone) Modifier.fillMaxSize().fadeTop(grid) else Modifier.fillMaxSize(), grid, contentPadding = PaddingValues(start = Side, end = Side, top = 14.dp, bottom = if (Hand.phone) PhoneBar else 40.dp), horizontalArrangement = Arrangement.spacedBy(if (Hand.phone) 10.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                itemsIndexed(items, key = { _, it -> it.id }) { n, i -> PosterCard(m, "item/${i.key}", i, { nav.push(Route.Details(i)) }, if (Hand.phone) Modifier.fillMaxWidth() else Modifier, initial = n == 0, under = sortedBy(i, sort, if (mine) since[i.key] ?: 0 else i.added)) }
            }
        } }
    }
}

/** A row's titles in a grid. */
@Composable
fun SomeScreen(m: ScreenMemory, r: Route.Some) {
    val dao = LocalApp.current.repo.dao
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val grid = m.grid("grid")
    val viewer = LocalProfile.current.viewer
    fun open(i: Item) { if (r.resume) scope.launch { nav.push(dao.resume(i, viewer)) } else nav.push(if (i.kind == Kind.LIVE) Route.Channel(i, r.items.filter { it.kind == Kind.LIVE }) else Route.Details(i)) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = Side, end = Side, top = if (Hand.phone) 10.dp else 30.dp, bottom = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            if (Hand.touch) BackArrow()
            Text(r.title, Modifier.weight(1f), style = Type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Pivoted(.25f) {
            LazyVerticalGrid(
                if (Hand.phone) GridCells.Adaptive(100.dp) else GridCells.Fixed(6), if (Hand.phone) Modifier.fillMaxSize().fadeTop(grid) else Modifier.fillMaxSize(), grid,
                contentPadding = PaddingValues(start = Side, end = Side, top = 10.dp, bottom = 40.dp), horizontalArrangement = Arrangement.spacedBy(if (Hand.phone) 10.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                itemsIndexed(r.items, key = { _, i -> "${i.kind}/${i.key}" }) { n, i ->
                    val wide = if (Hand.phone) Modifier.fillMaxWidth() else Modifier
                    if (i.kind == Kind.LIVE) ChannelCard(m, "some/${i.kind}/${i.key}", i, wide, initial = n == 0, list = r.items.filter { it.kind == Kind.LIVE }) { open(i) } else PosterCard(m, "some/${i.kind}/${i.key}", i, { open(i) }, wide, initial = n == 0)
                }
            }
        }
    }
}

@Composable
fun CategoriesScreen(m: ScreenMemory, kind: Kind) {
    val repo = LocalApp.current.repo
    val p = LocalProfile.current
    val scope = rememberCoroutineScope()
    val list = remember { mutableStateListOf<Category>() }
    val state = m.list("list")
    val version by repo.refresh.collectAsState()
    LaunchedEffect(version.version) { val now = repo.dao.categoriesOnce(p.id, kind); list.clear(); list += now }
    val app = LocalApp.current
    val nav = LocalNav.current
    val pin by remember { app.locks.state }.collectAsState(null)
    val marks by remember { repo.dao.markedCategories(p.id) }.collectAsState(emptyList())
    val locked = if (pin == null) emptySet() else marks.filter { it.kind == kind }.mapTo(HashSet()) { it.remoteId }
    val words = listOf(R.string.pin_show, R.string.pin_hide, R.string.unlock, R.string.pin_lock_it).map { stringResource(it) }
    val names = list.associate { it.remoteId to it.label() }
    Beside({
        Column(if (Hand.phone) Modifier.padding(top = 14.dp) else Modifier.width(300.dp).padding(top = 60.dp, end = 30.dp)) {
            Text(stringResource(R.string.edit_categories), style = Type.title)
            Spacer(Modifier.height(12.dp))
            if (!Hand.touch) Text(stringResource(if (pin == null) R.string.edit_hint else R.string.pin_edit_hint), style = Type.body, color = Ink.soft)
        }
    }) { rest ->
        Pivoted(.4f) {
            LazyColumn(rest, state, contentPadding = PaddingValues(vertical = if (Hand.phone) 4.dp else 40.dp, horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(list, key = { _, c -> c.remoteId }) { n, c ->
                    fun move(by: Int) {
                        val from = list.indexOfFirst { it.remoteId == c.remoteId }
                        val to = from + by
                        if (from < 0 || to !in list.indices) return
                        list.add(to, list.removeAt(from))
                        scope.launch { repo.reorder(list.toList()) }
                    }
                    Focusable(m, c.remoteId, {
                        val at = list.indexOfFirst { it.remoteId == c.remoteId }
                        if (pin != null) nav.push(Route.Choose(names[c.remoteId].orEmpty(), listOf(Option("hide", words[if (c.hidden) 0 else 1]), Option("lock", words[if (c.remoteId in locked) 2 else 3])), "") {
                            if (it == "lock") app.setLock(c, c.remoteId !in locked) else app.scope.launch { repo.dao.hide(p.id, kind, c.remoteId, !c.hidden); repo.changed() }
                        })
                        else if (at >= 0) { val hidden = !list[at].hidden; list[at] = list[at].copy(hidden = hidden); scope.launch { repo.dao.hide(p.id, kind, c.remoteId, hidden) } }
                    }, Modifier.animateItem().onPreviewKeyEvent {
                        val by = when (it.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> 0 }
                        if (by != 0 && it.type == KeyEventType.KeyDown) move(by)
                        by != 0
                    }, initial = n == 0, scale = 1.02f, lift = false) { focused ->
                        Row(Modifier.fillMaxWidth().wash(if (focused) Ink.lit else Ink.raised).padding(start = 18.dp, end = if (Hand.touch) 4.dp else 18.dp, top = if (Hand.touch) 4.dp else 11.dp, bottom = if (Hand.touch) 4.dp else 11.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            Text(c.label(), if (Hand.touch) Modifier.weight(1f) else Modifier, style = Type.label, color = if (c.hidden) Ink.soft else Ink.text)
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (c.hidden) Text(stringResource(R.string.hidden), style = Type.small, color = Ink.soft)
                                if (c.remoteId in locked) Sign(Ph.Lock, stringResource(R.string.locked), 16.dp, Ink.soft)
                            }
                            if (Hand.touch) { Mover(Ph.Up) { move(-1) }; Mover(Ph.Down) { move(1) } }
                        }
                    }
                }
            }
        }
    }
}

/** Channels hidden one by one. Pressing one shows it again; it stays in this list until the screen is left, in case it was a mistake. */
@Composable
fun HiddenScreen(m: ScreenMemory) {
    val repo = LocalApp.current.repo
    val p = LocalProfile.current
    val scope = rememberCoroutineScope()
    val list by loaded(m, "hidden") { repo.dao.hiddenChannels(p.id).first() }
    val shown = remember { mutableStateListOf<String>() }
    Beside({ Text(stringResource(R.string.hidden_channels), if (Hand.phone) Modifier.padding(top = 14.dp) else Modifier.width(300.dp).padding(top = 60.dp, end = 30.dp), style = Type.title) }) { rest ->
        Pivoted(.4f) {
            LazyColumn(rest, m.list("list"), contentPadding = PaddingValues(vertical = if (Hand.phone) 12.dp else 40.dp, horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(list.orEmpty(), key = { _, c -> c.key }) { n, c ->
                    val on = c.key in shown
                    Focusable(m, c.key, {
                        if (on) shown -= c.key else shown += c.key
                        scope.launch { repo.hideChannel(p.id, c.key, on) }
                    }, initial = n == 0, scale = 1.02f, lift = false) { focused ->
                        Row(Modifier.fillMaxWidth().wash(if (focused) Ink.lit else Ink.raised).padding(horizontal = 18.dp, vertical = 11.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            Text(c.title, Modifier.weight(1f), style = Type.label, color = if (on) Ink.text else Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (!on) Sign(Ph.Hidden, stringResource(R.string.hidden), 18.dp, Ink.soft)
                        }
                    }
                }
            }
        }
    }
}
