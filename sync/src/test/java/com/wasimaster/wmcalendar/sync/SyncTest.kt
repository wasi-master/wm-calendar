package com.wasimaster.wmcalendar.sync

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.AlertOwner
import com.wasimaster.wmcalendar.engine.DayRange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class SyncTest {
    private val zone = ZoneId.of("Asia/Dhaka")
    private var now = Instant.parse("2026-11-23T03:00:00Z")
    private val range = DayRange(LocalDate.of(2026, 11, 1), LocalDate.of(2027, 1, 31))

    private class FakeHttp : Http {
        var body: String? = null
        var code = 200
        var etag = "\"v1\""
        var down = false
        val calls = ArrayList<Pair<String, Map<String, String>>>()
        override fun get(url: String, headers: Map<String, String>): HttpResponse {
            calls += url to headers
            if (down) throw IOException("Unable to resolve host")
            if (headers["If-None-Match"] == etag) return HttpResponse(304, emptyMap(), null, url)
            return HttpResponse(code, mapOf("ETag" to etag, "Content-Type" to "text/calendar; charset=utf-8"), body?.toByteArray(), url)
        }
    }

    private fun events(n: Int, title: String = "Match") = buildString {
        append("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nX-WR-CALNAME:Fixtures\r\n")
        for (i in 1..n) append("BEGIN:VEVENT\r\nUID:e$i\r\nDTSTART;VALUE=DATE:202612${"%02d".format(i)}\r\nSUMMARY:$title $i\r\nEND:VEVENT\r\n")
        append("END:VCALENDAR\r\n")
    }

    private fun store() = CalendarStore(JdbcSql(), clock = { now }, io = Dispatchers.Unconfined, today = { LocalDate.of(2026, 11, 23) })

    @Test fun addressesAreReadTheWayPeoplePasteThem() {
        assertEquals("https://example.com/cal.ics", IcsSubscriptions.normalise("webcal://example.com/cal.ics"))
        assertEquals("https://example.com/cal.ics", IcsSubscriptions.normalise("  example.com/cal.ics "))
        assertEquals(
            "https://calendar.google.com/calendar/ical/en.bd%23holiday%40group.v.calendar.google.com/public/basic.ics",
            IcsSubscriptions.normalise("https://calendar.google.com/calendar/embed?src=en.bd%23holiday%40group.v.calendar.google.com&ctz=Asia%2FDhaka"),
        )
        assertEquals(IcsSubscriptions.key("webcal://WWW.Example.com/cal.ics/"), IcsSubscriptions.key("https://example.com/cal.ics"))
    }

    @Test fun subscribeRefreshAndNotModified() = runTest {
        val s = store()
        val http = FakeHttp().apply { body = events(12) }
        val probe = IcsSubscriptions.probe(http, "webcal://example.com/f.ics", zone)
        assertEquals("Fixtures", probe.calendar.name)
        val acct = IcsSubscriptions.add(s, probe, "Fixtures", 0xFF2E7D32.toInt(), 60, remind = false) { now }
        val coll = s.collections.value.single { it.accountId == acct }
        assertTrue(coll.readOnly)
        assertEquals(AlertOwner.NONE, coll.alertOwner)
        assertEquals(12, s.queryInstances(range, zone).size)

        val engine = SyncEngine(s, http, { zone }, { now })
        // Not due yet.
        assertTrue(engine.syncAll().isEmpty())
        now = now.plus(Duration.ofMinutes(61))
        val unchanged = engine.syncAll().single()
        assertTrue(unchanged.ok)
        assertEquals("unchanged", unchanged.message)
        assertEquals("\"v1\"", http.calls.last().second["If-None-Match"])

        http.body = events(13, "Game")
        http.etag = "\"v2\""
        now = now.plus(Duration.ofMinutes(61))
        val changed = engine.syncAll().single()
        assertEquals(1, changed.added)
        assertEquals(12, changed.updated)
        assertEquals(13, s.queryInstances(range, zone).count { it.title.startsWith("Game") })
    }

    @Test fun aFileThatLostMostOfItsEventsIsHeldUntilAccepted() = runTest {
        val s = store()
        val http = FakeHttp().apply { body = events(20) }
        val acct = IcsSubscriptions.add(s, IcsSubscriptions.probe(http, "https://example.com/f.ics", zone), "F", 0, 60, false) { now }
        http.body = events(3); http.etag = "\"v2\""
        val engine = SyncEngine(s, http, { zone }, { now })
        val held = engine.sync(acct)
        assertFalse(held.ok)
        assertEquals(20, s.queryInstances(range, zone).size)
        assertTrue(engine.sync(acct, acceptShrink = true).ok)
        assertEquals(3, s.queryInstances(range, zone).size)
    }

    @Test fun failuresBackOffAndAreLogged() = runTest {
        val s = store()
        val http = FakeHttp().apply { body = events(2) }
        val acct = IcsSubscriptions.add(s, IcsSubscriptions.probe(http, "https://example.com/f.ics", zone), "F", 0, 360, false) { now }
        val engine = SyncEngine(s, http, { zone }, { now })
        http.down = true
        assertFalse(engine.sync(acct).ok)
        val account = s.accounts.value.single { it.id == acct }
        assertEquals(now.plus(Duration.ofMinutes(15)), engine.nextDue(account))
        assertFalse(engine.sync(acct).ok)
        assertEquals(now.plus(Duration.ofMinutes(30)), engine.nextDue(account))
        assertEquals(3, s.accountStore.log(acct).size)
        assertTrue(s.accounts.value.single { it.id == acct }.lastError!!.contains("resolve"))
        http.down = false
        assertTrue(engine.sync(acct).ok)
        assertEquals(now.plus(Duration.ofMinutes(360)), engine.nextDue(account))
    }

    @Test fun aWebPageIsNotACalendar() {
        val http = FakeHttp().apply { body = "<!doctype html><html>Calendar</html>" }
        try {
            IcsSubscriptions.probe(http, "https://example.com/", zone)
            fail()
        } catch (e: SyncProblem) {
            assertEquals(SyncProblem.Kind.NOT_A_CALENDAR, e.kind)
        }
    }

    @Test fun theSameCalendarCannotBeSubscribedTwice() = runTest {
        val s = store()
        val http = FakeHttp().apply { body = events(2) }
        IcsSubscriptions.add(s, IcsSubscriptions.probe(http, "https://example.com/f.ics", zone), "F", 0, 60, false) { now }
        try {
            IcsSubscriptions.add(s, IcsSubscriptions.probe(http, "webcal://www.example.com/f.ics", zone), "F2", 0, 60, false) { now }
            fail()
        } catch (e: SyncProblem) {
            assertEquals(SyncProblem.Kind.DUPLICATE, e.kind)
        }
        assertEquals(1, s.accounts.value.size)
    }

    @Test fun removingASubscriptionLeavesNothing() = runTest {
        val s = store()
        val http = FakeHttp().apply { body = events(5) }
        val acct = IcsSubscriptions.add(s, IcsSubscriptions.probe(http, "https://example.com/f.ics", zone), "F", 0, 60, false) { now }
        s.accountStore.remove(acct)
        assertTrue(s.accounts.value.isEmpty())
        assertTrue(s.collections.value.isEmpty())
        assertTrue(s.queryInstances(range, zone).isEmpty())
    }
}
