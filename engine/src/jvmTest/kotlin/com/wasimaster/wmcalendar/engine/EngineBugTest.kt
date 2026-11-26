package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.time.Duration
import kotlin.time.Instant

/** Day-boundary, leap-day and interval cases found by the property tests, kept as regressions. */
class EngineBugTest {

    // ---- countdowns ----

    @Test fun aLeapDayBirthdayComesBackOnTheLeapDay() {
        val c = Countdown(title = "Born", target = LocalDateTime.of(2024, 2, 29, 0, 0), yearly = true, color = 0)
        assertEquals(LocalDate.of(2027, 2, 28), Countdowns.next(c, LocalDateTime.of(2027, 1, 1, 0, 0)).toLocalDate())
        assertEquals(LocalDate.of(2028, 2, 29), Countdowns.next(c, LocalDateTime.of(2028, 1, 1, 0, 0)).toLocalDate())
        assertEquals(LocalDate.of(2032, 2, 29), Countdowns.next(c, LocalDateTime.of(2032, 2, 1, 0, 0)).toLocalDate())
    }

    @Test fun yearlyCountdownsLandOnTheirDayAndNeverBehind() {
        val r = Random(29)
        repeat(3000) { n ->
            val target = LocalDate.of(1950 + r.nextInt(80), 1, 1).plusDays(r.nextInt(366).toLong()).atTime(r.nextInt(24), r.nextInt(60))
            val allDay = r.nextBoolean()
            val c = Countdown(title = "x", target = target, allDay = allDay, yearly = true, color = 0)
            val now = LocalDate.of(2000 + r.nextInt(60), 1, 1).plusDays(r.nextInt(366).toLong()).atTime(r.nextInt(24), r.nextInt(60))
            val t = Countdowns.next(c, now)
            if (allDay) assertFalse("case $n", t.toLocalDate().isBefore(now.toLocalDate())) else assertFalse("case $n", t.isBefore(now))
            assertEquals("case $n: $target at $now gave $t", target.plusYears((t.year - target.year).toLong()), t)
            assertFalse("case $n", Countdowns.remaining(c, now).past)
        }
    }

    // ---- habits ----

    @Test fun aBadStoredScheduleReadsAsSomething() {
        assertEquals(HabitSchedule.OnDays(setOf(DayOfWeek.MONDAY)), HabitSchedule.decode("days:1,8,0,x"))
        assertEquals(HabitSchedule.OnDays(DayOfWeek.entries.toSet()), HabitSchedule.decode("days:9"))
    }

    @Test fun theCurrentStreakIsNeverLongerThanTheBest() {
        val r = Random(66)
        val today = LocalDate.of(2026, 11, 25)
        repeat(800) { n ->
            val schedule = when (r.nextInt(3)) {
                0 -> HabitSchedule.Daily
                1 -> HabitSchedule.OnDays(DayOfWeek.entries.filter { r.nextBoolean() }.toSet().ifEmpty { setOf(DayOfWeek.FRIDAY) })
                else -> HabitSchedule.PerWeek(1 + r.nextInt(7))
            }
            val h = Habit(name = "h", color = 0, schedule = schedule, target = 1 + r.nextInt(2), created = today.minusDays(r.nextInt(90).toLong()))
            val p = r.nextInt(10)
            val log = (0..120).associate { today.minusDays(it.toLong()) to (if (r.nextInt(10) < p) h.target else r.nextInt(h.target)) }
            val first = dayOfWeekOf(1 + r.nextInt(7))
            val s = Habits.streak(h, log, today, first)
            val b = Habits.best(h, log, today, first)
            assertTrue("case $n: $schedule streak ${s.length} best $b", s.length <= b)
            assertTrue(Habits.rate(h, log, today.minusDays(30), today) in 0f..1f)
        }
    }

    // ---- tasks ----

