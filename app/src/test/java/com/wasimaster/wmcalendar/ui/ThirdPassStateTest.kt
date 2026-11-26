package com.wasimaster.wmcalendar.ui

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.SaverScope
import com.wasimaster.wmcalendar.engine.Countdown
import com.wasimaster.wmcalendar.engine.Habit
import com.wasimaster.wmcalendar.engine.HabitSchedule
import com.wasimaster.wmcalendar.ui.common.orNull
import com.wasimaster.wmcalendar.ui.countdowns.CountdownSaver
import com.wasimaster.wmcalendar.ui.habits.HabitSaver
import com.wasimaster.wmcalendar.ui.tasks.TaskTarget
import com.wasimaster.wmcalendar.ui.tasks.TaskTargetSaver
import com.wasimaster.wmsuite.time.atStartOfDay
import com.wasimaster.wmsuite.time.of
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Third bug hunt: dialogs and sheets that lost what was typed on a rotation now keep it in saved
 * state. Each saver must give back what it took, in values a Bundle holds as they are.
 */
class ThirdPassStateTest {
    /** Only what a Bundle keeps without Parcelable or Serializable help. */
    private val scope = object : SaverScope {
        override fun canBeSaved(value: Any): Boolean = when (value) {
            is String, is Long, is Int, is Boolean -> true
            is List<*> -> value.all { it == null || canBeSaved(it) }
            else -> false
        }
    }

    private fun <T : Any, S : Any> Saver<T, S>.roundTrip(value: T): T? {
        val saved = with(this) { scope.save(value) }!!
        assertTrue("$saved is not plain", scope.canBeSaved(saved))
        return restore(saved)
    }

    @Test
    fun countdownComesBackWhole() {
        val c = Countdown(7, "Trip", LocalDateTime.of(2027, 3, 1, 9, 30), allDay = false, color = 0xFF00FF00.toInt(), icon = "✈", yearly = true, itemUid = "u@x", order = 3, showOnWidget = false)
        assertEquals(c, CountdownSaver.roundTrip(c))
        val bare = Countdown(title = "", target = LocalDate.of(2026, 12, 25).atStartOfDay(), color = 1)
        assertEquals(bare, CountdownSaver.roundTrip(bare))
    }

    @Test
    fun habitComesBackWhole() {
        val h = Habit(4, "Run", "🏃", 0xFF112233.toInt(), HabitSchedule.OnDays(setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY)), 2, LocalTime.of(7, 15), archived = true, order = 5, created = LocalDate.of(2026, 1, 2))
        assertEquals(h, HabitSaver.roundTrip(h))
        val weekly = Habit(name = "Read", color = 2, schedule = HabitSchedule.PerWeek(3), created = LocalDate.of(2026, 11, 25))
        assertEquals(weekly, HabitSaver.roundTrip(weekly))
    }

    @Test
    fun taskSheetTargetComesBack() {
        for (t in listOf(TaskTarget.Edit(42), TaskTarget.New(null), TaskTarget.New(LocalDate.of(2026, 11, 26), "parent@x", 9L))) {
            assertEquals(t, TaskTargetSaver.roundTrip(t))
        }
    }

    @Test
    fun noDialogOpenSavesNothing() {
        val saver = CountdownSaver.orNull()
        assertNull(with(saver) { scope.save(null) })
        val c = Countdown(title = "x", target = LocalDateTime.of(2026, 1, 1, 0, 0), color = 3)
        assertEquals(c, saver.restore(with(saver) { scope.save(c) }!!))
    }
}
