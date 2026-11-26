package com.wasimaster.wmcalendar.shared.ui.grids

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density

/**
 * One line of text for chip titles, cut at its room or ended in an ellipsis there. The phone draws
 * these straight with a paint; here a [TextMeasurer] lays each line out once and keeps it in its
 * cache, so a page of a hundred chips measures only the titles it has not seen before.
 */
class FastText(private val measurer: TextMeasurer, private val density: Density) {
    private val heights = HashMap<Int, Float>()

    private fun style(sizePx: Float, weight: Int, color: Color, strike: Boolean): TextStyle = TextStyle(
        color = color,
        fontSize = with(density) { sizePx.toSp() },
        fontWeight = FontWeight(weight.coerceIn(1, 1000)),
        textDecoration = if (strike) TextDecoration.LineThrough else null,
    )

    /** Line height for text of [sizePx], so callers can centre it. */
    fun height(sizePx: Float, weight: Int = 500): Float = heights.getOrPut((sizePx * 10).toInt() * 1000 + weight) {
        measurer.measure("Ag", style(sizePx, weight, Color.Black, false), maxLines = 1, softWrap = false).size.height.toFloat()
    }

    /**
     * Draws [text] with its top at [top], from [left], cut at [right], or ending in an ellipsis there when [ellipsize].
     * With [alignEnd] the line stands against [right] instead, as text does in a right-to-left layout, and is cut at [left].
     */
    fun DrawScope.draw(text: String, left: Float, top: Float, right: Float, sizePx: Float, color: Color, weight: Int = 500, strike: Boolean = false, alpha: Float = 1f, ellipsize: Boolean = false, alignEnd: Boolean = false) {
        if (right <= left || text.isEmpty() || alpha <= 0f) return
        val room = (right - left).toInt().coerceAtLeast(1)
        val st = style(sizePx, weight, color.copy(alpha = color.alpha * alpha.coerceIn(0f, 1f)), strike)
        val layout = measurer.measure(
            text, st,
            overflow = if (ellipsize) TextOverflow.Ellipsis else TextOverflow.Clip,
            softWrap = false, maxLines = 1,
            // Cut lines are laid out whole and clipped; an ellipsis needs to know its room.
            constraints = if (ellipsize) Constraints(maxWidth = room) else Constraints(),
        )
        val x = if (alignEnd) right - layout.size.width else left
        // Clipped either way: an ellipsis wider than a very narrow room must not spill past it.
        clipRect(left, top - 2f, right, top + layout.size.height + 2f) {
            drawText(layout, topLeft = Offset(x, top))
        }
    }
}

/** A [FastText] over [measurer], at this place's density. */
@Composable
fun rememberFastText(measurer: TextMeasurer): FastText {
    val density = LocalDensity.current
    return remember(measurer, density) { FastText(measurer, density) }
}

/**
 * Whether a screen reader is on, for the one node per day the drawn grids lay over themselves.
 * Neither the desktop nor the browser says so to common code, so the nodes are left out there; a
 * platform that can tell returns true here and the grids describe themselves as on the phone.
 */
@Composable
fun rememberAccessibilityOn(): Boolean = false

private val lastingMeasurers = HashMap<List<Any>, Pair<FontFamily.Resolver, TextMeasurer>>()

/**
 * A text measurer that outlives the view using it: a view built again on a switch finds every day
 * number and label it laid out before still laid out, so its first frame draws instead of measuring.
 * One per [name], density and layout direction, kept for the life of the app. A window has a font
 * resolver of its own, so a window built again replaces the measurer rather than adding one.
 */
@Composable
fun rememberLastingMeasurer(name: String, cacheSize: Int): TextMeasurer {
    val resolver = LocalFontFamilyResolver.current
    val density = LocalDensity.current
    val dir = LocalLayoutDirection.current
    return remember(name, resolver, density, dir) {
        val key = listOf(name, density.density, density.fontScale, dir)
        lastingMeasurers[key]?.takeIf { it.first === resolver }?.second
            ?: TextMeasurer(resolver, density, dir, cacheSize).also { lastingMeasurers[key] = resolver to it }
    }
}
