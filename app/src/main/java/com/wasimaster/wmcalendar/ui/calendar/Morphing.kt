package com.wasimaster.wmcalendar.ui.calendar

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import com.wasimaster.wmcalendar.ui.grids.MorphItem
import com.wasimaster.wmcalendar.ui.grids.MorphRegistry
import com.wasimaster.wmcalendar.ui.kit.LocalMotion

/** One switch of view that flies its events: what the old view showed, and a serial to restart on. */
@Immutable
class MorphRun(val id: Int, val from: Map<String, MorphItem>)

/** How long a morph runs, ms, at normal speed. */
const val MORPH_MS = 520

private val Settle = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
private const val MAX_ITEMS = 90

/**
 * Flies each event from where the old view drew it to where the new view draws it: its box, its
 * colour, its corners and its words all travel, the ones lower down leaving a little later, so the
 * switch reads as one set of events rearranging rather than one picture swapped for another.
 * Events only the old view had fade where they were; ones only the new view has settle in.
 */
@Composable
fun MorphOverlay(
    run: MorphRun?,
    registry: MorphRegistry,
    /** How hidden the new view is, 1 to 0: it shows only as the events land, written here, read in its layer. */
    veil: androidx.compose.runtime.MutableFloatState,
    onDone: () -> Unit,
) {
    if (run == null) return
    val motion = LocalMotion.current
    val measurer = rememberTextMeasurer(cacheSize = 256)
    val progress = remember(run.id) { Animatable(0f) }
    val fade = remember(run.id) { Animatable(1f) }
    // The pick-up before the flight: the events rise a little while the new view gets its events ready.
    val lift = remember(run.id) { Animatable(0f) }
    var to by remember(run.id) { mutableStateOf<Map<String, MorphItem>?>(null) }
    val done by rememberUpdatedState(onDone)
    val speed = motion.speed.coerceAtLeast(0.1f)
    LaunchedEffect(run.id) {
        veil.floatValue = 1f
        try {
        kotlinx.coroutines.coroutineScope {
            launch { lift.animateTo(1f, tween((170 / speed).toInt(), easing = Settle)) }
            // The new view loads its events off the main thread: wait for them, a frame at a time, but not for long.
            val start = withFrameNanos { it }
            var snap: Map<String, MorphItem>
            do {
                val now = withFrameNanos { it }
                snap = registry.snapshot()
            } while (snap.isEmpty() && now - start < 500_000_000L)
            to = snap
            launch {
                // The new view comes up under the events as they land: it watches the flight, never drives it.
                androidx.compose.runtime.snapshotFlow { progress.value }.first { it >= 0.62f }
                androidx.compose.animation.core.animate(1f, 0f, animationSpec = tween((220 / speed).toInt())) { v, _ -> veil.floatValue = v }
            }
            progress.animateTo(1f, tween((MORPH_MS / speed).toInt(), easing = LinearEasing))
        }
        } finally {
            // Whatever ends the flight, the new view is never left hidden.
            veil.floatValue = 0f
        }
        fade.animateTo(0f, tween((120 / speed).toInt()))
        done()
    }
    val dest = to
    // Words laid out once per item at both ends, so a frame only moves and fades them.
    val plan = remember(run.id, dest) { planOf(run.from, dest) }
    val laid = remember(plan) {
        plan.map { m ->
            fun lay(it: MorphItem?): TextLayoutResult? = it?.let { item ->
                measurer.measure(
                    item.title,
                    TextStyle(fontSize = item.textSp.sp, fontWeight = FontWeight.Medium, color = item.text),
                    overflow = TextOverflow.Clip, softWrap = false, maxLines = 1,
                    constraints = Constraints(maxWidth = (item.rect.width.toInt() * 3).coerceAtLeast(1)),
                )
            }
            lay(m.a) to lay(m.b)
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        val t = progress.value
        val alpha = fade.value
        val pad = 5.dp.toPx()
        val up = lift.value
        val shadow = 3.dp.toPx()
        plan.forEachIndexed { n, m ->
            // Each item starts after its own small delay, then settles with Material's emphasized curve.
            val local = Settle.transform(((t - m.delay) / (1f - m.delay)).coerceIn(0f, 1f))
            val a = m.a
            val b = m.b
            val (ta, tb) = laid[n]
            when {
                a != null && b != null && dest != null -> {
                    // Still a little lifted as it leaves, settling as it lands.
                    val rise = up * (1f - local)
                    val r = lerp(a.rect, b.rect, local).scaleAbout(1f + 0.04f * rise)
                    if (rise > 0.01f) drawRoundRect(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.22f * rise * alpha), r.topLeft + Offset(0f, shadow * rise), r.size, CornerRadius(a.corner + (b.corner - a.corner) * local))
                    val fill = lerp(a.fill, b.fill, local)
                    val corner = a.corner + (b.corner - a.corner) * local
                    drawRoundRect(fill.copy(alpha = fill.alpha * alpha), r.topLeft, r.size, CornerRadius(corner))
                    clipRect(r.left, r.top, r.right, r.bottom) {
                        val wa = (1f - local * 2f).coerceIn(0f, 1f) * alpha
                        val wb = (local * 2f - 1f).coerceIn(0f, 1f) * alpha
                        ta?.let { if (wa > 0f) drawText(it, topLeft = textAt(r, it, pad), alpha = wa) }
                        tb?.let { if (wb > 0f) drawText(it, topLeft = textAt(r, it, pad), alpha = wb) }
                    }
                }
                a != null -> {
                    // Only the old view had it, or the new one has not answered yet: it fades where it is.
                    val gone = if (dest == null) 0f else (local * 2.2f).coerceIn(0f, 1f)
                    val k = 1f - gone
                    if (k > 0f) {
                        val rise = if (dest == null) up else up * k
                        val r = a.rect.scaleAbout((1f - 0.12f * gone) * (1f + 0.04f * rise))
                        if (rise > 0.01f) drawRoundRect(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.22f * rise * k * alpha), r.topLeft + Offset(0f, shadow * rise), r.size, CornerRadius(a.corner))
                        drawRoundRect(a.fill.copy(alpha = a.fill.alpha * k * alpha), r.topLeft, r.size, CornerRadius(a.corner))
                        ta?.let { clipRect(r.left, r.top, r.right, r.bottom) { drawText(it, topLeft = textAt(r, it, pad), alpha = k * alpha) } }
                    }
                }
                b != null -> {
                    // New here: it grows into place in the second half.
                    val k = ((local - 0.45f) / 0.55f).coerceIn(0f, 1f)
                    if (k > 0f) {
                        val r = b.rect.scaleAbout(0.85f + 0.15f * k)
                        drawRoundRect(b.fill.copy(alpha = b.fill.alpha * k * alpha), r.topLeft, r.size, CornerRadius(b.corner))
                        tb?.let { clipRect(r.left, r.top, r.right, r.bottom) { drawText(it, topLeft = textAt(r, it, pad), alpha = k * alpha) } }
                    }
                }
            }
        }
    }
}