    @Test fun aRepeatingTaskWithASkippedDateEndsWhereItsSeriesEnds() {
        val today = LocalDate.of(2026, 1, 1)
        val t = Tasks.new(1, "Water plants", today, today = today).copy(
            rules = listOf(RRuleCodec.parse("FREQ=DAILY;COUNT=3")), exdates = listOf(TimeSpec.AllDay(today.plusDays(1))),
        )
        val now = Instant.parse("2026-01-01T10:00:00Z")
        val second = Tasks.complete(t, now)
        assertEquals(today.plusDays(2), second.start.date)
        assertTrue("the 3rd was the last", Tasks.complete(second, now).isDone)
    }

    @Test fun aCompletedExtraDateDoesNotComeBack() {
        // Four Mondays from 5 January, and one extra Wednesday, the 7th.
        val today = LocalDate.of(2026, 1, 5)
        val t = Tasks.new(1, "Bins", today, today = today).copy(
            rules = listOf(RRuleCodec.parse("FREQ=WEEKLY;BYDAY=MO;COUNT=4")), rdates = listOf(TimeSpec.AllDay(LocalDate.of(2026, 1, 7))),
        )
        val second = Tasks.complete(t, Instant.EPOCH)
        assertEquals(LocalDate.of(2026, 1, 7), second.start.date)
        val third = Tasks.complete(second, Instant.EPOCH)
        // Done on the 7th: the next one is the 12th, and the 7th is not shown again before it.
        assertEquals(LocalDate.of(2026, 1, 12), third.start.date)
        // And the four Mondays all still come: the extra day, standing first, does not use one up.
        assertEquals(listOf(12, 19, 26).map { LocalDate.of(2026, 1, it) }, Expansion.recurrenceSet(third).occurrences().map { it.toLocalDate() }.toList())
    }

    @Test fun completingARepeatingTaskMovesThroughTheSameDatesAsTheSeries() {
        val r = Random(8)
        repeat(300) { n ->
            val today = PropGen.date(r)
            val rule = PropGen.rule(r, TimeSpec.AllDay(today), allowEndless = false)
            val t = Tasks.new(1, "t", today, today = today).copy(rules = listOf(RRuleCodec.parse(rule)))
            val series = Expansion.recurrenceSet(t).occurrences().take(50).map { it.toLocalDate() }.toList()
            var cur = t
            val walked = ArrayList<LocalDate>()
            while (!cur.isDone && walked.size < 60) {
                walked += cur.start.date
                cur = Tasks.complete(cur, Instant.EPOCH)
            }
            if (series.size < 50) assertEquals("case $n: $rule", series, walked)
        }
    }

    // ---- free time ----

    @Test fun gapsNeverOverlapBusyTime() {
        val r = Random(31)
        val base = LocalDateTime.of(2026, 3, 8, 0, 0)
        repeat(3000) { n ->
            val busy = List(r.nextInt(8)) {
                val s = base.plusMinutes((r.nextInt(48) * 15).toLong())
                // Some end before they start: a 40-minute event across a fall-back hour, read in wall time.
                s to s.plusMinutes((r.nextInt(16) * 15 - 60).toLong())
            }
            val from = base.plusMinutes((r.nextInt(24) * 15).toLong())
            val to = from.plusMinutes((r.nextInt(48) * 15).toLong())
            val min = Duration.ofMinutes((r.nextInt(4) * 15).toLong())
            val gaps = Planner.gaps(busy, from, to, min)
            gaps.zipWithNext().forEach { (a, b) -> assertTrue("case $n: $gaps", a.end <= b.start) }
            for (g in gaps) {
                assertTrue("case $n", g.start >= from && g.end <= to && g.length >= min && g.end > g.start)
                for ((s, e) in busy) assertFalse("case $n: $g overlaps $s..$e in $gaps", s < e && g.start < e && s < g.end)
            }
            // Every free quarter hour is in a gap when gaps of any length are asked for.
            if (min.isZero) {
                var t = from
                while (t < to) {
                    val q = t
                    val free = busy.none { (s, e) -> s < e && s < q.plusMinutes(15) && q < e }
                    if (free) assertTrue("case $n: $q free but in no gap of $gaps", gaps.any { it.start <= q && q.plusMinutes(15) <= it.end })
                    t = t.plusMinutes(15)
                }
            }
        }
    }

