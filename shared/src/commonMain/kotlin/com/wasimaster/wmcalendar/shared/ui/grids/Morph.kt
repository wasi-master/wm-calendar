package com.wasimaster.wmcalendar.shared.ui.grids

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import com.wasimaster.wmcalendar.engine.Instance

/**
 * One event as a view shows it right now: where, in what colours, with what words. Rects are in
 * the coordinates of the view area, so two views' items can be flown from one to the other.
 */
@Immutable
data class MorphItem(
    val rect: Rect,
    val fill: Color,
    val text: Color,
    val title: String,
    /** Corner radius, px. */
    val corner: Float,
    /** Title size, sp. */
    val textSp: Float,
)

/**
 * Where each view's events are, asked for only at the moment of a switch: a view registers a
 * provider, and nothing is measured or stored while it scrolls or pages. The calendar screen reads
 * the old view's items before a switch and the new view's a frame after, and flies one to the other.
 */
class MorphRegistry {
    /** The view area every rect is given in. */
    var container: LayoutCoordinates? = null
    private val providers = ArrayList<() -> Map<String, MorphItem>>()
    private val retired = ArrayList<() -> Map<String, MorphItem>>()

    /**
     * What the showing views hold now, keyed by occurrence; empty when none reports anything. Every
     * page of a pager registers, and only the one on screen answers, so paging changes nothing here.
     */
    fun snapshot(): Map<String, MorphItem> = collect(skipRetired = false)

    /** What the view that has just come in holds, leaving out the one still fading away under it. */
    fun arrivals(): Map<String, MorphItem> = collect(skipRetired = true)

    /** Marks every provider now registered as the view being left: [arrivals] no longer asks it. */
    fun retire() {
        retired.clear()
        retired += providers
    }

    private fun collect(skipRetired: Boolean): Map<String, MorphItem> {
        val out = LinkedHashMap<String, MorphItem>()
        for (p in providers.toList()) {
            if (skipRetired && retired.any { it === p }) continue
            runCatching { p() }.getOrNull()?.forEach { (k, v) -> if (k !in out) out[k] = v }
        }
        return out
    }

    fun register(p: () -> Map<String, MorphItem>) {
        if (providers.none { it === p }) providers += p
    }

    fun unregister(p: () -> Map<String, MorphItem>) {
        providers.removeAll { it === p }
        retired.removeAll { it === p }
    }

    /** [local] inside [coords], moved into the view area; null when either is gone. */
    fun toContainer(coords: LayoutCoordinates?, local: Rect): Rect? {
        val c = container ?: return null
        if (coords == null || !coords.isAttached || !c.isAttached) return null
        val at = c.localPositionOf(coords, Offset.Zero)
        return local.translate(at)
    }

    /** Whether [r] is at least partly inside the view area. */
    fun onScreen(r: Rect): Boolean {
        val c = container ?: return false
        return r.right > 0f && r.bottom > 0f && r.left < c.size.width && r.top < c.size.height
    }
}

val LocalMorph = staticCompositionLocalOf<MorphRegistry?> { null }

/** Registers [provider] with the screen's registry for as long as [active] holds. */
@Composable
fun MorphSource(active: Boolean, provider: () -> Map<String, MorphItem>) {
    val registry = LocalMorph.current ?: return
    DisposableEffect(registry, active, provider) {
        if (active) registry.register(provider)
        onDispose { registry.unregister(provider) }
    }
}

/** The key two views share for one occurrence. */
fun morphKey(i: Instance): String = i.key.toString()

/**
 * A ring that ripples out of today's mark when Today is pressed, 0 to 1 while it runs: read in draw,
 * so it costs a redraw and never a recomposition.
 */
val LocalTodayPulse = staticCompositionLocalOf<State<Float>?> { null }
