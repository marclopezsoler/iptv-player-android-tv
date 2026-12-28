package xyz.marclopez.stream.ui

import xyz.marclopez.stream.appLanguages
import xyz.marclopez.stream.R
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.LocalActivity
import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.Collator
import java.util.Locale

data class Option(val key: String, val label: String)

/** One choice out of many, three to a row, opened at the current one. */
@Composable
fun ChoiceScreen(m: ScreenMemory, title: String, note: String?, options: List<Option>, selected: String?, onPick: (String) -> Unit) {
    val at = remember(options) { maxOf(0, options.indexOfFirst { it.key == selected }) }
    val state = m.grid("options")
    remember(options) { if (m.last == null) state.requestScrollToItem(maxOf(0, at - 6)) }
    Column(Modifier.fillMaxSize().padding(horizontal = if (Hand.phone) 6.dp else Side)) {
        Text(title, Modifier.padding(top = if (Hand.phone) 14.dp else 44.dp, start = 10.dp), style = Type.title)
        if (note != null) Text(note, Modifier.padding(top = 6.dp, start = 10.dp).widthIn(max = 720.dp), style = Type.body, color = Ink.soft)
        Spacer(Modifier.height(12.dp))
        Pivoted(.35f) {
            LazyVerticalGrid(
                GridCells.Fixed(if (Hand.phone) 1 else 3), Modifier.fillMaxSize(), state, contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 60.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                itemsIndexed(options, key = { _, o -> "o/${o.key}" }) { n, o ->
                    Focusable(m, "o/${o.key}", { onPick(o.key) }, scale = 1.04f, initial = n == at) { focused ->
                        Row(Modifier.fillMaxWidth().background(if (focused) Ink.lit else Ink.raised).padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(o.label, Modifier.weight(1f), style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (o.key == selected) Text("✓", style = Type.label)
                        }
                    }
                }
            }
        }
    }
}

fun countryName(code: String): String = Locale.Builder().setRegion(code).build().displayCountry.ifEmpty { code }

private fun flag(code: String) = code.map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")

/** In the viewer's language and alphabet, their own country first. */
fun countryOptions(codes: Set<String>): List<Option> {
    val here = Resources.getSystem().configuration.locales[0].country
    val order = Collator.getInstance()
    return codes.map { it to countryName(it) }.sortedWith { a, b -> order.compare(a.second, b.second) }.sortedByDescending { it.first == here }
        .map { (code, name) -> Option(code, flag(code) + "  " + name) }
}

private const val LANGUAGES = "ca es gl eu en fr de it pt nl sv da no fi is pl cs sk hu ro lt lv et ru uk bg sr hr sl el tr ar he fa ur hi bn ta te zh ja ko id vi th ms fil sw"

fun languageName(code: String): String = Locale.forLanguageTag(code).displayLanguage.replaceFirstChar(Char::uppercase)

/** The viewer's own language first, then the rest by name. */
fun languageOptions(): List<Option> {
    val here = Locale.getDefault().toLanguageTag().substringBefore('-')
    val order = Collator.getInstance()
    return LANGUAGES.split(' ').map { Option(it, languageName(it)) }.sortedWith { a, b -> order.compare(a.label, b.label) }.sortedByDescending { it.key == here }
}

/** Changing the language starts the screens afresh, so that every text follows. */
@Composable
fun rememberLanguageChoice(): () -> Unit {
    val app = LocalApp.current
    val nav = LocalNav.current
    val activity = LocalActivity.current!!
    val title = stringResource(R.string.app_language)
    val system = stringResource(R.string.system_language)
    return {
        nav.push(Route.Choose(title, listOf(Option("", system)) + appLanguages().map { Option(it.first, it.second) }, app.prefs.language) {
            if (it != app.prefs.language) { app.prefs.language = it; activity.recreate() }
        })
    }
}
