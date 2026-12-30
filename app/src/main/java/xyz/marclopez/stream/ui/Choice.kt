package xyz.marclopez.stream.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.launch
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
fun ChoiceScreen(m: ScreenMemory, title: String, note: String?, options: List<Option>, selected: String?, picture: (@Composable (String) -> Unit)? = null, onPick: (String) -> Unit) {
    val at = remember(options) { maxOf(0, options.indexOfFirst { it.key == selected }) }
    val state = m.grid("options")
    remember(options) { if (m.last == null) state.requestScrollToItem(maxOf(0, at - 6)) }
    Column(Modifier.fillMaxSize().padding(horizontal = if (Hand.phone) 6.dp else Side)) {
        Text(title, Modifier.padding(top = if (Hand.phone) 14.dp else 44.dp, start = 10.dp), style = Type.title)
        if (note != null) Text(note, Modifier.padding(top = 6.dp, start = 10.dp, end = 10.dp).widthIn(max = 720.dp), style = Type.body, color = Ink.soft)
        Spacer(Modifier.height(12.dp))
        Pivoted(.35f) {
            LazyVerticalGrid(
                GridCells.Fixed(if (!Hand.phone) 3 else if (picture != null) 2 else 1), Modifier.fillMaxSize(), state, contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 60.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                itemsIndexed(options, key = { _, o -> "o/${o.key}" }) { n, o ->
                    if (picture != null) Focusable(m, "o/${o.key}", { onPick(o.key) }, scale = 1.03f, shape = corner(20.dp), initial = n == at, lift = false) {
                        Column(Modifier.fillMaxWidth().quiet(20.dp).padding(8.dp)) {
                            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9).clip(corner(13.dp))) { picture(o.key) }
                            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(o.label, Modifier.weight(1f), style = Type.label)
                                if (o.key == selected) Text("✓", style = Type.label)
                            }
                        }
                    } else Focusable(m, "o/${o.key}", { onPick(o.key) }, scale = 1.04f, initial = n == at, lift = false) { focused ->
                        Row(Modifier.fillMaxWidth().quiet(10.dp).wash(if (focused) Color(0x38FFFFFF) else Color(0x00FFFFFF)).padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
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

/** In the viewer's language and alphabet. */
fun countryOptions(codes: Set<String>): List<Option> {
    val order = Collator.getInstance()
    return codes.map { it to countryName(it) }.sortedWith { a, b -> order.compare(a.second, b.second) }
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

/** What a name is found under: its first letter without accents. */
fun letterOf(name: String): String = java.text.Normalizer.normalize(name.trim().take(1), java.text.Normalizer.Form.NFD).take(1).uppercase()

/** Countries from A to Z with their letters down the side, like the contacts on a phone. */
@Composable
fun CountryScreen(m: ScreenMemory, title: String, note: String, options: List<Option>, selected: String?, onPick: (String) -> Unit) {
    // Each letter stands before its countries.
    val rows = remember(options) {
        buildList<Pair<String, Option?>> { for (o in options) { val l = letterOf(countryName(o.key)); if (lastOrNull()?.first != l) add(l to null); add(l to o) } }
    }
    val starts = remember(rows) { rows.withIndex().filter { it.value.second == null }.associate { it.value.first to it.index } }
    val letters = remember(starts) { starts.keys.toList() }
    val state = m.grid("countries")
    val scope = rememberCoroutineScope()
    val initial = selected?.takeIf { s -> options.any { it.key == s } } ?: options.first().key
    var here by remember { mutableStateOf(m.values["letter"] as String? ?: letterOf(countryName(initial))) }
    remember(rows) { if (m.last == null) state.requestScrollToItem(maxOf(0, rows.indexOfFirst { it.second?.key == initial } - 1)) }
    val signs = remember { HashMap<String, FocusRequester>() }
    val firsts = remember { HashMap<String, FocusRequester>() }
    fun look(l: String) { if (l == here) return; here = l; m.values["letter"] = l; scope.launch { state.scrollToItem(starts.getValue(l)) } }
    if (Hand.touch) LaunchedEffect(rows) { snapshotFlow { if (state.isScrollInProgress) state.firstVisibleItemIndex else -1 }.collect { at -> rows.getOrNull(at)?.let { here = it.first } } }
    Column(Modifier.fillMaxSize()) {
        Text(title, Modifier.padding(top = if (Hand.phone) 14.dp else 36.dp, start = Side), style = Type.title)
        Text(note, Modifier.padding(top = 6.dp, start = Side, end = Side, bottom = 12.dp).widthIn(max = 720.dp), style = Type.body, color = Ink.soft)
        Row(Modifier.fillMaxWidth().weight(1f)) {
            // Alphabets with too many first signs do without.
            if (letters.size in 2..32) {
                fun at(y: Float, height: Int) = letters[(y / height * letters.size).toInt().coerceIn(letters.indices)]
                val towards = if (LocalLayoutDirection.current == LayoutDirection.Rtl) Key.DirectionLeft else Key.DirectionRight
                Column(
                    Modifier.padding(start = if (Hand.phone) 8.dp else Side - 6.dp, bottom = if (Hand.phone) 14.dp else 24.dp).width(if (Hand.phone) 26.dp else 34.dp).fillMaxHeight().quiet(17.dp).padding(vertical = 8.dp)
                        .focusProperties { onEnter = { signs[here]?.requestFocus() } }.focusGroup()
                        .then(if (Hand.touch) Modifier.pointerInput(letters) { detectTapGestures(onPress = { look(at(it.y, size.height)) }) }.pointerInput(letters) { detectVerticalDragGestures { c, _ -> c.consume(); look(at(c.position.y, size.height)) } } else Modifier),
                ) {
                    for (l in letters) {
                        var focused by remember { mutableStateOf(false) }
                        Box(
                            Modifier.fillMaxWidth().weight(1f).focusRequester(signs.getOrPut(l) { FocusRequester() }).onFocusChanged { focused = it.isFocused; if (it.isFocused) look(l) }
                                .onPreviewKeyEvent { e ->
                                    val go = e.key == towards || e.key == Key.DirectionCenter || e.key == Key.Enter
                                    if (go && e.type == KeyEventType.KeyDown) scope.launch { firsts.getOrPut(l) { FocusRequester() }.eventually { here == l } }
                                    go
                                }.then(if (Hand.touch) Modifier else Modifier.focusable()),
                            Alignment.Center,
                        ) {
                            Box(Modifier.requiredSize(if (Hand.phone) 20.dp else 21.dp).clip(CircleShape).background(if (focused || l == here && Hand.touch) Ink.hi else if (l == here) Color(0x40FFFFFF) else Color.Transparent), Alignment.Center) {
                                Text(l, style = Type.small, color = if (focused || l == here && Hand.touch) Ink.onHi else if (l == here) Ink.text else Ink.soft)
                            }
                        }
                    }
                }
            }
            Pivoted(.3f) {
                LazyVerticalGrid(
                    GridCells.Fixed(if (Hand.phone) 1 else 3), Modifier.weight(1f).fillMaxHeight().focusGroup(), state, contentPadding = PaddingValues(start = if (Hand.phone) 10.dp else 16.dp, end = Side, bottom = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    for ((n, row) in rows.withIndex()) {
                        val (letter, o) = row
                        if (o == null) item(key = "l/$letter/$n", span = { GridItemSpan(maxLineSpan) }) { Text(letter, Modifier.padding(start = 6.dp, top = 8.dp), style = Type.row, color = Ink.soft) }
                        else item(key = "o/${o.key}") {
                            Focusable(m, "o/${o.key}", { onPick(o.key) }, if (n == starts[letter]!! + 1) Modifier.focusRequester(firsts.getOrPut(letter) { FocusRequester() }) else Modifier, scale = 1.03f, shape = corner(13.dp), initial = o.key == initial, onFocus = { here = letter; m.values["letter"] = letter }, lift = false) { focused ->
                                Row(Modifier.fillMaxWidth().wash(if (focused) Color(0x38FFFFFF) else Color(0x1AFFFFFF)).padding(horizontal = 15.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(o.label, Modifier.weight(1f), style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (o.key == selected) Text("✓", style = Type.label)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A small drawing of how a layout and a style look together, over the artwork shown last. */
@Composable
fun Mini(view: View, style: Style) {
    val behind = LocalBehind.current
    behind.now
    val art = behind.latest
    Canvas(Modifier.fillMaxSize()) {
        val u = size.width / 160
        if (art != null) drawImage(art, dstSize = IntSize(size.width.toInt(), size.height.toInt())) else drawRect(Color(0xFF44444C))
        drawRect(Color(0x40000000))
        fun box(x: Float, y: Float, w: Float, h: Float, c: Color, r: Float = 2.5f) = drawRoundRect(c, Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(r * u))
        fun pane(x: Float, y: Float, w: Float, h: Float, r: Float = 4f) {
            when (style) {
                Style.GLASS -> {
                    box(x, y, w, h, Color(0x3DFFFFFF), r)
                    drawRoundRect(Color(0x8CFFFFFF), Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(r * u), Stroke(.7f * u))
                }
                Style.STREAM -> box(x, y, w, h, Color(0xFF232328), r)
                Style.MINIMAL -> box(x, y, w, h, Color(0x99090E14), r)
            }
        }
        val thick = if (style == Style.MINIMAL) 3f else 7f
        val card = Color(0xD9E9E9EE); val word = Color.White
        when (view) {
            View.DOCK -> {
                box(9f, 33f, 52f, thick, word, thick / 2); box(9f, 44f, 30f, 2.5f, Color(0xB3FFFFFF)); pane(9f, 50f, 20f, 7f, 3.5f)
                for (i in 0..5) box(9f + i * 23 + if (i > 0) 10 else 0, 62f, if (i == 0) 30f else 20f, 12f, card)
                pane(52f, 79f, 56f, 7f, 3.5f)
            }
            View.ROWS -> {
                pane(52f, 4f, 56f, 7f, 3.5f)
                box(9f, 22f, 52f, thick, word, thick / 2); box(9f, 32f, 30f, 2.5f, Color(0xB3FFFFFF))
                for (i in 0..8) { box(9f + i * 17, 41f, 14f, 21f, card); box(9f + i * 17, 69f, 14f, 21f, card) }
            }
            View.TILES -> {
                for (i in 0..2) { pane(9f + i * 48, 14f, 45f, 27f); box(13f + i * 48, 33f, 20f, 3f, word); pane(9f + i * 48, 45f, 45f, 9f) }
                for (i in 0..3) box(9f + i * 37, 62f, 33f, 19f, card)
            }
        }
    }
}
