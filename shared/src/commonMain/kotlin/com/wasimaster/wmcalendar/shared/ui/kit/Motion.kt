package com.wasimaster.wmcalendar.shared.ui.kit

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** How much moves. Every level still follows the pointer; only what plays on its own changes. */
enum class MotionLevel { OFF, REDUCED, STANDARD, EXPRESSIVE }

/**
 * The motion tokens. Under a finger or the mouse ([snap]), changing place ([glide]), arriving
 * with some joy ([lively]), and large slow things ([slow]). Speed scales durations by 1/speed and
 * stiffness by speed², so a spring keeps its shape and only runs faster or slower.
 *
 * Every animation in the app reads these through [LocalMotion]; none builds its own spring.
 */
@Immutable
class Motion(val level: MotionLevel, val speed: Float) {
    val still: Boolean get() = level == MotionLevel.OFF
    val reduced: Boolean get() = level == MotionLevel.OFF || level == MotionLevel.REDUCED
    val expressive: Boolean get() = level == MotionLevel.EXPRESSIVE

    private fun <T> springOf(damping: Float, stiffness: Float): FiniteAnimationSpec<T> = when (level) {
        MotionLevel.OFF -> androidx.compose.animation.core.snap()
        MotionLevel.REDUCED -> spring(dampingRatio = 1f, stiffness = stiffness * speed * speed)
        MotionLevel.STANDARD -> spring(damping, stiffness * speed * speed)
        MotionLevel.EXPRESSIVE -> spring((damping - 0.07f).coerceAtLeast(0.45f), stiffness * speed * speed)
    }

    fun <T> snap(): FiniteAnimationSpec<T> = springOf(0.86f, 900f)
    fun <T> glide(): FiniteAnimationSpec<T> = springOf(0.92f, 320f)
    fun <T> lively(): FiniteAnimationSpec<T> = springOf(0.62f, 420f)
    fun <T> slow(): FiniteAnimationSpec<T> = springOf(Spring.DampingRatioNoBouncy, 90f)

    fun <T> tween(ms: Int, delay: Int = 0): FiniteAnimationSpec<T> =
        if (still) androidx.compose.animation.core.snap() else androidx.compose.animation.core.tween((ms / speed).toInt(), (delay / speed).toInt(), FastOutSlowInEasing)

    /** Material's emphasized deceleration: things arriving, fast then settling, as Google Calendar opens an event. */
    fun <T> enter(ms: Int, delay: Int = 0): FiniteAnimationSpec<T> =
        if (still) androidx.compose.animation.core.snap() else androidx.compose.animation.core.tween((ms / speed).toInt(), (delay / speed).toInt(), EmphasizedDecelerate)

    /** Material's emphasized acceleration: things leaving, slow then gone. */
    fun <T> exit(ms: Int, delay: Int = 0): FiniteAnimationSpec<T> =
        if (still) androidx.compose.animation.core.snap() else androidx.compose.animation.core.tween((ms / speed).toInt(), (delay / speed).toInt(), EmphasizedAccelerate)

    /**
     * Material's emphasized curve, for something that changes shape on screen (Google Calendar's event
     * page growing out of the event): a gentle start, a quick middle, a long soft landing.
     */
    fun <T> emphasized(ms: Int, delay: Int = 0): FiniteAnimationSpec<T> =
        if (still) androidx.compose.animation.core.snap() else androidx.compose.animation.core.tween((ms / speed).toInt(), (delay / speed).toInt(), Emphasized)

    fun <T> fadeIn(): FiniteAnimationSpec<T> = tween(180, 50)
    fun <T> fadeOut(): FiniteAnimationSpec<T> = tween(140)

    /** A spring for a value that tracks a gesture's release: never bouncy, always fast. */
    fun <T> release(): FiniteAnimationSpec<T> = if (still) androidx.compose.animation.core.snap() else spring(1f, 700f * speed * speed)

    companion object {
        val Default = Motion(MotionLevel.STANDARD, 1f)
    }
}

/**
 * Material's emphasized easing: two cubic curves joined at (0.1667, 0.4), as the phone draws it
 * with a path. Each is solved for its x by halving, which is exact enough for any frame.
 */
