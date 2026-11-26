package com.wasimaster.wmcalendar.settings

import android.content.Context
import android.text.format.DateFormat
import com.wasimaster.wmcalendar.prefs.PrefStore
import com.wasimaster.wmcalendar.ui.grids.ChipStyle
import com.wasimaster.wmcalendar.ui.grids.DaySnap
import com.wasimaster.wmcalendar.ui.grids.GridStyle
import com.wasimaster.wmcalendar.ui.grids.OverlapLayout
import com.wasimaster.wmcalendar.ui.grids.WeekNumbers
import com.wasimaster.wmcalendar.ui.kit.Accent
import com.wasimaster.wmcalendar.ui.kit.HapticSpec
import com.wasimaster.wmcalendar.ui.kit.LookSpec
import com.wasimaster.wmcalendar.ui.kit.Motion
import com.wasimaster.wmcalendar.ui.kit.MotionLevel
import com.wasimaster.wmkeyboard.core.tools.Weekend
import com.wasimaster.wmsuite.settings.SettingsDepth
import com.wasimaster.wmsuite.theme.ThemeMode
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.toKotlinDayOfWeek
import java.time.temporal.WeekFields
import java.util.Locale

/** Settings turned into the values the theme, the grids and the motion read. */
object Looks {
    fun look(p: PrefStore) = LookSpec(
        mode = runCatching { ThemeMode.valueOf(p[S.themeMode]) }.getOrDefault(ThemeMode.SYSTEM),
        dynamicColor = p[S.dynamicColor],
        accent = Accent.of(p[S.accent]),
        fontScale = p[S.fontScale].toInt(),
        todayColor = when (p[S.todayColor]) {
            "coral" -> 0xFFEF6F55
            "gold" -> 0xFFD39A1C
            "tomato" -> 0xFFE5533D
            // The theme's own primary, wallpaper colours included: what Google Calendar marks today with.
            else -> LookSpec.TODAY_IS_PRIMARY
        },
        corner = p[S.corner],
        customAccent = if (p[S.accent] == "custom") p[S.customAccent].toLong() and 0xFFFFFFFFL else null,
        fontFamily = when (p[S.fontFamily]) {
            "sans" -> androidx.compose.ui.text.font.FontFamily.SansSerif
            "serif" -> androidx.compose.ui.text.font.FontFamily.Serif
            "mono" -> androidx.compose.ui.text.font.FontFamily.Monospace
            "cursive" -> androidx.compose.ui.text.font.FontFamily.Cursive
            else -> null
        },
    )

    /** The settings a theme file carries: colours, shapes, text and how events are drawn. */
    val THEME_KEYS: Set<String> by lazy {
        listOf(S.themeMode, S.dynamicColor, S.accent, S.customAccent, S.todayColor, S.corner, S.fontFamily, S.chipStyle, S.chipText, S.tintWeekends, S.dimPast, S.shadeOff).map { it.key }.toSet()
    }

    fun firstDay(p: PrefStore): DayOfWeek = when (val v = p[S.firstDay]) {
        "locale" -> WeekFields.of(Locale.getDefault()).firstDayOfWeek.toKotlinDayOfWeek()
        else -> runCatching { DayOfWeek.valueOf(v) }.getOrDefault(DayOfWeek.MONDAY)
    }

    fun weekend(p: PrefStore): Set<DayOfWeek> {
        val preset = when (val v = p[S.weekend]) {
            "locale" -> Weekend.forRegion(Locale.getDefault().country)
            else -> Weekend.fromId(v)
        }
        // The lifted keyboard type counts Sunday = 0 .. Saturday = 6.
        return preset.days.map { if (it == 0) DayOfWeek.SUNDAY else DayOfWeek(it) }.toSet()
    }

    fun use24h(context: Context, p: PrefStore): Boolean = when (p[S.timeFormat]) {
        "12" -> false
        "24" -> true
        else -> DateFormat.is24HourFormat(context)
    }

    fun grid(context: Context, p: PrefStore) = GridStyle(
        chipStyle = runCatching { ChipStyle.valueOf(p[S.chipStyle]) }.getOrDefault(ChipStyle.FILLED),
        chipTextSp = p[S.chipText],
        chipLines = p[S.chipLines],
        showTimesInMonth = p[S.monthTimes],
        firstDay = firstDay(p),
        weekend = weekend(p),
        tintWeekends = p[S.tintWeekends],
        weekNumbers = runCatching { WeekNumbers.valueOf(p[S.weekNumbers]) }.getOrDefault(WeekNumbers.NONE),
        fiscalStartMonth = p[S.fiscalStart],
        showOtherMonthDays = p[S.otherMonth],
        dimPast = p[S.dimPast],
        overlap = runCatching { OverlapLayout.valueOf(p[S.overlap]) }.getOrDefault(OverlapLayout.SIDE_BY_SIDE),
        maxColumns = p[S.maxColumns],
        firstHour = p[S.firstHour],
        lastHour = p[S.lastHour].coerceAtLeast(p[S.firstHour] + 1),
        workStart = p[S.workStart],
        workEnd = p[S.workEnd].coerceAtLeast(p[S.workStart]),
        shadeOffHours = p[S.shadeOff],
        snapMinutes = p[S.snapMinutes],
        use24h = use24h(context, p),
        showNowLine = p[S.nowLine],
        patterns = p[S.patterns],
        corner = (p[S.corner] * 0.45f).coerceIn(2f, 12f),
    )

    fun daySnap(p: PrefStore) = runCatching { DaySnap.valueOf(p[S.daySnap]) }.getOrDefault(DaySnap.PAGE)

    fun motion(p: PrefStore, systemOff: Boolean) = Motion(
        level = if (systemOff) MotionLevel.OFF else runCatching { MotionLevel.valueOf(p[S.motionLevel]) }.getOrDefault(MotionLevel.STANDARD),
        speed = p[S.motionSpeed],
    )

    fun haptics(p: PrefStore) = HapticSpec(
        enabled = p[S.haptics], drag = p[S.hapticDrag], scrub = p[S.hapticScrub], confirm = p[S.hapticConfirm], paging = p[S.hapticPaging], strength = p[S.hapticStrength],
    )

    fun depth(p: PrefStore) = runCatching { SettingsDepth.valueOf(p[S.depth]) }.getOrDefault(SettingsDepth.STANDARD)
}
