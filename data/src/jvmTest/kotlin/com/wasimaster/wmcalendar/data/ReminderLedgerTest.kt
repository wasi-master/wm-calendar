package com.wasimaster.wmcalendar.data

import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.AlertLevel
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.ReminderState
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
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Instant

class ReminderLedgerTest {
    private val zone = zoneOf("Asia/Dhaka")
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

    /** A snoozed alarm rings again as an alarm, though its first time has left the plan long since. */
    @Test fun aSnoozedAlarmKeepsItsLevel() = runTest {
        val (s, cal) = store()
        s.create(Item(collectionId = cal, uid = "", title = "Wake", start = at(23, 10), end = at(23, 11), alarms = listOf(Alarm(10, level = AlertLevel.ALARM))))
        s.create(Item(collectionId = cal, uid = "", title = "Dentist", start = at(23, 12), end = at(23, 13), alarms = listOf(Alarm(10))))
        s.replan()
        val wake = s.ledger.upcoming(8).first { it.title == "Wake" }.key
        val dentist = s.ledger.upcoming(8).first { it.title == "Dentist" }.key
        assertEquals(AlertLevel.ALARM, s.ledger.level(wake))
        assertEquals(AlertLevel.NOTIFY, s.ledger.level(dentist))
        now = Instant.parse("2026-11-23T03:50:00Z")
        assertTrue(s.ledger.claim(wake))
        s.ledger.snooze(wake, now.plus(Duration.ofHours(3)))
        // Hours on, the re-arm's plan no longer holds it; the ledger still knows its level.
        now = now.plus(Duration.ofHours(2))
        s.replan()
        val snoozed = s.ledger.upcoming(8).single { it.key == wake }
        assertEquals(ReminderState.SNOOZED, snoozed.state)
        assertEquals(AlertLevel.ALARM, s.ledger.level(wake))
        // A level the alarm carried, noted with a snooze, wins; an unknown key has none.
        s.ledger.snooze(dentist, now.plus(Duration.ofMinutes(5)), AlertLevel.FULLSCREEN)
        assertEquals(AlertLevel.FULLSCREEN, s.ledger.level(dentist))
        s.ledger.snooze("nothing", now, AlertLevel.ALARM)
        assertEquals(null, s.ledger.level("nothing"))
        // Forgotten with the reminder.
        s.ledger.dismiss(wake)
        now = now.plus(Duration.ofDays(40))
        s.ledger.prune()
        assertEquals(null, s.ledger.level(wake))
    }
}
