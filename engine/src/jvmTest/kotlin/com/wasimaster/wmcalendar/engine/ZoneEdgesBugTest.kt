package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.time.Duration
import kotlin.time.Instant

/** Second bug hunt: clocks that skip or repeat, items in one zone seen from another. */
class ZoneEdgesBugTest {
    private val ny = TimeZone.of("America/New_York")
    private val dhaka = TimeZone.of("Asia/Dhaka")

    // ---- wall times on the screen ----

    @Test fun theWallTimeShownIsTheWallTimeOfTheInstant() {
        val r = Random(3030)
        repeat(5000) { n ->
            val spec = PropGen.start(r, PropGen.date(r))
            if (spec.isAllDay) return@repeat
            val view = PropGen.ZONES[r.nextInt(PropGen.ZONES.size)]
            assertEquals("case $n: $spec in $view", LocalDateTime.ofInstant(spec.instant(view), view), spec.localIn(view))
        }
    }

    @Test fun aDailyMeetingAtTwoThirtyIsAtThreeThirtyOnTheNightTheClocksSkip() {
        val m = Item(id = 1, collectionId = 1, uid = "u", start = TimeSpec.Zoned(LocalDateTime.of(2026, 3, 7, 2, 30), ny), rules = listOf(RRuleCodec.parse("FREQ=DAILY;COUNT=3")))
        val i = Expansion.occurrences(m, emptyList(), DayRange.of(LocalDate.of(2026, 3, 8)), ny, PropGen.collection).single()
        assertEquals(LocalDateTime.of(2026, 3, 8, 3, 30), i.startLocal)
        assertEquals(LocalDateTime.ofInstant(i.start, ny), i.startLocal)
        // Its key is still the occurrence the rule names.
        assertEquals(LocalDateTime.of(2026, 3, 8, 2, 30), i.key.occurrence)
    }

    // ---- tasks ----

    /** The group by the slow route: the instant, read on the person's clock. */
    private fun slowGroup(task: Item, today: LocalDate, zone: TimeZone): Tasks.Group {
        if (task.isDone) return Tasks.Group.DONE
        val w = Tasks.whenOf(task) ?: return Tasks.Group.SOMEDAY
        val day = if (w.isAllDay) w.date else LocalDateTime.ofInstant(w.instant(zone), zone).toLocalDate()
        val diff = day.toEpochDay() - today.toEpochDay()
        return when {
            diff < 0 -> Tasks.Group.OVERDUE
            diff == 0L -> Tasks.Group.TODAY
            diff == 1L -> Tasks.Group.TOMORROW
            diff < 7 -> Tasks.Group.WEEK
            else -> Tasks.Group.LATER
        }
    }

    @Test fun tasksGroupOnThePersonsOwnClock() {
        val r = Random(1125)
        repeat(4000) { n ->
            val today = PropGen.date(r)
            val due = PropGen.start(r, today.plusDays((r.nextInt(11) - 3).toLong()))
            val task = Item(id = 1, collectionId = 1, uid = "u", type = ItemType.TASK, start = due, due = due, status = Status.NEEDS_ACTION)
            val zone = PropGen.ZONES[r.nextInt(PropGen.ZONES.size)]
            assertEquals("case $n: $due on $today in $zone", slowGroup(task, today, zone), Tasks.group(task, today, zone))
        }
    }

    @Test fun aTaskDueLateInNewYorkIsTodayInDhaka() {
        // 22:00 on the 25th in New York is 09:00 on the 26th in Dhaka.
        val due = TimeSpec.Zoned(LocalDateTime.of(2026, 11, 25, 22, 0), ny)
        val task = Item(id = 1, collectionId = 1, uid = "u", type = ItemType.TASK, start = due, due = due, status = Status.NEEDS_ACTION)
        assertEquals(Tasks.Group.TODAY, Tasks.group(task, LocalDate.of(2026, 11, 26), dhaka))
        assertEquals(Tasks.Group.TODAY, Tasks.group(task, LocalDate.of(2026, 11, 25), ny))
        // A whole-day task is on its date wherever the person is.
        val allDay = task.copy(start = TimeSpec.AllDay(LocalDate.of(2026, 11, 25)), due = TimeSpec.AllDay(LocalDate.of(2026, 11, 25)))
        assertEquals(Tasks.Group.OVERDUE, Tasks.group(allDay, LocalDate.of(2026, 11, 26), dhaka))
    }

