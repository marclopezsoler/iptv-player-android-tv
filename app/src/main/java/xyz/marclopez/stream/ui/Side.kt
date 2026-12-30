package xyz.marclopez.stream.ui

import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import xyz.marclopez.stream.R
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

val MenuWidth = 234.dp

/** Room for the menu when the chosen layout has it at the top. */
val TopSpace get() = if (Look.view == View.ROWS && !Hand.phone) 38.dp else 0.dp

/** Asks again until what it belongs to has loaded, for as long as it is [wanted]. */
suspend fun FocusRequester.eventually(wanted: () -> Boolean) {
    repeat(40) {
        withFrameNanos { }
        if (!wanted() || runCatching { requestFocus() }.getOrDefault(false)) return
        delay(30)
    }
}

/** Names down the side. Moving over one shows what it holds; OK, a click or a step towards that goes in. A click may come without moving there first. */
@Composable
fun SideMenu(m: ScreenMemory, ids: List<String>, here: String, names: MutableMap<String, FocusRequester>, name: @Composable (String) -> String, modifier: Modifier, bottom: Dp = MenuSpace + 10.dp, top: Dp = 22.dp, locked: Set<String> = emptySet(), onLook: (String) -> Unit, onEnter: (String) -> Unit) {
    val state = m.list("menu")
    val at = ids.indexOf(here)
    var inside by remember { mutableStateOf(false) }
    // Follows along while something else has the focus.
    LaunchedEffect(at, inside) {
        if (!inside && at >= 0) {
            val seen = state.layoutInfo.visibleItemsInfo.map { it.index }
            if (seen.isEmpty() || at <= seen.first() || at >= seen.last() - 1) state.animateScrollToItem(maxOf(0, at - 3))
        }
    }
    val towards = if (LocalLayoutDirection.current == LayoutDirection.Rtl) Key.DirectionLeft else Key.DirectionRight
    Pivoted(.4f) {
        LazyColumn(
            modifier.padding(start = 22.dp, top = top + TopSpace, bottom = bottom).width(MenuWidth - 22.dp).fillMaxHeight().then(if (Look.style == Style.GLASS) Modifier else Modifier.glass(22.dp)).onFocusChanged { inside = it.hasFocus }
                // Always entered at what is being shown. Coming back from a film, that film is waiting for the focus.
                .focusProperties { this.onEnter = { if (m.pending?.startsWith("menu/") == false) cancelFocusChange() else names[here]?.requestFocus() } }.focusGroup(),
            state, contentPadding = PaddingValues(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(ids, key = { it }) { id ->
                Focusable(
                    m, "menu/$id", { onLook(id); onEnter(id) },
                    Modifier.fillMaxWidth().focusRequester(names.getOrPut(id) { FocusRequester() }).onPreviewKeyEvent { e ->
                        if (e.key != towards) false else { if (e.type == KeyEventType.KeyDown) onEnter(id); true }
                    },
                    onFocus = { onLook(id) }, scale = 1f, shape = corner(11.dp), ring = false, lift = false,
                ) { f ->
                    Words(name(id), Modifier.fillMaxWidth().wash(if (f) Ink.hi else if (id == here) Color(0x2BFFFFFF) else Color(0x00FFFFFF)).padding(start = 12.dp, end = if (id in locked) 34.dp else 12.dp, top = 7.dp, bottom = 7.dp), Type.label, if (f) Ink.onHi else if (id == here) Ink.text else Ink.soft, maxLines = 2)
                    if (id in locked) Box(Modifier.matchParentSize().padding(end = 12.dp), Alignment.CenterEnd) { Sign(Ph.Lock, stringResource(R.string.locked), 14.dp, if (f) Ink.onHi else Ink.soft) }
                }
            }
        }
    }
}
