package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.calendar.Freq
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.calendar.Until
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.time.Duration

class EditPlannerPropertyTest {
    private fun occ(item: Item, horizon: LocalDateTime) = Expansion.recurrenceSet(item).occurrences().takeWhile { it < horizon }.take(50_000).toList()

    /** Far enough to see a series run out, near enough that an hourly one stays countable. */
    private fun horizon(master: Item, k: LocalDateTime, years: Long) = if (master.rules.any { it.freq == Freq.HOURLY }) k.plusDays(90) else k.plusYears(years)

    private fun opened(master: Item, t: LocalDateTime): Item {
        val s = master.start.withLocal(t)
        return master.copy(start = s, end = s.plus(master.duration))
    }

    /** A split point: one of the rule's own occurrences after the first, not an RDATE. */
    private fun splitPoint(r: Random, master: Item): LocalDateTime? {
        val rdates = master.rdates.map { Expansion.wallInSeries(master, it) }.toSet()
        val all = Expansion.recurrenceSet(master).occurrences().take(40).toList().drop(1).filter { it !in rdates }
        return if (all.isEmpty()) null else all[r.nextInt(all.size)]
    }

    @Test fun splittingASeriesKeepsEveryOccurrence() {
        val r = Random(5545)
        var tried = 0
        repeat(1500) { n ->
            val master = PropGen.series(r)
            val k = splitPoint(r, master) ?: return@repeat
            tried++
            val plan = EditPlanner.planEdit(master, emptyList(), k, opened(master, k), EditScope.FOLLOWING)
            val head = (plan.ops[0] as ItemOp.Update).item
            val tail = (plan.ops[1] as ItemOp.Insert).item
            val horizon = horizon(master, k, 12)
            val before = occ(master, horizon)
            val h = occ(head, horizon)
            val t = occ(tail, horizon)
            val msg = "case $n: ${master.start} ${master.rules} ex=${master.exdates} rd=${master.rdates} split $k -> head ${head.rules} tail ${tail.rules}"
            assertTrue("$msg head reaches the split: $h", h.all { it < k })
            assertTrue("$msg tail starts before the split: $t", t.all { it >= k })
            assertEquals(msg, before, h + t)
            // The head's UNTIL is strictly before the split, in UTC for a zoned series and a date for whole days.
            for (rule in head.rules) when (val u = rule.until) {
                is Until.AtInstant -> assertTrue(msg, u.instant < ZonedDateTime.of(k, (master.start as TimeSpec.Zoned).zone).toInstant())
                is Until.OnDate -> assertTrue(msg, u.date < k.toLocalDate())
                is Until.Floating -> assertTrue(msg, u.dateTime < k)
                null -> Unit
            }
        }
        assertTrue(tried > 1000)
    }

    @Test fun deletingFollowingLeavesExactlyTheEarlierOnes() {
        val r = Random(42)
        repeat(1000) { n ->
            val master = PropGen.series(r)
            val k = splitPoint(r, master) ?: return@repeat
            val plan = EditPlanner.planDelete(master, emptyList(), k, EditScope.FOLLOWING)
            val head = (plan.ops[0] as ItemOp.Update).item
            val horizon = horizon(master, k, 12)
            assertEquals("case $n: ${master.start} ${master.rules} ex=${master.exdates} split $k -> ${head.rules}", occ(master, horizon).filter { it < k }, occ(head, horizon))
        }
    }

    @Test fun deletingOneLeavesTheRest() {
        val r = Random(43)
        repeat(1000) { n ->
            val master = PropGen.series(r)
            val k = splitPoint(r, master) ?: return@repeat
            val head = (EditPlanner.planDelete(master, emptyList(), k, EditScope.THIS).ops[0] as ItemOp.Update).item
            val horizon = horizon(master, k, 5)
            assertEquals("case $n", occ(master, horizon) - k, occ(head, horizon))
        }
    }

    @Test fun overridesMovedToTheTailStillNameOneOfItsOccurrences() {
        val r = Random(77)
        repeat(600) { n ->
            val master = PropGen.series(r)
            val k = splitPoint(r, master) ?: return@repeat
            val all = Expansion.recurrenceSet(master).occurrences().take(40).toList()
            val overrides = all.filter { r.nextInt(3) == 0 }.mapIndexed { i, t ->
                val rid = master.start.withLocal(t).let { s ->
                    // Some servers write the RECURRENCE-ID in UTC.
                    if (s is TimeSpec.Zoned && r.nextBoolean()) TimeSpec.Zoned(s.local.atZone(s.zone).withZoneSameInstant(TimeZone.UTC).toLocalDateTime(), TimeZone.UTC) else s
                }
                opened(master, t).copy(id = 10L + i, rules = emptyList(), rdates = emptyList(), exdates = emptyList(), masterId = 1, recurrenceId = rid, title = "moved")
            }
            val plan = EditPlanner.planEdit(master, overrides, k, opened(master, k), EditScope.FOLLOWING)
            val tail = (plan.ops[1] as ItemOp.Insert).item
            for (op in plan.ops.filterIsInstance<ItemOp.Reparent>()) {
                val rid = Expansion.wallInSeries(tail, op.item.recurrenceId!!)
                assertEquals("case $n: ${op.item.recurrenceId} not in tail ${tail.start} ${tail.rules}", rid, Expansion.recurrenceSet(tail).occurrences(rid).firstOrNull())
            }
            // The one at the split point is the edit itself, so it goes rather than moving over.
            assertEquals(overrides.count { Expansion.wallInSeries(master, it.recurrenceId!!) > k }, plan.ops.count { it is ItemOp.Reparent })
            overrides.filter { Expansion.wallInSeries(master, it.recurrenceId!!) == k }.forEach { assertTrue(ItemOp.Delete(it.id) in plan.ops) }
        }
    }

