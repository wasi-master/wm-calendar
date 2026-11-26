package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkdaysTest {
    private val zone = TimeZone.of("Asia/Dhaka")
    private val holidays = setOf(LocalDate.of(2026, 12, 16), LocalDate.of(2026, 12, 25))
    private fun off(weekends: Boolean) = { d: LocalDate -> d in holidays || (weekends && (d.dayOfWeek == DayOfWeek.FRIDAY || d.dayOfWeek == DayOfWeek.SATURDAY)) }

    private fun daily(skip: String) = Item(
        id = 1, collectionId = 1, uid = "u", title = "Standup",
        start = TimeSpec.Zoned(LocalDateTime.of(2026, 12, 14, 9, 0), zone), end = TimeSpec.Zoned(LocalDateTime.of(2026, 12, 14, 9, 15), zone),
        rules = listOf(RRuleCodec.parse("FREQ=DAILY;COUNT=14")), extra = mapOf(SkipRule.KEY to skip),
    )

    private fun days(m: Item, o: List<Item>) = Expansion.occurrences(m, o, DayRange(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 31)), zone, Collection(id = 1, accountId = 1, source = SourceKind.LOCAL, name = "c", color = 0)).map { it.startDay }

    @Test fun skipTakesHolidaysOut() {
        val (m, o) = Workdays.apply(daily("skip:h"), emptyList(), off(false), LocalDateTime.of(2027, 1, 1, 0, 0))
        val d = days(m, o)
        assertEquals(12, d.size)
        assertTrue(holidays.none { it in d })
    }

    @Test fun nextMovesToTheFollowingWorkingDay() {
        val (m, o) = Workdays.apply(daily("next:hw"), emptyList(), off(true), LocalDateTime.of(2027, 1, 1, 0, 0))
        // Dec 16 (Wed, holiday) moves to Thu 17; Dec 25 (Fri) and the weekend move to Sun 27.
        val d = days(m, o)
        assertTrue(LocalDate.of(2026, 12, 16) !in d)
        assertEquals(2, d.count { it == LocalDate.of(2026, 12, 17) })
        assertTrue(d.none { it.dayOfWeek == DayOfWeek.FRIDAY || it.dayOfWeek == DayOfWeek.SATURDAY })
        assertTrue(o.all { it.extra[SkipRule.MOVED] == "1" })
    }

    @Test fun reapplyingWithNoRuleUndoesEverything() {
        val first = Workdays.apply(daily("skip:hw"), emptyList(), off(true), LocalDateTime.of(2027, 1, 1, 0, 0))
        val ruleless = first.first.copy(extra = first.first.extra - SkipRule.KEY)
        val (m, o) = Workdays.apply(ruleless, first.second, off(true), LocalDateTime.of(2027, 1, 1, 0, 0))
        assertEquals(14, days(m, o).size)
        assertTrue(m.exdates.isEmpty())
    }

    @Test fun aNewHolidayListRedoesTheWork() {
        val first = Workdays.apply(daily("skip:h"), emptyList(), off(false), LocalDateTime.of(2027, 1, 1, 0, 0))
        val (m, _) = Workdays.apply(first.first, first.second, { it == LocalDate.of(2026, 12, 20) }, LocalDateTime.of(2027, 1, 1, 0, 0))
        assertEquals(listOf(LocalDate.of(2026, 12, 20)), m.exdates.map { it.date })
    }

    @Test fun aSeriesMovedAfterItsDaysOffWereTakenOutLetsTheRuleFindThemAgain() {
        val until = LocalDateTime.of(2027, 1, 1, 0, 0)
        val (m, _) = Workdays.apply(daily("skip:h"), emptyList(), off(false), until)
        // Every one a day later, for all of them, opened on the 15th.
        val k = LocalDateTime.of(2026, 12, 15, 9, 0)
        val edited = m.copy(start = m.start.withLocal(k.plusDays(1)), end = m.end.withLocal(k.plusDays(1).plusMinutes(15)))
        val all = (EditPlanner.planEdit(m, emptyList(), k, edited, EditScope.ALL).ops[0] as ItemOp.Update).item
        // The holidays still fall on the 16th and 25th: those two are out, and only those.
        val (after, o) = Workdays.apply(all, emptyList(), off(false), until)
        assertEquals((15..28).map { LocalDate.of(2026, 12, it) }.filter { it !in holidays }, days(after, o))
        // And from the 20th on a day later, split off: each half still knows its own.
        val k2 = LocalDateTime.of(2026, 12, 20, 9, 0)
        val plan = EditPlanner.planEdit(m, emptyList(), k2, m.copy(start = m.start.withLocal(k2.plusDays(1)), end = m.end.withLocal(k2.plusDays(1).plusMinutes(15))), EditScope.FOLLOWING)
        val head = Workdays.apply((plan.ops[0] as ItemOp.Update).item, emptyList(), off(false), until).first
        val tail = Workdays.apply((plan.ops[1] as ItemOp.Insert).item, emptyList(), off(false), until).first
        assertEquals((14..19).map { LocalDate.of(2026, 12, it) }.filter { it !in holidays }, days(head, emptyList()))
        assertEquals((21..28).map { LocalDate.of(2026, 12, it) }.filter { it !in holidays }, days(tail, emptyList()))
    }
}
