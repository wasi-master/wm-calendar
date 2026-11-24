package com.wasimaster.wmcalendar.ui.grids

import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb

/**
 * One line of text drawn straight with a paint, for chip titles: no paragraph is laid out, so a
 * month page with a hundred chips draws in a fraction of the time [androidx.compose.ui.text.TextMeasurer]
 * takes. The words run to the clip and stop there, as the chips cut them.
 */
class FastText {
    /** A paint and its font's measures, read once: asking a paint for them allocates every time. */
    private class Pen(val paint: Paint, val ascent: Float, val height: Float)
    private val pens = HashMap<Int, Pen>()

    private fun pen(sizePx: Float, weight: Int): Pen = pens.getOrPut((sizePx * 10).toInt() * 1000 + weight) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            textSize = sizePx
            typeface = if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, weight, false)
            else if (weight >= 600) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        val fm = p.fontMetrics
        Pen(p, fm.ascent, fm.descent - fm.ascent)
    }

    /** Line height for text of [sizePx], so callers can centre it. */
    fun height(sizePx: Float, weight: Int = 500): Float = pen(sizePx, weight).height

    /** Draws [text] with its top at [top], from [left], cut at [right], or ending in an ellipsis there when [ellipsize]. */
    fun DrawScope.draw(text: String, left: Float, top: Float, right: Float, sizePx: Float, color: Color, weight: Int = 500, strike: Boolean = false, alpha: Float = 1f, ellipsize: Boolean = false) {
        if (right <= left || text.isEmpty()) return
        val pen = pen(sizePx, weight)
        val p = pen.paint
        p.color = color.copy(alpha = color.alpha * alpha).toArgb()
        p.isStrikeThruText = strike
        if (ellipsize) {
            val room = right - left
            val all = p.breakText(text, true, room, null)
            val shown = if (all >= text.length) text else {
                val n = p.breakText(text, true, room - p.measureText(ELLIPSIS), null)
                text.substring(0, n).trimEnd() + ELLIPSIS
            }
            drawContext.canvas.nativeCanvas.drawText(shown, left, top - pen.ascent, p)
            return
        }
        clipRect(left, top - 2f, right, top + pen.height + 2f) {
            drawContext.canvas.nativeCanvas.drawText(text, left, top - pen.ascent, p)
        }
    }

    companion object {
        private const val ELLIPSIS = "\u2026"

        /** One for every card drawn on the main thread: its paints are set afresh for each line drawn. */
        val shared = FastText()
    }
}

/** Whether an accessibility service is on, kept current as services start and stop. */
@androidx.compose.runtime.Composable
fun rememberAccessibilityOn(): Boolean {
    val context = androidx.compose.ui.platform.LocalContext.current
    val am = androidx.compose.runtime.remember(context) { context.getSystemService(android.view.accessibility.AccessibilityManager::class.java) }
    val on = androidx.compose.runtime.remember(am) { androidx.compose.runtime.mutableStateOf(am?.isEnabled == true) }
    androidx.compose.runtime.DisposableEffect(am) {
        val l = android.view.accessibility.AccessibilityManager.AccessibilityStateChangeListener { on.value = it }
        am?.addAccessibilityStateChangeListener(l)
        onDispose { am?.removeAccessibilityStateChangeListener(l) }
    }
    return on.value
}

private val lastingMeasurers = HashMap<List<Any>, androidx.compose.ui.text.TextMeasurer>()

/**
 * A text measurer that outlives the view using it: a view built again on a switch finds every day
 * number and label it laid out before still laid out, so its first frame draws instead of measuring.
 * One per [name], density and font setup, kept for the life of the process.
 */
@androidx.compose.runtime.Composable
fun rememberLastingMeasurer(name: String, cacheSize: Int): androidx.compose.ui.text.TextMeasurer {
    val resolver = androidx.compose.ui.platform.LocalFontFamilyResolver.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val dir = androidx.compose.ui.platform.LocalLayoutDirection.current
    return androidx.compose.runtime.remember(name, resolver, density, dir) {
        synchronized(lastingMeasurers) {
            lastingMeasurers.getOrPut(listOf(name, resolver, density.density, density.fontScale, dir)) {
                androidx.compose.ui.text.TextMeasurer(resolver, density, dir, cacheSize)
            }
        }
    }
}
