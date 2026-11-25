package com.wasimaster.wmcalendar.ui

import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.calendar.CalendarSet
import com.wasimaster.wmcalendar.ui.calendar.CalendarSets
import com.wasimaster.wmcalendar.ui.countdowns.iconText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** Regressions from the second bug hunt, for the parts that are plain functions. */
class SecondPassBugTest {
    @Test
    fun calendarSetNamesRoundTrip() {
        val sets = listOf(
            CalendarSet("Work; home", setOf(1L, 2L)),
            CalendarSet("a=b", setOf(3L)),
            // Once read back as "x;y": the escape itself was not escaped.
            CalendarSet("x%3By", emptySet()),
            CalendarSet("100%", setOf(4L)),
        )
        assertEquals(sets, CalendarSets.read(CalendarSets.write(sets)))
    }

    @Test
    fun countdownIconNeverEndsInHalfAnEmoji() {
        // Three letters and an emoji: take(4) kept the emoji's first half only.
        val icon = iconText("abc🎉")!!
        assertFalse(icon.last().isHighSurrogate())
        assertEquals("abc", icon)
        assertEquals("🎉", iconText("🎉"))
        assertNull(iconText("  "))
    }

    @Test
    fun halfPastMidnightAndNoonReadTwelve() {
        assertEquals("12:30 AM", S.minuteLabel(30))
        assertEquals("12:30 PM", S.minuteLabel(750))
        assertEquals("9:30 AM", S.minuteLabel(570))
        assertEquals("5:30 PM", S.minuteLabel(1050))
        assertEquals("Noon", S.minuteLabel(720))
    }
}