    // ---- what changed while away ----

    @Test fun aServerWritingTheSameTimeInUtcMovedNothing() {
        val start = TimeSpec.Zoned(LocalDateTime.of(2026, 11, 24, 9, 0), ny)
        val a = Item(id = 1, collectionId = 1, uid = "a", title = "Standup", start = start)
        val utc = a.copy(start = TimeSpec.Zoned(LocalDateTime.of(2026, 11, 24, 14, 0), TimeZone.UTC), end = TimeSpec.Zoned(LocalDateTime.of(2026, 11, 24, 15, 0), TimeZone.UTC))
        val c = Changes.summarize(listOf(Changes.Row("sync", Instant.EPOCH, "update", a, utc))).single()
        assertTrue(c.kind != Changes.Kind.MOVED)
    }

    @Test fun anOccurrenceWithItsIdInUtcIsOneOccurrenceNotMoved() {
        val m = Item(id = 1, collectionId = 1, uid = "s", title = "Weekly", start = TimeSpec.Zoned(LocalDateTime.of(2026, 11, 2, 9, 0), ny), rules = listOf(RRuleCodec.parse("FREQ=WEEKLY")))
        val at = TimeSpec.Zoned(LocalDateTime.of(2026, 11, 23, 9, 0), ny)
        // A new title on the 23rd; the server gave its RECURRENCE-ID in UTC.
        val o = m.copy(id = 2, rules = emptyList(), masterId = 1, title = "Weekly (room 4)", start = at, end = at.plus(Duration.ofHours(1)), recurrenceId = TimeSpec.Zoned(LocalDateTime.of(2026, 11, 23, 14, 0), TimeZone.UTC))
        val c = Changes.summarize(listOf(Changes.Row("sync", Instant.EPOCH, "insert", null, o))).single()
        assertEquals(Changes.Kind.CHANGED, c.kind)
        // Written once each way, it is still one change.
        val again = o.copy(recurrenceId = at, title = "Weekly (room 5)")
        assertEquals(1, Changes.summarize(listOf(Changes.Row("sync", Instant.EPOCH, "insert", null, o), Changes.Row("sync", Instant.EPOCH.plusSeconds(1), "update", o, again))).size)
    }

    @Test fun whatSetupAddedIsNotNews() {
        val a = Item(id = 1, collectionId = 1, uid = "a", title = "Welcome", start = TimeSpec.AllDay(LocalDate.of(2026, 11, 24)))
        assertTrue(Changes.summarize(listOf(Changes.Row("setup", Instant.EPOCH, "insert", null, a))).isEmpty())
    }

    // ---- reminders ----