/** A pair to fly (or one end only), and how long it waits to start, as a share of the run. */
private class Flight(val a: MorphItem?, val b: MorphItem?, val delay: Float)

private fun planOf(from: Map<String, MorphItem>, to: Map<String, MorphItem>?): List<Flight> {
    val keys = LinkedHashSet<String>()
    from.keys.take(MAX_ITEMS).forEach { keys += it }
    to?.keys?.take(MAX_ITEMS)?.forEach { keys += it }
    val items = keys.map { from[it] to to?.get(it) }
    // Lower items leave a little later: a cascade from the top, at most a fifth of the run.
    val tops = items.map { (a, b) -> (a ?: b)!!.rect.top }
    val lo = tops.minOrNull() ?: 0f
    val hi = (tops.maxOrNull() ?: 0f).coerceAtLeast(lo + 1f)
    return items.mapIndexed { n, (a, b) -> Flight(a, b, 0.2f * (tops[n] - lo) / (hi - lo)) }
}

private fun textAt(r: Rect, t: TextLayoutResult, pad: Float): Offset {
    val h = t.size.height.toFloat()
    val y = if (r.height < h + pad * 2) r.top + (r.height - h) / 2f else r.top + pad * 0.6f
    return Offset(r.left + pad, y)
}

private fun Rect.scaleAbout(k: Float): Rect {
    val c = center
    val s = Size(width * k, height * k)
    return Rect(Offset(c.x - s.width / 2f, c.y - s.height / 2f), s)
}
