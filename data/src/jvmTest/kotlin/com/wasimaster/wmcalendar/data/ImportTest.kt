package com.wasimaster.wmcalendar.data

import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import com.wasimaster.wmcalendar.engine.ics.ImportMode
import com.wasimaster.wmsuite.time.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Instant

class ImportTest {
    private val zone = zoneOf("Asia/Dhaka")
    private val week = DayRange(LocalDate.of(2026, 11, 23), LocalDate.of(2026, 11, 29))

    private fun store(): Pair<CalendarStore, Long> {
        val s = CalendarStore(JdbcSql(), clock = { Instant.parse("2026-11-23T03:00:00Z") }, io = Dispatchers.Unconfined, today = { LocalDate.of(2026, 11, 23) })
        return s to s.ensureStarterCalendar("On this phone", "Personal", 0xFF3366CC.toInt())!!
    }

    private fun file(title: String = "Standup") = listOf(
        "BEGIN:VCALENDAR", "VERSION:2.0",
        "BEGIN:VEVENT", "UID:standup@x", "DTSTART;TZID=Asia/Dhaka:20261123T093000", "DTEND;TZID=Asia/Dhaka:20261123T094500",
        "RRULE:FREQ=DAILY;COUNT=5", "SUMMARY:$title", "END:VEVENT",
        "BEGIN:VEVENT", "UID:standup@x", "RECURRENCE-ID;TZID=Asia/Dhaka:20261124T093000", "DTSTART;TZID=Asia/Dhaka:20261124T110000",
        "DTEND;TZID=Asia/Dhaka:20261124T111500", "SUMMARY:$title (late)", "END:VEVENT",
        "BEGIN:VEVENT", "UID:lunch@x", "DTSTART;TZID=Asia/Dhaka:20261125T130000", "DTEND;TZID=Asia/Dhaka:20261125T140000", "SUMMARY:Lunch", "END:VEVENT",
        "END:VCALENDAR",
    ).joinToString("\r\n")

    @Test fun importsOnceAndUndoesAsOneStep() = runTest {
        val (s, cal) = store()
        val series = IcsCodec.decode(file()).series
        assertEquals(2, s.previewImport(cal, series, ImportMode.SKIP_EXISTING).added)
        val (r, token) = s.import(cal, series, ImportMode.SKIP_EXISTING, "Import")
        assertEquals(2, r.added)
        val list = s.queryInstances(week, zone)
        assertEquals(6, list.size)
        assertEquals(1, list.count { it.title == "Standup (late)" && it.startLocal.hour == 11 })
        // The same file again adds nothing.
        val (again, none) = s.import(cal, series, ImportMode.SKIP_EXISTING, "Import")
        assertEquals(2, again.same)
        assertEquals(null, none)
        s.undo(token!!)
        assertTrue(s.queryInstances(week, zone).isEmpty())
    }

    @Test fun replaceKeepsTheEventsIdentity() = runTest {
        val (s, cal) = store()
        s.import(cal, IcsCodec.decode(file()).series, ImportMode.SKIP_EXISTING, "Import")
        val before = s.queryInstances(week, zone).first { it.title == "Lunch" }.itemId
        val (r, _) = s.import(cal, IcsCodec.decode(file("Daily sync")).series, ImportMode.REPLACE, "Import")
        assertEquals(1, r.updated)
        assertEquals(1, r.same)
        val after = s.queryInstances(week, zone)
        assertEquals(before, after.first { it.title == "Lunch" }.itemId)
        assertEquals(4, after.count { it.title == "Daily sync" })
    }

    @Test fun keepBothMakesASeparateCopy() = runTest {
        val (s, cal) = store()
        val series = IcsCodec.decode(file()).series
        s.import(cal, series, ImportMode.SKIP_EXISTING, "Import")
        s.import(cal, series, ImportMode.KEEP_BOTH, "Import")
        assertEquals(12, s.queryInstances(week, zone).size)
    }

    @Test fun replacingContentsChangesOnlyWhatDiffers() = runTest {
        val (s, cal) = store()
        val acct = s.localAccount("Subscriptions")
        val sub = s.saveCollection(Collection(accountId = acct, source = SourceKind.ICS_URL, name = "Team", color = 0, readOnly = true))
        assertEquals(2, s.replaceContents(sub, IcsCodec.decode(file()).series, "Refresh").added)
        val lunchId = s.queryInstances(week, zone).first { it.title == "Lunch" }.itemId
        val next = IcsCodec.decode(file("Daily sync")).series.filter { it.uid == "standup@x" }
        val r = s.replaceContents(sub, next, "Refresh")
        assertEquals(1, r.updated)
        assertEquals(1, r.removed)
        assertEquals(null, s.queryInstances(week, zone).firstOrNull { it.itemId == lunchId })
        assertEquals(1, s.replaceContents(sub, next, "Refresh").same)
    }

    @Test fun exportReadsBackTheSame() = runTest {
        val (s, cal) = store()
        s.import(cal, IcsCodec.decode(file()).series, ImportMode.SKIP_EXISTING, "Import")
        val text = IcsCodec.encode(s.exportSeries(listOf(cal)), "Personal")
        val back = IcsCodec.decode(text)
        assertEquals(2, back.series.size)
        assertNotNull(back.series.first { it.uid == "standup@x" }.overrides.singleOrNull())
        assertEquals("Personal", back.name)
    }
}
