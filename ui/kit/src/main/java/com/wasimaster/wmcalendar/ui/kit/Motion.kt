package com.wasimaster.wmcalendar.ui.kit

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** How much moves. Every level still follows the finger; only what plays on its own changes. */
enum class MotionLevel { OFF, REDUCED, STANDARD, EXPRESSIVE }

/**
 * The motion tokens. Under a finger ([snap]), changing place ([glide]), arriving with some joy
 * ([lively]), and large slow things ([slow]). Speed scales durations by 1/speed and stiffness by
 * speed², so a spring keeps its shape and only runs faster or slower.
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

private val Emphasized = androidx.compose.animation.core.PathEasing(androidx.compose.ui.graphics.Path().apply {
    moveTo(0f, 0f)
    cubicTo(0.05f, 0f, 0.133333f, 0.06f, 0.166666f, 0.4f)
    cubicTo(0.208333f, 0.82f, 0.25f, 1f, 1f, 1f)
})
private val EmphasizedDecelerate = androidx.compose.animation.core.CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
private val EmphasizedAccelerate = androidx.compose.animation.core.CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

val LocalMotion = staticCompositionLocalOf { Motion.Default }

fun Context.systemAnimationsOff(): Boolean =
    Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/** Whether "Remove animations" is on, kept current while the app is open. */
@Composable
fun rememberSystemAnimationsOff(): Boolean {
    val context = LocalContext.current
    val off = remember { mutableStateOf(context.systemAnimationsOff()) }
    DisposableEffect(context) {
        val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                off.value = context.systemAnimationsOff()
            }
        }
        context.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val watcher = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) off.value = context.systemAnimationsOff() }
        lifecycle.addObserver(watcher)
        onDispose { lifecycle.removeObserver(watcher) }
    }
    return off.value
}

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
 * Touch feedback, composed where the hardware can (a click primitive stops dead, raw vibration
 * feels mushy), and falling back to the view's own feedback where it cannot.
 */
@Stable
class Haptics(private val view: View, context: Context, private val spec: HapticSpec) {
    private val vibrator: Vibrator? = context.getSystemService(Vibrator::class.java)

    private fun composed(on: Boolean, primitive: Int, scale: Float, fallback: Int) {
        if (!spec.enabled || !on) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && vibrator?.areAllPrimitivesSupported(primitive) == true) {
            vibrator.vibrate(VibrationEffect.startComposition().addPrimitive(primitive, (scale * spec.strength).coerceIn(0.05f, 1f)).compose())
        } else {
            view.performHapticFeedback(fallback)
        }
    }

    /** One step of a drag, a snap line crossed. */
    fun tick() = composed(spec.drag, prim(TICK), 0.5f, HapticFeedbackConstants.CLOCK_TICK)

    /** One step of a scrub across days or hours. */
    fun scrub() = composed(spec.scrub, prim(TICK), 0.35f, HapticFeedbackConstants.CLOCK_TICK)

    fun click() = composed(true, prim(CLICK), 0.7f, HapticFeedbackConstants.KEYBOARD_TAP)

    /** Something was picked up. */
    fun lift() = composed(spec.drag, prim(THUD), 0.6f, HapticFeedbackConstants.LONG_PRESS)

    fun page() = composed(spec.paging, prim(TICK), 0.4f, HapticFeedbackConstants.CLOCK_TICK)

    /** It worked. */
    fun confirm() {
        if (!spec.enabled || !spec.confirm) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && vibrator?.areAllPrimitivesSupported(prim(CLICK), prim(THUD)) == true) {
            vibrator.vibrate(
                VibrationEffect.startComposition()
                    .addPrimitive(prim(CLICK), 0.5f * spec.strength)
                    .addPrimitive(prim(THUD), 0.6f * spec.strength, 70)
                    .compose(),
            )
        } else {
            // CONFIRM and REJECT exist from Android 11; older versions ignore them and give nothing.
            view.performHapticFeedback(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
        }
    }

    /** It did not. */
    fun reject() {
        if (!spec.enabled) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && vibrator?.areAllPrimitivesSupported(prim(CLICK)) == true) {
            vibrator.vibrate(
                VibrationEffect.startComposition()
                    .addPrimitive(prim(CLICK), 0.9f * spec.strength)
                    .addPrimitive(prim(CLICK), 0.9f * spec.strength, 90)
                    .compose(),
            )
        } else {
            view.performHapticFeedback(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS)
        }
    }

    private fun prim(kind: Int): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        when (kind) {
            TICK -> VibrationEffect.Composition.PRIMITIVE_TICK
            // THUD is Android 12's; on 11 a click stands in.
            THUD -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) VibrationEffect.Composition.PRIMITIVE_THUD else VibrationEffect.Composition.PRIMITIVE_CLICK
            else -> VibrationEffect.Composition.PRIMITIVE_CLICK
        }
    } else 0

    private companion object {
        const val TICK = 0
        const val CLICK = 1
        const val THUD = 2
    }
}

val LocalHapticSpec = staticCompositionLocalOf { HapticSpec() }

@Composable
fun rememberHaptics(): Haptics {
    val view = LocalView.current
    val context = LocalContext.current
    val spec = LocalHapticSpec.current
    return remember(view, context, spec) { Haptics(view, context, spec) }
}

/**
 * A press that gives a little under the finger and springs back on release: the thing pressed
 * shrinks to [to] while held. Read in the layer only, so it never recomposes what it wraps.
 */
@androidx.compose.runtime.Composable
fun androidx.compose.ui.Modifier.pressDip(source: androidx.compose.foundation.interaction.InteractionSource, to: Float = 0.96f): androidx.compose.ui.Modifier {
    val motion = LocalMotion.current
    if (motion.still) return this
    val scale = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(1f) }
    androidx.compose.runtime.LaunchedEffect(source) {
        val scope = this
        var job: kotlinx.coroutines.Job? = null
        source.interactions.collect { i ->
            val target = when (i) {
                is androidx.compose.foundation.interaction.PressInteraction.Press -> to
                is androidx.compose.foundation.interaction.PressInteraction.Release, is androidx.compose.foundation.interaction.PressInteraction.Cancel -> 1f
                else -> return@collect
            }
            job?.cancel()
            // In quickly, back with a small spring.
            job = scope.launch { scale.animateTo(target, if (target < 1f) motion.snap() else motion.lively()) }
        }
    }
    return this.then(androidx.compose.ui.Modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value })
}
