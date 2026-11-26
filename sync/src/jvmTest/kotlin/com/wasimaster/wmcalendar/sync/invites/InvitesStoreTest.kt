package com.wasimaster.wmcalendar.sync.invites

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Invites
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.SenderPolicy
import com.wasimaster.wmcalendar.engine.ics.ImportMode
import com.wasimaster.wmcalendar.engine.ics.Itip
import com.wasimaster.wmcalendar.engine.ics.ItipOutcome
import com.wasimaster.wmcalendar.sync.JdbcSql
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wasimaster.wmsuite.time.plusDays
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.time.Instant

class InvitesStoreTest {
    private val zone = TimeZone.of("Asia/Dhaka")
    private val today = LocalDate(2026, 11, 23)
    private val range = DayRange(today, today.plusDays(30))

    private fun invite(uid: String, from: String) = """
        BEGIN:VCALENDAR
        METHOD:REQUEST
        BEGIN:VEVENT
        UID:$uid
        DTSTART:20261203T080000Z
        DTEND:20261203T090000Z
        SUMMARY:From $from
        ORGANIZER:mailto:$from
        ATTENDEE;PARTSTAT=ACCEPTED:mailto:$from
        ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:me@example.org
        END:VEVENT
        END:VCALENDAR
    """.trimIndent()

    @Test fun heldAndBlockedInvitationsStayOutOfTheCalendar() = runTest {
        val s = CalendarStore(JdbcSql(), clock = { Instant.parse("2026-11-23T03:00:00Z") }, io = Dispatchers.Unconfined, today = { today })
        val cal = s.ensureStarterCalendar("Phone", "Personal", 0)!!
        for ((uid, from) in listOf("a" to "boss@work.com", "b" to "stranger@example.net", "c" to "spam@junk.biz")) {
            val o = Itip.outcome(Itip.read(invite(uid, from))!!, s.seriesByUid(uid)?.second) as ItipOutcome.New
            s.import(cal, listOf(o.series), ImportMode.REPLACE, "add")
        }
        val mine = setOf("me@example.org")
        s.senderPolicy = SenderPolicy(mine = mine, trusted = setOf("@work.com"), blocked = setOf("@junk.biz"), quarantine = true)
        assertEquals(listOf("From boss@work.com"), s.queryInstances(range, zone).map { it.title })
        val inv = s.invitations(today, zone)
        assertEquals(mapOf("From boss@work.com" to SenderPolicy.Verdict.SHOW, "From stranger@example.net" to SenderPolicy.Verdict.HOLD), inv.associate { it.first.title to it.second })

        // Answering shows it, and the answer is the person's line.
        val held = inv.first { it.second == SenderPolicy.Verdict.HOLD }.first
        val (m, _) = s.series(held.masterId)!!
        s.put(Invites.respond(m, mine, Partstat.ACCEPTED), "answer")
        assertEquals(2, s.queryInstances(range, zone).size)
        assertEquals(Partstat.ACCEPTED, s.queryInstances(range, zone).first { it.title.contains("stranger") }.selfPartstat)
        assertTrue(s.invitations(today, zone).none { it.first.masterId == held.masterId })
    }
}
