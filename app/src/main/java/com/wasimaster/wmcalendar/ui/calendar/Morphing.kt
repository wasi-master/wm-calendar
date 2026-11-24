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
import androidx.compose.ui.graphics.graphicsLayer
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
import com.wasimaster.wmcalendar.ui.grids.MorphItem
import com.wasimaster.wmcalendar.ui.grids.MorphRegistry
import com.wasimaster.wmcalendar.ui.kit.LocalMotion

/** One switch of view that flies its events: what the old view showed, and a serial to restart on. */
@Immutable
class MorphRun(val id: Int, val from: Map<String, MorphItem>)

/** How long a morph runs, ms, at normal speed: about as long as Google Calendar's, which feels instant. */
const val MORPH_MS = 300

/** A quick, even flight that eases into place without a long creeping tail. */
private val Settle = CubicBezierEasing(0.3f, 0f, 0.2f, 1f)
private const val MAX_ITEMS = 70
/** How long the flight waits for the new view to report where its events are, ns: a few frames at most. */
private const val WAIT_NS = 180_000_000L

/**
 * Flies each event from where the old view drew it to where the new view draws it: its box, its
 * colour, its corners and its words all travel, the ones lower down leaving a touch later, so the
 * switch reads as one set of events rearranging rather than one picture swapped for another.
 * Events only the old view had fade where they were; ones only the new view has settle in.
 *
 * It starts on the frame the new view first draws (its events come from [Loaded], so that is the
 * next frame), never lifts or holds still, and brings the new view up under the events as they land.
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
    val progress = remember(run.id) { Animatable(0f) }
    val fade = remember(run.id) { Animatable(1f) }
    var to by remember(run.id) { mutableStateOf<Map<String, MorphItem>?>(null) }
    // Where the new view draws each event this frame: it may still be settling (a header opening, a
    // list scrolling to its day), so the events aim for where their places are now, not where they were.
    val live = remember(run.id) { arrayOf<Map<String, MorphItem>>(emptyMap()) }
    val done by rememberUpdatedState(onDone)
    val speed = motion.speed.coerceAtLeast(0.1f)
    LaunchedEffect(run.id) {
        veil.floatValue = 1f
        try {
            // The new view reports once it has drawn: usually the very next frame.
            val start = withFrameNanos { it }
            var snap = registry.arrivals()
            while (snap.isEmpty()) {
                val now = withFrameNanos { it }
                snap = registry.arrivals()
                if (now - start > WAIT_NS) break
            }
            to = snap
            live[0] = snap
            if (snap.isEmpty()) {
                // Nowhere to land: the old events fade as the new view comes up, with no flight.
                launch { fade.animateTo(0f, tween((150 / speed).toInt())) }
                androidx.compose.animation.core.animate(1f, 0f, animationSpec = tween((200 / speed).toInt())) { v, _ -> veil.floatValue = v }
            } else {
                // The new view rises under the events only as they near their places, so by the time
                // they land their places are drawn beneath them and the hand-over cannot be seen.
                progress.animateTo(1f, tween((MORPH_MS / speed).toInt(), easing = LinearEasing)) {
                    registry.arrivals().let { if (it.isNotEmpty()) live[0] = it }
                    veil.floatValue = 1f - Settle.transform(((value - 0.35f) / 0.4f).coerceIn(0f, 1f))
                }
            }
        } finally {
            // Whatever ends the flight, the new view is never left hidden.
            veil.floatValue = 0f
        }
        if (fade.value > 0f) fade.animateTo(0f, tween((60 / speed).toInt()))
        done()
    }
    val dest = to
    val plan = remember(run.id, dest) { planOf(run.from, dest) }
    // Titles drawn straight with a paint: nothing to lay out when the flight starts, however many events fly.
    val fast = remember { com.wasimaster.wmcalendar.ui.grids.FastText() }
    // A layer of its own: each frame of the flight redraws only the flight, not the views under it.
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        val t = progress.value
        // The flight hands over to the new view as it lands: by then each event sits over its own
        // place, so fading the flight out shows the same event, drawn by the view, with no pop.
        val alpha = fade.value * (1f - ((t - 0.7f) / 0.2f).coerceIn(0f, 1f))
        val pad = 5.dp.toPx()
        plan.forEach { m ->
            // Each item starts after its own small delay, then settles into place.
            val raw = ((t - m.delay) / (1f - m.delay)).coerceIn(0f, 1f)
            val local = Settle.transform(raw)
            val a = m.a
            val b = m.b?.let { live[0][m.key] ?: it }
            when {
                a != null && b != null && dest != null -> {
                    val r = lerp(a.rect, b.rect, local)
                    val fill = lerp(a.fill, b.fill, local)
                    val corner = a.corner + (b.corner - a.corner) * local
                    drawRoundRect(fill.copy(alpha = fill.alpha * alpha), r.topLeft, r.size, CornerRadius(corner))
                    // The words cross over early in the flight, never leaving the box blank.
                    // and leave before the landing, where the new view's own words, laid out its way, take over.
                    val wa = (1f - raw * 2.5f).coerceIn(0f, 1f) * alpha
                    val wb = minOf((raw - 0.2f) * 2.5f, (0.75f - t) * 5f).coerceIn(0f, 1f) * alpha
                    if (wa > 0f) title(fast, a, r, pad, wa)
                    if (wb > 0f) title(fast, b, r, pad, wb)
                }
                a != null -> {
                    // Only the old view had it, or the new one has not answered yet: it fades where it is.
                    val gone = if (dest == null) 0f else Settle.transform((raw * 2.5f).coerceIn(0f, 1f))
                    val k = 1f - gone
                    if (k > 0f) {
                        val r = a.rect.scaleAbout(1f - 0.08f * gone)
                        drawRoundRect(a.fill.copy(alpha = a.fill.alpha * k * alpha), r.topLeft, r.size, CornerRadius(a.corner))
                        title(fast, a, r, pad, k * alpha)
                    }
                }
                b != null -> {
                    // New here: it settles in as the others land.
                    val k = Settle.transform(((raw - 0.3f) / 0.5f).coerceIn(0f, 1f))
                    if (k > 0f) {
                        val r = b.rect.scaleAbout(0.92f + 0.08f * k)
                        drawRoundRect(b.fill.copy(alpha = b.fill.alpha * k * alpha), r.topLeft, r.size, CornerRadius(b.corner))
                        title(fast, b, r, pad, k * alpha)
                    }
                }
            }
        }
    }
}

/** A pair to fly (or one end only), and how long it waits to start, as a share of the run. */
private class Flight(val key: String, val a: MorphItem?, val b: MorphItem?, val delay: Float)

