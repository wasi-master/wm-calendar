package com.wasimaster.wmcalendar.data

import com.wasimaster.wmcalendar.engine.Changes
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.SearchQuery
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Instant

class LookBackTest {
    private val zone = zoneOf("Asia/Dhaka")
    private val day = LocalDate.of(2026, 11, 23)
    private var now = Instant.parse("2026-11-23T03:00:00Z")

    private fun store(): Pair<CalendarStore, Long> {
        val s = CalendarStore(JdbcSql(), clock = { now }, io = Dispatchers.Unconfined, today = { day })
        val cal = s.ensureStarterCalendar("On this phone", "Personal", 0xFF3366CC.toInt())!!
        return s to cal
    }

    private fun at(d: Int, h: Int, m: Int = 0) = TimeSpec.Zoned(LocalDateTime.of(2026, 11, d, h, m), zone)
    private fun week() = DayRange(day, day.plusDays(6))
    private fun titles(list: List<com.wasimaster.wmcalendar.engine.Instance>) = list.map { it.title + "@" + it.startLocal.toLocalTime() }.sorted()

    @Test fun theCalendarAsItWasBeforeEachChange() = runTest {
        val (s, cal) = store()
        val (a, _) = s.create(Item(collectionId = cal, uid = "", title = "Dentist", start = at(24, 10), end = at(24, 11)))
        val (b, _) = s.create(Item(collectionId = cal, uid = "", title = "Standup", start = at(23, 9), end = at(23, 9, 15), rules = listOf(RRuleCodec.parse("FREQ=DAILY;COUNT=3"))))
        val start = titles(s.queryInstances(week(), zone))
        val dentist = s.item(a)!!
        s.put(dentist.copy(title = "Dentist (moved)", start = at(24, 15), end = at(24, 16)), "Move dentist")
        s.shiftAll(listOf(b to LocalDateTime.of(2026, 11, 24, 9, 0)), Duration.ofMinutes(30), "Late")
        s.delete(a, LocalDateTime.of(2026, 11, 24, 15, 0), com.wasimaster.wmcalendar.engine.EditScope.ALL)
        val moments = s.moments()
        assertEquals(5, moments.size)
        // Before the move: as it started.
        val beforeMove = moments.first { it.label == "Move dentist" }.group
        assertEquals(start, titles(s.instancesBefore(beforeMove, week(), zone)))
        // Before the delete: moved dentist and the late standup are there.
        val beforeDelete = moments.first().group
        val then = titles(s.instancesBefore(beforeDelete, week(), zone))
        assertTrue("Dentist (moved)@15:00" in then)
        assertTrue("Standup@09:30" in then)
        // Before the very first change: nothing.
        assertTrue(s.instancesBefore(moments.last().group, week(), zone).isEmpty())
    }

    @Test fun shiftingARunIsOneUndo() = runTest {
        val (s, cal) = store()
        val (a, _) = s.create(Item(collectionId = cal, uid = "", title = "A", start = at(24, 9), end = at(24, 10)))
        val (b, _) = s.create(Item(collectionId = cal, uid = "", title = "B", start = at(24, 10), end = at(24, 11)))
        val token = s.shiftAll(listOf(a to LocalDateTime.of(2026, 11, 24, 9, 0), b to LocalDateTime.of(2026, 11, 24, 10, 0)), Duration.ofMinutes(15), "Late")!!
        assertEquals(listOf("A@09:15", "B@10:15"), titles(s.queryInstances(week(), zone)))
        s.undo(token)
        assertEquals(listOf("A@09:00", "B@10:00"), titles(s.queryInstances(week(), zone)))
    }

    @Test fun changesFromSyncAreNewsAndSearchReadsDays() = runTest {
        val (s, cal) = store()
        s.create(Item(collectionId = cal, uid = "", title = "Dentist", start = at(24, 10), end = at(24, 11)), "sync")
        s.create(Item(collectionId = cal, uid = "", title = "Dentist again", start = TimeSpec.Zoned(LocalDateTime.of(2025, 3, 4, 10, 0), zone)), "you")
        val news = Changes.summarize(s.changesSince(Instant.EPOCH))
        assertEquals(listOf("Dentist"), news.map { it.title })
        val found = s.runSearch(SearchQuery.read("dentist last year", day), zone)
        assertEquals(listOf("Dentist again"), found.map { it.title })
    }
}