private object EmphasizedEasing : Easing {
    private fun cubic(a: Float, b: Float, c: Float, d: Float, t: Float): Float {
        val u = 1f - t
        return u * u * u * a + 3f * u * u * t * b + 3f * u * t * t * c + t * t * t * d
    }

    private fun segment(x: Float, x0: Float, x1: Float, x2: Float, x3: Float, y0: Float, y1: Float, y2: Float, y3: Float): Float {
        var lo = 0f
        var hi = 1f
        repeat(24) {
            val mid = (lo + hi) / 2f
            if (cubic(x0, x1, x2, x3, mid) < x) lo = mid else hi = mid
        }
        return cubic(y0, y1, y2, y3, (lo + hi) / 2f)
    }

    override fun transform(fraction: Float): Float = when {
        fraction <= 0f -> 0f
        fraction >= 1f -> 1f
        fraction < 0.166666f -> segment(fraction, 0f, 0.05f, 0.133333f, 0.166666f, 0f, 0f, 0.06f, 0.4f)
        else -> segment(fraction, 0.166666f, 0.208333f, 0.25f, 1f, 0.4f, 0.82f, 1f, 1f)
    }
}

private val Emphasized: Easing = EmphasizedEasing
private val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
private val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

val LocalMotion = staticCompositionLocalOf { Motion.Default }

/** Which kinds of touch feedback are on, and how strong. */
@Immutable
data class HapticSpec(
    val enabled: Boolean = true,
    val drag: Boolean = true,
    val scrub: Boolean = true,
    val confirm: Boolean = true,
    val paging: Boolean = false,
    /** 0.2 to 1. */
    val strength: Float = 0.7f,
)

/**
 * Touch feedback, through the platform's own: a desktop or a browser has none and these do
 * nothing there, a touch screen that has some gets it. The calls are the phone's, so the code
 * that gives feedback reads the same everywhere.
 */
@Stable
class Haptics(private val feedback: HapticFeedback, private val spec: HapticSpec) {
    private fun give(on: Boolean, type: HapticFeedbackType) {
        if (spec.enabled && on) feedback.performHapticFeedback(type)
    }

    /** One step of a drag, a snap line crossed. */
    fun tick() = give(spec.drag, HapticFeedbackType.TextHandleMove)

    /** One step of a scrub across days or hours. */
    fun scrub() = give(spec.scrub, HapticFeedbackType.TextHandleMove)

    fun click() = give(true, HapticFeedbackType.TextHandleMove)

    /** Something was picked up. */
    fun lift() = give(spec.drag, HapticFeedbackType.LongPress)

    fun page() = give(spec.paging, HapticFeedbackType.TextHandleMove)

    /** It worked. */
    fun confirm() = give(spec.confirm, HapticFeedbackType.LongPress)

    /** It did not. */
    fun reject() = give(true, HapticFeedbackType.LongPress)
}

val LocalHapticSpec = staticCompositionLocalOf { HapticSpec() }

@Composable
fun rememberHaptics(): Haptics {
    val feedback = LocalHapticFeedback.current
    val spec = LocalHapticSpec.current
    return remember(feedback, spec) { Haptics(feedback, spec) }
}

/**
 * A press that gives a little under the pointer and springs back on release: the thing pressed
 * shrinks to [to] while held. Read in the layer only, so it never recomposes what it wraps.
 */
@Composable
fun Modifier.pressDip(source: InteractionSource, to: Float = 0.96f): Modifier {
    val motion = LocalMotion.current
    if (motion.still) return this
    val scale = remember { Animatable(1f) }
    LaunchedEffect(source) {
        val scope = this
        var job: Job? = null
        source.interactions.collect { i ->
            val target = when (i) {
                is PressInteraction.Press -> to
                is PressInteraction.Release, is PressInteraction.Cancel -> 1f
                else -> return@collect
            }
            job?.cancel()
            // In quickly, back with a small spring.
            job = scope.launch { scale.animateTo(target, if (target < 1f) motion.snap() else motion.lively()) }
        }
    }
    return this.then(Modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value })
}
