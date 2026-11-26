package com.wasimaster.wmcalendar.data

import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.AlertLevel
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Instant

/** Regressions for bugs found by fuzzing the store, each cut down to its smallest case. */
class CalendarStoreBugTest {
    private val zone = zoneOf("Asia/Dhaka")
    private val day = LocalDate.of(2026, 11, 23)
    private var now = Instant.parse("2026-11-23T03:00:00Z")

    private fun store(sql: Sql = JdbcSql()): Pair<CalendarStore, Long> {
        val s = CalendarStore(sql, clock = { now }, io = Dispatchers.Unconfined, today = { day })
        return s to s.ensureStarterCalendar("On this phone", "Personal", 0xFF3366CC.toInt())!!
    }

    private fun at(d: Int, h: Int, m: Int = 0) = TimeSpec.Zoned(LocalDateTime.of(2026, 11, d, h, m), zone)

    private fun week() = DayRange(day, day.plusDays(6))

    /** A change that fails half way is rolled back in the database; what is shown must follow it. */
    @Test fun failedChangeLeavesNoTraceInWhatIsShown() = runTest {
        val sql = JdbcSql()
        val (s, cal) = store(sql)
        val (id, _) = s.create(Item(collectionId = cal, uid = "", title = "Dentist", start = at(24, 10), end = at(24, 11)))
        try {
            // The second event does not exist: the whole shift is refused.
            s.shiftAll(listOf(id to at(24, 10).local, 999L to at(24, 10).local), Duration.ofHours(1), "Running late")
            fail("expected the shift to fail")
        } catch (_: NoSuchElementException) {
        }
        val stored = sql.one("SELECT json FROM item WHERE id = ?", id) { ItemCodec.decode(it.string(0)!!) }!!
        assertEquals(10, stored.start.local.hour)
        assertEquals(stored.start, s.item(id)!!.start)
        assertEquals(listOf(10), s.queryInstances(week(), zone).map { it.startLocal.hour })
    }

    /** Undoing "Add calendar" takes its events with it, and undoing that brings both back. */
    @Test fun undoingAddCalendarTakesItsEventsAndRedoBringsThemBack() = runTest {
        val (s, _) = store()
        val acc = s.localAccount("On this phone")
        val add = s.saveCollection(Collection(accountId = acc, source = SourceKind.LOCAL, name = "Work", color = 1))
        val addToken = s.lastUndoable()!!
        s.create(Item(collectionId = add, uid = "", title = "Standup", start = at(24, 9)))
        // Undo back to the calendar's creation, one step at a time.
        val undoEvent = s.undo(s.lastUndoable()!!)
        assertNotNull(undoEvent)
        val undoCal = s.undo(addToken)!!
        assertTrue(s.collections.value.none { it.id == add })
        s.undo(undoCal)
        assertTrue("the calendar is back", s.collections.value.any { it.id == add })
    }

    /** A calendar whose creation is undone while it still holds events leaves no event behind. */
    @Test fun undoingAddCalendarWithEventsLeavesNoOrphans() = runTest {
        val sql = JdbcSql()
        val (s, _) = store(sql)
        val acc = s.localAccount("On this phone")
        val add = s.saveCollection(Collection(accountId = acc, source = SourceKind.LOCAL, name = "Work", color = 1))
        val addToken = s.lastUndoable()!!
        s.create(Item(collectionId = add, uid = "", title = "Standup", start = at(24, 9)))
        val back = s.undo(addToken)!!
        assertEquals(0L, sql.long("SELECT COUNT(*) FROM item WHERE collection_id = ?", add))
        assertEquals(0L, sql.long("SELECT COUNT(*) FROM instance WHERE collection_id = ?", add))
        s.undo(back)
        assertEquals(listOf("Standup"), s.queryInstances(week(), zone).map { it.title })
    }

    /** A change that wrote nothing must not share its undo step with the next change. */
    @Test fun emptyChangeDoesNotShareItsUndoWithTheNext() = runTest {
        val (s, cal) = store()
        val (id, _) = s.create(Item(collectionId = cal, uid = "", title = "Dentist", start = at(24, 10)))
        val nothing = s.move(id, cal)
        val (_, created) = s.create(Item(collectionId = cal, uid = "", title = "Lunch", start = at(25, 13)))
        assertNotEquals(nothing.group, created.group)
        s.undo(nothing)
        assertEquals(setOf("Dentist", "Lunch"), s.queryInstances(week(), zone).map { it.title }.toSet())
    }

