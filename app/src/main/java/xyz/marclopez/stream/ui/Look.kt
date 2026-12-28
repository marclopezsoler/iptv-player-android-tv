package xyz.marclopez.stream.ui

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import xyz.marclopez.stream.R

/** Where things go. */
enum class View(val label: Int) { DOCK(R.string.view_dock), ROWS(R.string.view_rows), TILES(R.string.view_tiles) }

/** What things are made of: letters, panels, corners and the highlight. The same five as on the TV's home screen. */
enum class Style(val label: Int) { GLASS(R.string.style_glass), MINIMAL(R.string.style_minimal), PIXEL(R.string.style_pixel), RETRO(R.string.style_retro), NEON(R.string.style_neon) }

/** The viewer's choice, set from the preferences. Everything that reads it is drawn again when it changes. */
object Look {
    var view by mutableStateOf(View.DOCK)
    var style by mutableStateOf(Style.GLASS)
}

fun accent(s: Style) = when (s) { Style.PIXEL -> Color(0xFFFFD84A); Style.RETRO -> Color(0xFFF2A33A); Style.NEON -> Color(0xFF3DF2FF); else -> Color.White }

/** A box with one step cut out of each corner. */
private object Steps : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val s = minOf(3 * density.density, size.minDimension / 2); val w = size.width; val h = size.height
        return Outline.Generic(Path().apply {
            moveTo(s, 0f); lineTo(w - s, 0f); lineTo(w - s, s); lineTo(w, s); lineTo(w, h - s); lineTo(w - s, h - s)
            lineTo(w - s, h); lineTo(s, h); lineTo(s, h - s); lineTo(0f, h - s); lineTo(0f, s); lineTo(s, s); close()
        })
    }
}

fun corner(radius: Dp, s: Style = Look.style): Shape = when (s) { Style.PIXEL -> Steps; Style.NEON -> RoundedCornerShape(radius * .45f); else -> RoundedCornerShape(radius) }

/** Fully round ends, where the style has any. */
fun round(): Shape = when (Look.style) { Style.PIXEL -> Steps; Style.NEON -> RoundedCornerShape(9.dp); else -> CircleShape }

private val stripes = listOf(Color(0xFFD9542B), Color(0xFFF2A33A), Color(0xFF3E8E83))

/** A panel of every style but glass, which needs to know what lies behind it. */
fun DrawScope.panel(style: Style, radius: Dp) {
    val outline = corner(radius, style).createOutline(size, layoutDirection, this)
    fun line(width: Dp, brush: Brush, alpha: Float = 1f) = drawOutline(outline, brush, alpha, Stroke(width.toPx() * 2))
    when (style) {
        Style.PIXEL -> { drawOutline(outline, Color(0xF01B1E38)); line(2.dp, SolidColor(Color.White)) }
        Style.RETRO -> {
            drawOutline(outline, Color(0xE62B1710))
            if (size.height > 60.dp.toPx()) clipPath(Path().apply { addOutline(outline) }) {
                stripes.forEachIndexed { n, c -> drawRect(c, Offset(0f, size.height - (7.5f - 2 * n).dp.toPx()), Size(size.width, 2.dp.toPx())) }
            }
            line(1.5.dp, SolidColor(Color(0xFFF6DFB3)))
        }
        Style.NEON -> {
            val glow = Brush.linearGradient(listOf(Color(0xFF3DF2FF), Color(0xFFFF2BD6)))
            drawOutline(outline, Color(0xD905060F))
            line(6.dp, glow, .15f); line(3.5.dp, glow, .25f); line(1.25.dp, glow)
        }
        else -> drawOutline(outline, Color(0xC7090E14))
    }
}

/** Marks in the corner radius of the style, for things drawn by hand. */
fun DrawScope.capsule(color: Color, box: Rect) {
    if (Look.style == Style.PIXEL) drawRect(color, box.topLeft, box.size)
    else drawRoundRect(color, box.topLeft, box.size, CornerRadius(if (Look.style == Style.NEON) 9.dp.toPx() else box.height / 2))
}
