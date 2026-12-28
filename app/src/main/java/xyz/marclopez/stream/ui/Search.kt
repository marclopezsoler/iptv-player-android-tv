package xyz.marclopez.stream.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import xyz.marclopez.stream.R
import xyz.marclopez.stream.catalog.Item
import xyz.marclopez.stream.catalog.SearchResults
import kotlinx.coroutines.delay

@Composable
fun SearchScreen(m: ScreenMemory, typeNow: MutableState<Boolean>) {
    val repo = LocalApp.current.repo
    val nav = LocalNav.current
    val p = LocalProfile.current
    var text by remember { mutableStateOf(m.values["text"] as String? ?: "") }
    var results by remember { mutableStateOf(m.values["results"] as SearchResults? ?: SearchResults()) }
    LaunchedEffect(text) {
        if (m.values["text"] == text) return@LaunchedEffect
        delay(120)
        results = repo.search(p.id, text)
        m.values["text"] = text; m.values["results"] = results
    }
    Column(Modifier.fillMaxSize().padding(top = if (Hand.phone) 4.dp else 40.dp + TopSpace)) {
        Field(m, "field", stringResource(R.string.search_hint), text, { text = it }, Modifier.padding(horizontal = Side), typeNow = typeNow)
        if (results.isEmpty) { if (text.isNotBlank() && m.values["text"] == text) Message(stringResource(R.string.no_results)) }
        else Pivoted(.25f) {
            LazyColumn(Modifier.fillMaxSize(), m.list("results"), contentPadding = PaddingValues(bottom = if (Hand.phone) 20.dp else 90.dp)) {
                fun row(id: String, title: Int, items: List<Item>) {
                    if (items.isNotEmpty()) item(key = id) { CardRow(m, id, stringResource(title), items, { it.key }) { i, k -> PosterCard(m, k, i, { nav.push(Route.Details(i)) }) } }
                }
                row("films", R.string.films, results.movies)
                row("series", R.string.series, results.series)
                if (results.channels.isNotEmpty()) item(key = "channels") {
                    CardRow(m, "channels", stringResource(R.string.channels), results.channels, { it.key }) { i, k -> ChannelCard(m, k, i) { nav.push(Route.Channel(i, results.channels)) } }
                }
            }
        }
    }
}