    @Test fun movingAWholeWeeklySeriesMovesEveryOccurrence() {
        val r = Random(1707)
        var tried = 0
        repeat(1500) { n ->
            val master = PropGen.series(r, extras = r.nextBoolean())
            if (master.rules.single().freq != Freq.WEEKLY && master.rules.single().freq != Freq.DAILY) return@repeat
            tried++
            val all = Expansion.recurrenceSet(master).occurrences().take(20).toList()
            val k = all[r.nextInt(all.size)]
            val delta = Duration.ofDays((r.nextInt(7) - 3).toLong()).plusMinutes(if (master.isAllDay) 0L else (r.nextInt(5) * 30 - 60).toLong())
            val edited = opened(master, k).let { it.copy(start = it.start.plus(delta), end = it.end.plus(delta)) }
            val updated = (EditPlanner.planEdit(master, emptyList(), k, edited, EditScope.ALL).ops[0] as ItemOp.Update).item
            val horizon = horizon(master, k, 3)
            val want = occ(master, horizon).map { it.plus(delta) }
            val got = occ(updated, horizon.plus(delta))
            assertEquals("case $n: ${master.start} ${master.rules} ex=${master.exdates} moved $delta from $k -> ${updated.start} ${updated.rules}", want, got)
        }
        assertTrue(tried > 300)
    }

    // ---- minimized from the properties above ----

    private val ny = TimeZone.of("America/New_York")

    private fun daily(rule: String, exdates: List<LocalDateTime> = emptyList(), rdates: List<LocalDateTime> = emptyList()) = Item(
        id = 1, collectionId = 1, uid = "u", start = TimeSpec.Zoned(LocalDateTime.of(2026, 1, 1, 9, 0), ny),
        rules = listOf(RRuleCodec.parse(rule)),
        exdates = exdates.map { TimeSpec.Zoned(it, ny) }, rdates = rdates.map { TimeSpec.Zoned(it, ny) },
    )

    private fun day(d: Int) = LocalDateTime.of(2026, 1, d, 9, 0)

    @Test fun aCountedSeriesWithAnExdateSplitsWithoutLosingOne() {
        val m = daily("FREQ=DAILY;COUNT=10", exdates = listOf(day(3)))
        val plan = EditPlanner.planEdit(m, emptyList(), day(6), opened(m, day(6)), EditScope.FOLLOWING)
        val head = (plan.ops[0] as ItemOp.Update).item
        val tail = (plan.ops[1] as ItemOp.Insert).item
        assertEquals(listOf(day(1), day(2), day(4), day(5)), occ(head, day(31)))
        assertEquals((6..10).map(::day), occ(tail, day(31)))
    }

    @Test fun aCountedSeriesWithAnRdateSplitsWithoutDoublingOne() {
        val m = daily("FREQ=DAILY;COUNT=10", rdates = listOf(LocalDateTime.of(2026, 1, 2, 15, 0)))
        val plan = EditPlanner.planDelete(m, emptyList(), day(6), EditScope.FOLLOWING)
        val head = (plan.ops[0] as ItemOp.Update).item
        assertEquals(listOf(day(1), day(2), LocalDateTime.of(2026, 1, 2, 15, 0), day(3), day(4), day(5)), occ(head, day(31)))
    }

    @Test fun splittingAtAnRdatePastTheRuleDoesNotStretchTheRule() {
        val m = daily("FREQ=WEEKLY;UNTIL=20260115T140000Z", rdates = listOf(LocalDateTime.of(2026, 3, 1, 9, 0)))
        val plan = EditPlanner.planDelete(m, emptyList(), LocalDateTime.of(2026, 3, 1, 9, 0), EditScope.FOLLOWING)
        val head = (plan.ops[0] as ItemOp.Update).item
        assertEquals(listOf(day(1), day(8), day(15)), occ(head, LocalDateTime.of(2027, 1, 1, 0, 0)))
    }

