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

    /** Draws [text] with its top at [top], from [left], cut at [right]. */
    fun DrawScope.draw(text: String, left: Float, top: Float, right: Float, sizePx: Float, color: Color, weight: Int = 500, strike: Boolean = false, alpha: Float = 1f) {
        if (right <= left || text.isEmpty()) return
        val pen = pen(sizePx, weight)
        val p = pen.paint
        p.color = color.copy(alpha = color.alpha * alpha).toArgb()
        p.isStrikeThruText = strike
        clipRect(left, top - 2f, right, top + pen.height + 2f) {
            drawContext.canvas.nativeCanvas.drawText(text, left, top - pen.ascent, p)
        }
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
