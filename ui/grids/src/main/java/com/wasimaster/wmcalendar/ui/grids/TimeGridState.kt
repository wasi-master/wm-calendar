package com.wasimaster.wmcalendar.ui.grids

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmsuite.time.ofEpochDay
import com.wasimaster.wmsuite.time.previousOrSame
import com.wasimaster.wmsuite.time.toEpochDay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** How a horizontal swipe settles. */
enum class DaySnap { DAY, PAGE, WEEK, FREE }

/**
 * Where a day or week view is: the day at its left edge (fractional while it moves), how many
 * days it shows (fractional while it morphs between Day, 3-day and Week), the hour height and
 * the vertical scroll. Day, N-day and Week are one component at different [daysVisible], so
 * moving between them is a morph and never a jump.
 */
@Stable
class TimeGridState private constructor(at: Float, days: Float, hourHeightDp: Float, val scrollToHour: Float) {
    constructor(anchor: LocalDate, days: Int, hourHeightDp: Float, scrollToHour: Float = 8f) :
        this(anchor.toEpochDay().toFloat(), days.toFloat(), hourHeightDp, scrollToHour)

    /** The left edge, as an epoch day. */
    val position = Animatable(at)
    val daysVisible = Animatable(days)
    var hourHeightDp by mutableFloatStateOf(hourHeightDp)
    /** Vertical scroll in px; set to [scrollToHour] on first layout. */
    var scrollY by mutableFloatStateOf(-1f)
    var maxScrollY by mutableFloatStateOf(0f)
    var snap by mutableStateOf(DaySnap.PAGE)
    var firstDay by mutableStateOf(DayOfWeek.MONDAY)

    /** True while a finger moves the grid, so a caller can hold back heavy work. */
    var interacting by mutableStateOf(false)
        internal set

    val leftDay: LocalDate get() = LocalDate.ofEpochDay(floor(position.value).toLong())

    /** The day under the middle of the screen, what "the day you are on" means for a title. */
    val centerDay: LocalDate get() = LocalDate.ofEpochDay(floor(position.value + daysVisible.value / 2f - 0.001f).toLong())

    /** The days at least partly on screen. */
    val visible: DayRange
        get() {
            val a = floor(position.value).toLong()
            val b = ceil(position.value + daysVisible.value).toLong() - 1
            return DayRange(LocalDate.ofEpochDay(a), LocalDate.ofEpochDay(maxOf(a, b)))
        }

    /** Where a swipe from [from] should come to rest, given where it was flung to. */
    fun settle(projected: Float, from: Float): Float {
        val n = daysVisible.value.roundToInt().coerceAtLeast(1)
        return when (snap) {
            DaySnap.FREE -> projected
            DaySnap.DAY -> projected.roundToInt().toFloat()
            DaySnap.PAGE, DaySnap.WEEK -> {
                if (snap == DaySnap.WEEK || n == 7) {
                    // Whole weeks starting on the week's first day.
                    val start = LocalDate.ofEpochDay(from.roundToInt().toLong()).previousOrSame(firstDay).toEpochDay().toFloat()
                    val pages = ((projected - start) / 7f).roundToInt().coerceIn(-1, 1)
                    start + pages * 7f
                } else {
                    val pages = ((projected - from) / n).roundToInt().coerceIn(-1, 1)
                    from.roundToInt().toFloat() + pages * n
                }
            }
        }
    }

    /** Brings [date] into view: as the first day, or the first day of its week in week mode. */
    suspend fun goTo(date: LocalDate, spec: AnimationSpec<Float>) {
        position.animateTo(target(date), spec)
    }

    fun target(date: LocalDate): Float {
        val n = daysVisible.targetValue.roundToInt()
        val d = if (n == 7 || snap == DaySnap.WEEK) date.previousOrSame(firstDay) else date
        return d.toEpochDay().toFloat()
    }

    suspend fun snapTo(date: LocalDate) = position.snapTo(target(date))

    /** Morphs to showing [days] days, keeping [anchor] on screen. */
    suspend fun morphTo(days: Int, anchor: LocalDate, spec: AnimationSpec<Float>) {
        val start = if (days == 7) anchor.previousOrSame(firstDay) else anchor
        coroutineScope {
            launch { daysVisible.animateTo(days.toFloat(), spec) }
            launch { position.animateTo(start.toEpochDay().toFloat(), spec) }
        }
    }

    companion object {
        /**
         * Where the grid stands, how many days, the hour height a pinch left and the scroll, kept
         * across a rotation or a trip to the editor: coming back must not jump to another week or zoom.
         */
        val Saver: Saver<TimeGridState, Any> = listSaver(
            save = { listOf(it.position.targetValue, it.daysVisible.targetValue, it.hourHeightDp, it.scrollToHour, it.scrollY) },
            // A shape this build does not know (saved by another version) starts afresh rather than crashing.
            restore = { v -> runCatching { TimeGridState(v[0], v[1], v[2], v[3]).also { it.scrollY = v[4] } }.getOrNull() },
        )
    }
}