    @Test fun aWeeklyMeetingDraggedToAnotherDayMovesThere() {
        // Mondays at 09:00; the opened one dragged to Tuesday at 10:00, for all of them.
        val m = daily("FREQ=WEEKLY;BYDAY=MO;COUNT=4").copy(start = TimeSpec.Zoned(LocalDateTime.of(2026, 1, 5, 9, 0), ny))
        val k = LocalDateTime.of(2026, 1, 12, 9, 0)
        val edited = opened(m, k).let { it.copy(start = it.start.withLocal(LocalDateTime.of(2026, 1, 13, 10, 0)), end = it.end.withLocal(LocalDateTime.of(2026, 1, 13, 11, 0))) }
        val all = (EditPlanner.planEdit(m, emptyList(), k, edited, EditScope.ALL).ops[0] as ItemOp.Update).item
        assertEquals(listOf(6, 13, 20, 27).map { LocalDateTime.of(2026, 1, it, 10, 0) }, occ(all, LocalDateTime.of(2027, 1, 1, 0, 0)))
        val following = (EditPlanner.planEdit(m, emptyList(), k, edited, EditScope.FOLLOWING).ops[1] as ItemOp.Insert).item
        assertEquals(listOf(13, 20, 27).map { LocalDateTime.of(2026, 1, it, 10, 0) }, occ(following, LocalDateTime.of(2027, 1, 1, 0, 0)))
        // And a monthly one on the 15th, moved to the 16th.
        val monthly = daily("FREQ=MONTHLY;BYMONTHDAY=15;UNTIL=20260415T140000Z").copy(start = TimeSpec.Zoned(LocalDateTime.of(2026, 1, 15, 9, 0), ny))
        val k2 = LocalDateTime.of(2026, 2, 15, 9, 0)
        val moved = (EditPlanner.planEdit(monthly, emptyList(), k2, opened(monthly, k2).let { it.copy(start = it.start.plus(Duration.ofDays(1)), end = it.end.plus(Duration.ofDays(1))) }, EditScope.ALL).ops[0] as ItemOp.Update).item
        assertEquals((1..4).map { LocalDateTime.of(2026, it, 16, 9, 0) }, occ(moved, LocalDateTime.of(2027, 1, 1, 0, 0)))
    }

    @Test fun aCountedSeriesMovedToOtherDaysFromHereOnKeepsItsTotal() {
        // Ten Mondays; from the 7th on, Tuesdays instead, as taking in a drift does.
        val m = daily("FREQ=WEEKLY;BYDAY=MO;COUNT=10").copy(start = TimeSpec.Zoned(LocalDateTime.of(2026, 1, 5, 9, 0), ny))
        val k = LocalDateTime.of(2026, 2, 16, 9, 0)
        val drift = SeriesPatterns.Drift(DayOfWeek.TUESDAY, LocalTime.of(9, 0), 4, 6)
        val edited = SeriesPatterns.applyDrift(m, k, drift)
        val plan = EditPlanner.planEdit(m, emptyList(), k, edited, EditScope.FOLLOWING)
        val head = (plan.ops[0] as ItemOp.Update).item
        val tail = (plan.ops[1] as ItemOp.Insert).item
        val end = LocalDateTime.of(2027, 1, 1, 0, 0)
        assertEquals(6, occ(head, end).size)
        assertEquals(listOf(17, 24).map { LocalDateTime.of(2026, 2, it, 9, 0) } + listOf(3, 10).map { LocalDateTime.of(2026, 3, it, 9, 0) }, occ(tail, end))
    }

    @Test fun aDayOffRuleLeavesAnOccurrenceChangedByHandAloneWhateverZoneItsIdIsIn() {
        val m = daily("FREQ=DAILY;COUNT=5").copy(extra = mapOf(SkipRule.KEY to "next:h"))
        // The person moved the 3rd themselves; the server wrote its RECURRENCE-ID in UTC.
        val byHand = opened(m, day(3)).copy(id = 9, rules = emptyList(), masterId = 1, recurrenceId = TimeSpec.Zoned(LocalDateTime.of(2026, 1, 3, 14, 0), TimeZone.UTC), title = "moved by hand")
        val (_, overrides) = Workdays.apply(m, listOf(byHand), { it == LocalDate.of(2026, 1, 3) }, day(31))
        assertEquals(listOf(byHand), overrides)
    }

    @Test fun anUntilAtTheLastOccurrenceKeepsItWhenTheSeriesMovesAcrossAClockChange() {
        // Daily at 07:00 London until 31 March, written as the last one's instant (06:00 UTC in summer time).
        val london = TimeZone.of("Europe/London")
        val m = Item(
            id = 1, collectionId = 1, uid = "u", start = TimeSpec.Zoned(LocalDateTime.of(2025, 3, 25, 7, 0), london),
            end = TimeSpec.Zoned(LocalDateTime.of(2025, 3, 25, 8, 0), london), rules = listOf(RRuleCodec.parse("FREQ=DAILY;UNTIL=20250331T060000Z")),
        )
        // Every one two days earlier: the last is now 29 March, before the clocks change.
        val k = LocalDateTime.of(2025, 3, 31, 7, 0)
        val edited = opened(m, k).let { it.copy(start = it.start.plus(Duration.ofDays(-2)), end = it.end.plus(Duration.ofDays(-2))) }
        val all = (EditPlanner.planEdit(m, emptyList(), k, edited, EditScope.ALL).ops[0] as ItemOp.Update).item
        assertEquals((23..29).map { LocalDateTime.of(2025, 3, it, 7, 0) }, occ(all, LocalDateTime.of(2026, 1, 1, 0, 0)))
    }
}
