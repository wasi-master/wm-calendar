package com.wasimaster.wmcalendar.shared.ui.grids

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.Status
import com.wasimaster.wmsuite.time.daysBetween
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.previousOrSame
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.number

/** How an event is drawn in a cell or a column. */
enum class ChipStyle {
    /** Solid in the event's colour. */
    FILLED,

    /** A light wash of the colour with a solid stripe at the start. */
    TINTED,

    /** Only an outline in the colour. */
    OUTLINED,

    /** A coloured dot before plain text: the quietest. */
    DOT,
}

/** Which week numbering the gutter shows. */
enum class WeekNumbers { NONE, ISO, US, FISCAL }

/** Extra marks a day can carry, from settings: a second calendar's date, the moon, the weather. */
@Immutable
data class DayMarks(val alt: String? = null, val moonPhase: Int? = null, val weather: String? = null, val holiday: Boolean = false)

/** Everything the grids read from settings, in one value so a change redraws once. */
@Immutable
data class GridStyle(
    val chipStyle: ChipStyle = ChipStyle.FILLED,
    val chipTextSp: Float = 11.5f,
    /** Lines an event's title may take in a month cell. */
    val chipLines: Int = 1,
    val showTimesInMonth: Boolean = false,
    val firstDay: DayOfWeek = DayOfWeek.MONDAY,
    val weekend: Set<DayOfWeek> = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
    val tintWeekends: Boolean = false,
    val weekNumbers: WeekNumbers = WeekNumbers.NONE,
    /** First month of the fiscal year, for [WeekNumbers.FISCAL]. */
    val fiscalStartMonth: Int = 1,
    val showOtherMonthDays: Boolean = true,
    val dimPast: Boolean = false,
    val overlap: OverlapLayout = OverlapLayout.SIDE_BY_SIDE,
    val maxColumns: Int = 3,
    /** Day and week views: the hours drawn, and the working hours shaded around. */
    val firstHour: Int = 0,
    val lastHour: Int = 24,
    val workStart: Int = 9 * 60,
    val workEnd: Int = 17 * 60,
    val shadeOffHours: Boolean = false,
    val snapMinutes: Int = 15,
    val use24h: Boolean = false,
    val showNowLine: Boolean = true,
    /** A pattern under each event, beside its colour, for people who cannot rely on colour. */
    val patterns: Boolean = false,
    val corner: Float = 6f,
)

/** A day's number of the ISO or US week, or the fiscal week from [GridStyle.fiscalStartMonth]. */
fun weekNumber(date: LocalDate, mode: WeekNumbers, fiscalStartMonth: Int = 1): Int? = when (mode) {
    WeekNumbers.NONE -> null
    WeekNumbers.ISO -> isoWeek(date)
    WeekNumbers.US -> usWeek(date)
    WeekNumbers.FISCAL -> {
        val startYear = if (date.month.number >= fiscalStartMonth) date.year else date.year - 1
        val start = LocalDate(startYear, fiscalStartMonth, 1)
        (start.daysBetween(date) / 7 + 1).toInt()
    }
}

/** ISO 8601: weeks from Monday, the first being the one with the year's first Thursday. */
internal fun isoWeek(date: LocalDate): Int {
    val thursday = date.plusDays(4 - date.dayOfWeek.isoDayNumber)
    return (LocalDate(thursday.year, 1, 1).daysBetween(thursday) / 7 + 1).toInt()
}

/** The US count: weeks from Sunday, the first being the one that holds 1 January. */
internal fun usWeek(date: LocalDate): Int {
    val start = date.previousOrSame(DayOfWeek.SUNDAY)
    val end = start.plusDays(6)
    // A week that runs into the new year is that year's first.
    if (end.year != start.year) return 1
    val first = LocalDate(start.year, 1, 1).previousOrSame(DayOfWeek.SUNDAY)
    return (first.daysBetween(start) / 7 + 1).toInt()
}

/** The words on a chip: a task carries its box, ticked when done. */
fun chipTitle(i: Instance, empty: String): String = (if (i.isTask) (if (i.done) "☑ " else "☐ ") else "") + i.title.ifBlank { empty }

/** How an event looks: its fill, its text, its outline, faded for the past or for an answer of no. */
@Immutable
data class ChipPaint(val fill: Color, val text: Color, val stripe: Color, val border: Color?, val strike: Boolean, val dashed: Boolean)

fun chipPaint(i: Instance, style: ChipStyle, surface: Color, onSurface: Color, past: Boolean, dimPast: Boolean): ChipPaint {
    val base = Color(i.color)
    val declined = i.selfPartstat == Partstat.DECLINED || i.status == Status.CANCELLED
    val tentative = i.selfPartstat == Partstat.TENTATIVE || i.status == Status.TENTATIVE || i.selfPartstat == Partstat.NEEDS_ACTION
    val fade = (if (past && dimPast) 0.45f else 0f) + (if (declined) 0.25f else 0f)
    fun faded(c: Color) = if (fade > 0f) lerp(c, surface, fade.coerceAtMost(0.7f)) else c
    val effective = if (declined || tentative) ChipStyle.OUTLINED.takeIf { style == ChipStyle.FILLED } ?: style else style
    return when (effective) {
        ChipStyle.FILLED -> {
            // On a dark surface a full-strength colour glares: settle it a little toward the surface.
            val f = faded(if (surface.luminance() < 0.5f) lerp(base, surface, 0.16f) else base)
            ChipPaint(f, if (f.luminance() > 0.5f) Color(0xFF15181C) else Color.White, f, null, declined || i.done, false)
        }
        ChipStyle.TINTED -> {
            val f = faded(lerp(surface, base, if (surface.luminance() > 0.5f) 0.2f else 0.32f))
            ChipPaint(f, faded(onSurface), faded(base), null, declined || i.done, tentative)
        }
        ChipStyle.OUTLINED -> ChipPaint(Color.Transparent, faded(onSurface), faded(base), faded(base), declined || i.done, tentative)
        ChipStyle.DOT -> ChipPaint(Color.Transparent, faded(onSurface), faded(base), null, declined || i.done, false)
    }
}