private fun planOf(from: Map<String, MorphItem>, to: Map<String, MorphItem>?): List<Flight> {
    // Events both views show fly first: they are the ones the eye follows. Then the ones leaving, then the ones arriving.
    val keys = LinkedHashSet<String>()
    if (to != null) from.keys.filter { it in to }.forEach { keys += it }
    from.keys.forEach { if (keys.size < MAX_ITEMS) keys += it }
    to?.keys?.forEach { if (keys.size < MAX_ITEMS) keys += it }
    val list = keys.toList()
    val items = list.map { from[it] to to?.get(it) }
    // Lower items leave a little later: a cascade from the top, at most an eighth of the run.
    val tops = items.map { (a, b) -> (a ?: b)!!.rect.top }
    val lo = tops.minOrNull() ?: 0f
    val hi = (tops.maxOrNull() ?: 0f).coerceAtLeast(lo + 1f)
    return items.mapIndexed { n, (a, b) -> Flight(list[n], a, b, 0.12f * (tops[n] - lo) / (hi - lo)) }
}

/** [item]'s title inside [r]: centred in a short box, near the top of a tall one, cut at its right edge. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.title(fast: com.wasimaster.wmcalendar.ui.grids.FastText, item: MorphItem, r: Rect, pad: Float, alpha: Float) {
    val sizePx = item.textSp.sp.toPx()
    val h = fast.height(sizePx)
    val y = if (r.height < h + pad * 2) r.top + (r.height - h) / 2f else r.top + pad * 0.6f
    with(fast) { draw(item.title, r.left + pad, y, r.right - pad / 2f, sizePx, item.text, alpha = alpha) }
}

private fun Rect.scaleAbout(k: Float): Rect {
    val c = center
    val s = Size(width * k, height * k)
    return Rect(Offset(c.x - s.width / 2f, c.y - s.height / 2f), s)
}
