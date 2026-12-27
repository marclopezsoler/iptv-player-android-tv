package app.finestra.tv.ui

import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.finestra.tv.R
import app.finestra.tv.catalog.*
import app.finestra.tv.source.Kind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
fun Category.label() = name.ifBlank { stringResource(R.string.other) }

@Composable
fun BrowseScreen(m: ScreenMemory, kind: Kind, onTop: (Boolean) -> Unit) {
    val repo = LocalApp.current.repo
    val nav = LocalNav.current
    val p = LocalProfile.current
    val refresh by repo.refresh.collectAsState()
    val all by remember(p.id) { repo.dao.categories(p.id, kind) }.kept(m, "categories")
    val list = all?.filter { !it.hidden } ?: return Loader()
    if (list.isEmpty() && kind in refresh.busy) return Loader(text = stringResource(R.string.loading_catalogue))
    if (list.isEmpty()) return Message(refresh.problems[kind]?.let { problemText(it) } ?: stringResource(R.string.empty_section))
    val state = m.list("rows")
    ReportTop(state, onTop)
    var focused by remember { mutableStateOf(m.values["focused"] as Item?) }
    Stage(null, settled(focused)?.poster)
    var spot by remember { mutableStateOf(m.values["spot"] as Spot?) }
    Pivoted(.3f) {
        LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(top = 44.dp, bottom = 90.dp)) {
            items(list, key = { it.remoteId }) { c ->
                val row by loaded(m, "row/${c.remoteId}", refresh.version) { repo.dao.row(p.id, kind, c.remoteId, 24) }
                val items = row
                // Keeps its height while loading so rows below do not jump.
                if (items == null) Column(Modifier.height(266.dp)) { RowTitle(c.label()); Placeholders(118.dp, 177.dp, 7, Modifier.padding(start = Side, top = 12.dp)) }
                else if (items.isNotEmpty()) CardRow(m, c.remoteId, c.label(), items, { it.key }, more = if (items.size < 24) null else ({
                    Focusable(m, "${c.remoteId}/more", { nav.push(Route.All(kind, c)) }) {
                        Box(Modifier.width(118.dp).height(177.dp).background(Ink.raised), Alignment.Center) { Text(stringResource(R.string.see_all), Modifier.padding(8.dp), style = Type.label) }
                    }
                })) { i, k -> PosterCard(m, k, i, { nav.push(Route.Details(i)) }, onFocus = { focused = i; m.values["focused"] = i; spot = Spot(c, items.indexOf(i) + 1, items.size); m.values["spot"] = spot }) }
            }
            item(key = "edit") {
                Box(Modifier.padding(start = Side, top = 20.dp)) { Pill(m, "edit", stringResource(R.string.edit_categories), { nav.push(Route.Categories(kind)) }, icon = Icons.Rounded.Tune) }
            }
        }
    }
    // Rows pass underneath.
    Box(Modifier.fillMaxWidth().height(74.dp).background(Brush.verticalGradient(0f to Ink.ground.copy(alpha = .94f), .6f to Ink.ground.copy(alpha = .8f), 1f to Color.Transparent)))
    Crumbs(stringResource(if (kind == Kind.MOVIE) R.string.films else R.string.series), spot?.category?.label(), at = spot?.at ?: 0, of = spot?.of ?: 0, more = spot?.of == 24)
}

private data class Spot(val category: Category, val at: Int, val of: Int)

private const val PAGE = 120

@Composable
fun AllScreen(m: ScreenMemory, kind: Kind, category: Category?) {
    val repo = LocalApp.current.repo
    val nav = LocalNav.current
    val p = LocalProfile.current
    var sort by remember { mutableStateOf(m.values["sort"] as Sort? ?: Sort.ADDED) }
    @Suppress("UNCHECKED_CAST")
    val items = remember(sort) { (m.values["items/$sort"] as androidx.compose.runtime.snapshots.SnapshotStateList<Item>?) ?: mutableStateListOf<Item>().also { m.values["items/$sort"] = it } }
    val grid = m.grid("grid/$sort")
    val wanted by remember(sort) { derivedStateOf { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) + 40 } }
    LaunchedEffect(sort, wanted > items.size) {
        while (items.size < wanted) {
            val next = repo.page(p.id, kind, category?.remoteId, sort, items.size, PAGE)
            items += next
            if (next.size < PAGE) break
        }
    }
    var fetched by remember(sort) { mutableStateOf(items.isNotEmpty()) }
    Crumbs(stringResource(if (kind == Kind.MOVIE) R.string.films else R.string.series), category?.label())
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(start = Side, end = Side, top = 54.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(category?.label() ?: "", Modifier.weight(1f), style = Type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            for ((s, n) in listOf(Sort.ADDED to R.string.sort_added, Sort.TITLE to R.string.sort_title, Sort.YEAR to R.string.sort_year, Sort.RATING to R.string.sort_rating))
                Pill(m, "sort/$s", stringResource(n), { sort = s; m.values["sort"] = s }, selected = s == sort)
        }
        if (!fetched) { LaunchedEffect(sort) { snapshotFlow { items.isNotEmpty() }.first { it }; fetched = true }; Loader() }
        else Appear(sort, dy = 18.dp) { Pivoted(.25f) {
            LazyVerticalGrid(GridCells.Fixed(6), Modifier.fillMaxSize(), grid, contentPadding = PaddingValues(start = Side, end = Side, top = 14.dp, bottom = 40.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                itemsIndexed(items, key = { _, it -> it.id }) { n, i -> PosterCard(m, "item/${i.key}", i, { nav.push(Route.Details(i)) }, initial = n == 0) }
            }
        } }
    }
}

@Composable
fun CategoriesScreen(m: ScreenMemory, kind: Kind) {
    val repo = LocalApp.current.repo
    val p = LocalProfile.current
    val scope = rememberCoroutineScope()
    val list = remember { mutableStateListOf<Category>() }
    val state = m.list("list")
    LaunchedEffect(Unit) { list += repo.dao.categoriesOnce(p.id, kind) }
    Row(Modifier.fillMaxSize().padding(horizontal = Side)) {
        Column(Modifier.width(300.dp).padding(top = 60.dp, end = 30.dp)) {
            Text(stringResource(R.string.edit_categories), style = Type.title)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.edit_hint), style = Type.body, color = Ink.soft)
        }
        Pivoted(.4f) {
            LazyColumn(Modifier.weight(1f), state, contentPadding = PaddingValues(vertical = 40.dp, horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                        if (at >= 0) { val hidden = !list[at].hidden; list[at] = list[at].copy(hidden = hidden); scope.launch { repo.dao.hide(p.id, kind, c.remoteId, hidden) } }
                    }, Modifier.animateItem().onPreviewKeyEvent {
                        val by = when (it.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> 0 }
                        if (by != 0 && it.type == KeyEventType.KeyDown) move(by)
                        by != 0
                    }, initial = n == 0, scale = 1.02f) { focused ->
                        Row(Modifier.fillMaxWidth().wash(if (focused) Ink.lit else Ink.raised).padding(horizontal = 18.dp, vertical = 11.dp), Arrangement.SpaceBetween) {
                            Text(c.label(), style = Type.label, color = if (c.hidden) Ink.soft else Ink.text)
                            if (c.hidden) Text(stringResource(R.string.hidden), style = Type.small, color = Ink.soft)
                        }
                    }
                }
            }
        }
    }
}