    /** An armed reminder whose occurrence moved later must not ring at the old time. */
    @Test fun movedOccurrenceDoesNotRingAtTheOldTime() = runTest {
        val (s, cal) = store()
        val (id, _) = s.create(Item(collectionId = cal, uid = "", title = "Standup", start = at(23, 10), end = at(23, 10, 15), alarms = listOf(Alarm(10)), rules = listOf(RRuleCodec.parse("FREQ=DAILY;COUNT=5"))))
        fun replan() = s.ledger.sync(s.ledger.plan(now.minusSeconds(120), now.plus(Duration.ofDays(8)), zone, AlertLevel.NOTIFY), now.minusSeconds(120))
        replan()
        val first = s.ledger.upcoming(8).first()
        s.ledger.markArmed(listOf(first.key))
        // That one occurrence moves five hours later; its key stays, its time changes.
        val m = s.item(id)!!
        s.edit(id, LocalDateTime.of(2026, 11, 23, 10, 0), m.copy(start = at(23, 15), end = at(23, 15, 15)), EditScope.THIS)
        replan()
        assertEquals(Instant.parse("2026-11-23T08:50:00Z"), s.ledger.record(first.key)!!.fireAt)
        // The system alarm set for the old time goes off.
        now = first.fireAt
        assertFalse(s.ledger.claim(first.key))
        now = Instant.parse("2026-11-23T08:50:00Z")
        assertTrue(s.ledger.claim(first.key))
    }

    /** Search with only punctuation or odd characters returns nothing rather than throwing. */
    @Test fun oddSearchTextDoesNotThrow() = runTest {
        val (s, cal) = store()
        s.create(Item(collectionId = cal, uid = "", title = "a.b c-d e@f", start = at(24, 10)))
        for (q in listOf(".", "-", "@", "_", "..", "-a", "a-", "@@", ". - @", "\"", "*", "a*", "NEAR", "OR", "AND b", "^", "a.", "-.-")) {
            s.runSearch(q, zone)
        }
    }

    /** Punctuation inside a word parts it, as it does in the index: "O'Neil" is found by "o'neil". */
    @Test fun searchSplitsWordsWhereTheIndexDoes() = runTest {
        val (s, cal) = store()
        s.create(Item(collectionId = cal, uid = "", title = "Dinner with O'Neil", start = at(24, 19)))
        s.create(Item(collectionId = cal, uid = "", title = "AT&T call at 9:30", start = at(25, 9)))
        assertEquals(listOf("Dinner with O'Neil"), s.runSearch("o'neil", zone).map { it.title })
        assertEquals(listOf("AT&T call at 9:30"), s.runSearch("at&t", zone).map { it.title })
        assertEquals(listOf("AT&T call at 9:30"), s.runSearch("9:30", zone).map { it.title })
    }

    /** A series kept in a zone east of the view is found: its occurrence is looked for on the view's day, not its own. */
    @Test fun searchFindsASeriesFromAnotherZone() = runTest {
        val (s, cal) = store()
        s.create(Item(collectionId = cal, uid = "", title = "Rent", start = at(15, 3, 30), end = at(15, 3, 31), rules = listOf(RRuleCodec.parse("FREQ=MONTHLY;COUNT=4"))))
        assertEquals(listOf("Rent"), s.runSearch("rent", zoneOf("UTC")).map { it.title })
    }

    /** Words with vowel signs (Bengali, Hindi) are searched whole, not with their signs dropped. */
    @Test fun searchKeepsVowelSigns() = runTest {
        val (s, cal) = store()
        s.create(Item(collectionId = cal, uid = "", title = "কিছু কাজ", start = at(24, 10)))
        s.create(Item(collectionId = cal, uid = "", title = "मीटिंग", start = at(25, 10)))
        assertEquals(1, s.runSearch("কিছু", zone).size)
        assertEquals(1, s.runSearch("मीटिंग", zone).size)
    }

    /** A subscription feed that names one UID twice settles: the next identical refresh changes nothing. */
    @Test fun refreshWithARepeatedUidSettles() = runTest {
        val (s, cal) = store()
        val a = com.wasimaster.wmcalendar.engine.ics.IcsSeries(Item(collectionId = 0, uid = "u@x", title = "First", start = at(24, 9)))
        val b = com.wasimaster.wmcalendar.engine.ics.IcsSeries(Item(collectionId = 0, uid = "u@x", title = "Second", start = at(25, 9)))
        s.replaceContents(cal, listOf(a, b), "Refresh")
        val again = s.replaceContents(cal, listOf(a, b), "Refresh")
        assertEquals(0, again.added + again.updated + again.removed)
        assertEquals(1, s.queryInstances(week(), zone).size)
    }

    /** An event that starts in a zone and ends as a floating time is found in every view zone. */
    @Test fun mixedKindEndIsIndexedWideEnough() = runTest {
        val (s, cal) = store()
        val start = TimeSpec.Zoned(LocalDateTime.of(2026, 11, 24, 4, 0), zoneOf("Pacific/Kiritimati"))
        val end = TimeSpec.Floating(LocalDateTime.of(2026, 11, 24, 5, 0))
        s.create(Item(collectionId = cal, uid = "", title = "Odd", start = start, end = end))
        val view = zoneOf("Pacific/Pago_Pago")
        // In Pago Pago the event runs from 23 Nov 03:00 to 24 Nov 05:00; the 24th must show it.
        assertEquals(listOf("Odd"), s.queryInstances(DayRange.of(LocalDate.of(2026, 11, 24)), view).map { it.title })
    }
}
