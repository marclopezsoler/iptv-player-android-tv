package xyz.marclopez.stream.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import xyz.marclopez.stream.R

/** Where things go. */
enum class View(val label: Int) { DOCK(R.string.view_dock), ROWS(R.string.view_rows), TILES(R.string.view_tiles) }

/** What things are made of: letters, panels, corners and the highlight. All share the same layouts. Glass first. */
enum class Style(val label: Int) { GLASS(R.string.style_glass), STREAM(R.string.style_stream), MINIMAL(R.string.style_minimal) }

/** The viewer's choice, set from the preferences. Everything that reads it is drawn again when it changes. */
object Look {
    var view by mutableStateOf(View.DOCK)
    var style by mutableStateOf(Style.GLASS)
}

fun corner(radius: Dp): Shape = RoundedCornerShape(radius)

/** Flat colours for whatever comes without a picture. A name always gets the same one. */
private val flats = listOf(Color(0xFFFFC2BB), Color(0xFFBFE5F8), Color(0xFFFFE1A1), Color(0xFFC9EAD3), Color(0xFFDCD2F7), Color(0xFFECE9E4))
fun flat(name: String) = flats[Math.floorMod(name.trim().lowercase().hashCode(), flats.size)]

/** The panel of every style but glass, which needs to know what lies behind it. */
fun panel(style: Style) = Color(if (style == Style.STREAM) 0xF2232328 else 0xC7090E14)