    @Test fun offeredSlotsAreFreeAndInWorkingHours() {
        val r = Random(12)
        val zone = TimeZone.of("America/New_York")
        repeat(500) { n ->
            val from = LocalDate.of(2026, 3, 5)
            val busyByDay = (0 until 7).associate { d ->
                val day = from.plusDays(d.toLong())
                day to List(r.nextInt(5)) { k ->
                    val s = day.atTime(7 + r.nextInt(12), r.nextInt(4) * 15)
                    val e = s.plusMinutes((15 + r.nextInt(8) * 15).toLong())
                    Instance(
                        key = InstanceKey(k.toLong(), s), itemId = k.toLong(), masterId = k.toLong(), collectionId = 1, title = "", location = "", color = 0,
                        allDay = false, start = s.atZone(zone).toInstant(), end = e.atZone(zone).toInstant(), startLocal = s, endLocal = e,
                        recurring = false, status = Status.CONFIRMED, busy = true,
                    )
                }
            }
            val now = from.atTime(r.nextInt(24), r.nextInt(60))
            val min = Duration.ofMinutes(30)
            val slots = Availability.free({ busyByDay[it].orEmpty() }, from, 7, 9 * 60, 17 * 60, min, now, zone, perDay = 10)
            for (s in slots) {
                val a = s.start.toLocalDateTime(); val b = s.end.toLocalDateTime()
                assertTrue("case $n", a.toLocalDate() == b.toLocalDate() && a.toLocalTime().hour >= 9 && !b.toLocalTime().isAfter(LocalTime.of(17, 0)))
                assertTrue("case $n", Duration.between(a, b) >= min && a > now)
                for (i in busyByDay[a.toLocalDate()].orEmpty()) assertFalse("case $n: $s overlaps ${i.startLocal}", a < i.endLocal && i.startLocal < b)
            }
        }
    }

    // ---- workdays ----

    @Test fun aDayOffRuleAtTheYearsEdge() {
        val zone = TimeZone.of("Asia/Kathmandu")
        val m = Item(
            id = 1, collectionId = 1, uid = "u", start = TimeSpec.Zoned(LocalDateTime.of(2026, 12, 30, 23, 45), zone),
            rules = listOf(RRuleCodec.parse("FREQ=DAILY;COUNT=4")), extra = mapOf(SkipRule.KEY to "next:h"),
        )
        val (next, moved) = Workdays.apply(m, emptyList(), { it == LocalDate.of(2026, 12, 31) || it == LocalDate.of(2027, 1, 1) }, LocalDateTime.of(2027, 2, 1, 0, 0))
        assertEquals(m.exdates, next.exdates)
        assertEquals(listOf(LocalDateTime.of(2027, 1, 2, 23, 45), LocalDateTime.of(2027, 1, 2, 23, 45)), moved.map { it.start.local })
        assertEquals(UtcOffset(hours = 5, minutes = 45), zone.offsetAt(moved.first().start.instant(zone)))
    }

    // ---- small ones ----

    @Test fun aMixedCaseMailtoIsStillTheAddress() {
        assertEquals("sam@example.com", Invites.norm(" Mailto:Sam@Example.com "))
        assertEquals("@example.com", Invites.domainOf("Mailto:sam@example.com"))
    }

    @Test fun anEventAcrossTheClockGoingBackStillCountsInInsights() {
        val ny = TimeZone.of("America/New_York")
        // 01:30 EDT to 01:10 EST: forty minutes, though the wall clock ends earlier than it starts.
        val s = LocalDateTime.of(2025, 11, 2, 1, 30)
        val e = LocalDateTime.of(2025, 11, 2, 1, 10)
        // A wall time in an overlap takes the earlier offset.
        val start = s.atZone(ny).toInstant()
        val i = Instance(
            key = InstanceKey(1, s), itemId = 1, masterId = 1, collectionId = 1, title = "", location = "", color = 0, allDay = false,
            start = start, end = start.plus(Duration.ofMinutes(40)), startLocal = s, endLocal = e, recurring = false, status = Status.CONFIRMED, busy = true,
        )
        assertEquals(40L, Insights.report(listOf(i), DayRange.of(s.toLocalDate())).busyMinutes)
    }
}