    @Test fun anAlarmAtAFixedMomentRingsOncePerSeries() {
        val at = Instant.parse("2026-11-30T08:00:00Z")
        val m = Item(
            id = 1, collectionId = 1, uid = "u", start = TimeSpec.Zoned(LocalDateTime.of(2026, 11, 30, 9, 0), ny),
            rules = listOf(RRuleCodec.parse("FREQ=DAILY;COUNT=5")), alarms = listOf(Alarm(at = at), Alarm(minutesBefore = 10)),
        )
        val list = Expansion.occurrences(m, emptyList(), DayRange(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 12, 6)), ny, PropGen.collection)
        val due = ReminderPlanner.due(list.shuffled(Random(1)), { m }, { "u" }, { true }, { AlertLevel.NOTIFY }, at.minusSeconds(3600), at.plus(Duration.ofDays(8)))
        assertEquals(1, due.count { it.fireAt == at })
        assertEquals(LocalDateTime.of(2026, 11, 30, 9, 0), due.single { it.fireAt == at }.occurrence)
        assertEquals(5, due.count { it.fireAt != at })
    }

    // ---- days off ----

    @Test fun aSkippedDayWrittenBackInUtcIsStillTheRulesToTakeBack() {
        val m = Item(id = 1, collectionId = 1, uid = "u", start = TimeSpec.Zoned(LocalDateTime.of(2026, 12, 21, 9, 0), ny), rules = listOf(RRuleCodec.parse("FREQ=DAILY;COUNT=7")), extra = mapOf(SkipRule.KEY to "skip:h"))
        val christmas = LocalDate.of(2026, 12, 25)
        val (skipped, _) = Workdays.apply(m, emptyList(), { it == christmas }, LocalDateTime.of(2027, 1, 31, 0, 0))
        assertEquals(1, skipped.exdates.size)
        // A sync gives the EXDATE back in UTC; then the day is a working day after all.
        val synced = skipped.copy(exdates = listOf(TimeSpec.Zoned(LocalDateTime.of(2026, 12, 25, 14, 0), TimeZone.UTC)))
        val (back, _) = Workdays.apply(synced, emptyList(), { false }, LocalDateTime.of(2027, 1, 31, 0, 0))
        assertEquals(emptyList<TimeSpec>(), back.exdates)
    }

    // ---- whole-day series ----

    @Test fun aWholeDaySeriesTakesAnIdWrittenWithATime() {
        val m = Item(id = 1, collectionId = 1, uid = "u", title = "Bins", start = TimeSpec.AllDay(LocalDate.of(2026, 11, 2)), rules = listOf(RRuleCodec.parse("FREQ=WEEKLY;COUNT=4")))
        val o = m.copy(id = 2, rules = emptyList(), masterId = 1, title = "Bins (late)", start = TimeSpec.AllDay(LocalDate.of(2026, 11, 10)), end = TimeSpec.AllDay(LocalDate.of(2026, 11, 11)), recurrenceId = TimeSpec.Zoned(LocalDateTime.of(2026, 11, 9, 5, 0), TimeZone.UTC))
        val shown = Expansion.occurrences(m, listOf(o), DayRange(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30)), ny, PropGen.collection)
        assertEquals(4, shown.size)
        assertEquals(listOf("Bins (late)"), shown.filter { it.startDay == LocalDate.of(2026, 11, 10) }.map { it.title })
        assertTrue(shown.none { it.startDay == LocalDate.of(2026, 11, 9) })
    }

    // ---- ripple ----

    private fun inst(id: Long, start: Instant, minutes: Long) = Instance(
        key = InstanceKey(id, LocalDateTime.ofInstant(start, ny)), itemId = id, masterId = id, collectionId = 1, title = "$id", location = "", color = 0, allDay = false,
        start = start, end = start.plus(Duration.ofMinutes(minutes)), startLocal = LocalDateTime.ofInstant(start, ny),
        endLocal = LocalDateTime.ofInstant(start.plus(Duration.ofMinutes(minutes)), ny), recurring = false, status = Status.CONFIRMED, busy = true,
    )

    @Test fun aRunOfMeetingsAcrossTheClockGoingBackIsInRealTime() {
        // 2026-11-01 in New York: 01:00 to 01:50 EDT, 01:52 EDT, then 01:15 EST: 85 minutes after the start, though earlier on the wall.
        val first = inst(1, Instant.parse("2026-11-01T05:00:00Z"), 50)
        val later = inst(2, Instant.parse("2026-11-01T06:15:00Z"), 30)
        val next = inst(3, Instant.parse("2026-11-01T05:52:00Z"), 10)
        assertEquals(listOf(3L), Ripple.chain(listOf(first, later, next), first).map { it.itemId })
    }

    // ---- meetings ----

    @Test fun aHotelRoomIsNoPhoneNumber() {
        assertNull(Meetings.find(listOf("", "Grand Hotel 1234567 Main Street", "")).phone)
        assertNull(Meetings.find(listOf("", "", "Recall 5550123456 for details")).phone)
        assertEquals("+442034815237", Meetings.find(listOf("", "", "Dial: +44 20 3481 5237")).phone)
    }

    // ---- insights ----

    @Test fun aWholeDayEventGatheredOnEachOfItsDaysCountsOnce() {
        val m = Item(id = 1, collectionId = 1, uid = "u", start = TimeSpec.AllDay(LocalDate.of(2026, 11, 23)), end = TimeSpec.AllDay(LocalDate.of(2026, 11, 26)))
        val week = DayRange(LocalDate.of(2026, 11, 23), LocalDate.of(2026, 11, 29))
        val byDay = week.flatMap { Expansion.occurrences(m, emptyList(), DayRange.of(it), ny, PropGen.collection) }
        assertEquals(3, byDay.size)
        assertEquals(1, Insights.report(byDay, week).allDay)
    }

    // ---- source ids ----

    private val bound = mapOf("google:id" to "abc123", "google:etag" to "\"7\"", "graph:id" to "AAMk", "dav:href" to "/cal/u.ics", "device:id" to "42", "X-KEEP" to "yes")

    private fun synced() = Item(
        id = 1, collectionId = 1, uid = "u", title = "Weekly", start = TimeSpec.Zoned(LocalDateTime.of(2026, 11, 2, 9, 0), ny),
        rules = listOf(RRuleCodec.parse("FREQ=WEEKLY;COUNT=6")), extra = bound,
    )

    private fun noSourceIds(item: Item) = assertTrue("${item.extra}", item.extra.keys.none(CollectionKeys::isSourceBound))

    @Test fun aNewChangedOccurrenceIsNoObjectAtTheSourceYet() {
        val m = synced()
        val k = LocalDateTime.of(2026, 11, 9, 9, 0)
        val s = m.start.withLocal(k.plusHours(2))
        val edited = m.copy(start = s, end = s.plus(Duration.ofHours(1)), title = "Moved")
        val o = (EditPlanner.planEdit(m, emptyList(), k, edited, EditScope.THIS).ops.single() as ItemOp.Insert).item
        noSourceIds(o)
        assertEquals("yes", o.extra["X-KEEP"])
        assertEquals(m.uid, o.uid)
        assertEquals(m.id, o.masterId)
    }

    @Test fun anOccurrenceChangedBeforeKeepsItsOwnSourceIds() {
        val m = synced()
        val k = LocalDateTime.of(2026, 11, 9, 9, 0)
        val at = m.start.withLocal(k)
        val existing = m.copy(id = 5, rules = emptyList(), masterId = 1, recurrenceId = at, start = at, end = at.plus(Duration.ofHours(1)), extra = mapOf("google:id" to "abc123_20261109T140000Z"))
        // The editor holds the series' fields, its source ids among them.
        val o = (EditPlanner.planEdit(m, listOf(existing), k, m.copy(start = at, end = at.plus(Duration.ofHours(2))), EditScope.THIS).ops.single() as ItemOp.Update).item
        assertEquals("abc123_20261109T140000Z", o.extra["google:id"])
        assertNull(o.extra["graph:id"])
    }

    @Test fun aSeriesSplitOffAndTheOccurrencesItTakesAreNewAtTheSource() {
        val m = synced()
        val k = LocalDateTime.of(2026, 11, 16, 9, 0)
        val at = m.start.withLocal(LocalDateTime.of(2026, 11, 23, 9, 0))
        val o = m.copy(id = 5, rules = emptyList(), masterId = 1, recurrenceId = at, start = at, end = at.plus(Duration.ofHours(1)), title = "x", extra = mapOf("google:id" to "abc123_x"))
        val plan = EditPlanner.planEdit(m, listOf(o), k, m.copy(start = m.start.withLocal(k), end = m.start.withLocal(k.plusHours(1)), title = "New"), EditScope.FOLLOWING)
        assertEquals(bound, (plan.ops[0] as ItemOp.Update).item.extra)
        noSourceIds((plan.ops[1] as ItemOp.Insert).item)
        plan.ops.filterIsInstance<ItemOp.Reparent>().forEach { noSourceIds(it.item) }
        assertEquals(1, plan.ops.count { it is ItemOp.Reparent })
    }

    @Test fun anOccurrenceADayOffMovedIsNewAtTheSource() {
        val m = synced().copy(extra = bound + (SkipRule.KEY to "next:h"))
        val (_, moved) = Workdays.apply(m, emptyList(), { it == LocalDate.of(2026, 11, 9) }, LocalDateTime.of(2027, 1, 1, 0, 0))
        moved.single().let(::noSourceIds)
    }
}
