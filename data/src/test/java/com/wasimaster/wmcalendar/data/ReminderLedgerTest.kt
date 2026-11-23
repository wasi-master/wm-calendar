package com.wasimaster.wmcalendar.data

import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.AlertLevel
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.ReminderState
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmsuite.calendar.RRuleCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class ReminderLedgerTest {
    private val zone = ZoneId.of("Asia/Dhaka")
    private var now = Instant.parse("2026-11-23T03:00:00Z")

    private fun store(): Pair<CalendarStore, Long> {
        val s = CalendarStore(JdbcSql(), clock = { now }, io = Dispatchers.Unconfined, today = { LocalDate.of(2026, 11, 23) })
        return s to s.ensureStarterCalendar("On this phone", "Personal", 0xFF3366CC.toInt())!!
    }

    private fun at(d: Int, h: Int, m: Int = 0) = TimeSpec.Zoned(LocalDateTime.of(2026, 11, d, h, m), zone)

    private fun CalendarStore.replan() {
        val plan = ledger.plan(now.minus(Duration.ofMinutes(2)), now.plus(Duration.ofDays(8)), zone, AlertLevel.NOTIFY)
        ledger.sync(plan, now.minus(Duration.ofMinutes(2)))
    }

    @Test fun aReminderRingsOnceWhateverReArmsIt() = runTest {
        val (s, cal) = store()
        s.create(Item(collectionId = cal, uid = "", title = "Dentist", start = at(24, 10), end = at(24, 11), alarms = listOf(Alarm(10))))
        s.replan()
        val next = s.ledger.upcoming(8)
        assertEquals(1, next.size)
        assertEquals(Instant.parse("2026-11-24T03:50:00Z"), next[0].fireAt)
        s.ledger.markArmed(next.map { it.key })
        now = next[0].fireAt
        assertTrue(s.ledger.claim(next[0].key))
        // A second alarm for the same reminder (a reboot re-armed it, a sync re-planned it) stays quiet.
        assertFalse(s.ledger.claim(next[0].key))
        s.replan()
        assertFalse(s.ledger.claim(next[0].key))
        assertEquals(ReminderState.FIRED, s.ledger.record(next[0].key)!!.state)
        assertTrue(s.ledger.upcoming(8).isEmpty())
    }

    @Test fun movingAnEventMovesItsReminder() = runTest {
        val (s, cal) = store()
        val (id, _) = s.create(Item(collectionId = cal, uid = "", title = "Call", start = at(24, 10), end = at(24, 11), alarms = listOf(Alarm(10))))
        s.replan()
        val item = s.item(id)!!
        s.edit(id, item.start.local, item.copy(start = at(25, 15), end = at(25, 16)), EditScope.ALL)
        s.replan()
        val next = s.ledger.upcoming(8)
        assertEquals(listOf(Instant.parse("2026-11-25T08:50:00Z")), next.map { it.fireAt })
    }

    @Test fun deletingAnEventDropsItsReminder() = runTest {
        val (s, cal) = store()
        val (id, _) = s.create(Item(collectionId = cal, uid = "", title = "Call", start = at(24, 10), end = at(24, 11), alarms = listOf(Alarm(10))))
        s.replan()
        s.delete(id, s.item(id)!!.start.local, EditScope.ALL)
        s.replan()
        assertTrue(s.ledger.upcoming(8).isEmpty())
    }

    @Test fun eachOccurrenceOfASeriesHasItsOwnReminder() = runTest {
        val (s, cal) = store()
        s.create(Item(collectionId = cal, uid = "", title = "Standup", start = at(23, 10), end = at(23, 10, 15), alarms = listOf(Alarm(5)), rules = listOf(RRuleCodec.parse("FREQ=DAILY;COUNT=5"))))
        s.replan()
        assertEquals(5, s.ledger.upcoming(20).size)
    }

    @Test fun aReminderNothingRangIsSweptAsMissedOnce() = runTest {
        val (s, cal) = store()
        s.create(Item(collectionId = cal, uid = "", title = "Dentist", start = at(24, 10), end = at(24, 11), alarms = listOf(Alarm(10))))
        s.replan()
        now = Instant.parse("2026-11-24T05:00:00Z")
        val missed = s.ledger.sweepMissed()
        assertEquals(listOf("Dentist"), missed.map { it.title })
        assertTrue(s.ledger.sweepMissed().isEmpty())
        assertFalse(s.ledger.claim(missed[0].key))
    }

    @Test fun snoozedRingsAgainOnlyWhenDue() = runTest {
        val (s, cal) = store()
        s.create(Item(collectionId = cal, uid = "", title = "Dentist", start = at(24, 10), end = at(24, 11), alarms = listOf(Alarm(10))))
        s.replan()
        val key = s.ledger.upcoming(1)[0].key
        now = Instant.parse("2026-11-24T03:50:00Z")
        assertTrue(s.ledger.claim(key))
        s.ledger.snooze(key, now.plus(Duration.ofMinutes(5)))
        assertFalse(s.ledger.claim(key))
        now = now.plus(Duration.ofMinutes(5))
        assertTrue(s.ledger.claim(key))
        assertFalse(s.ledger.claim(key))
    }
}
