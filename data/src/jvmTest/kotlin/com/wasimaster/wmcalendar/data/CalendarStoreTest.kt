package com.wasimaster.wmcalendar.data

import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random
import kotlin.time.Instant

class CalendarStoreTest {
    private val zone = zoneOf("Asia/Dhaka")
    private val day = LocalDate.of(2026, 11, 23)

    private fun store(): Pair<CalendarStore, Long> {
        val s = CalendarStore(JdbcSql(), clock = { Instant.parse("2026-11-23T03:00:00Z") }, io = Dispatchers.Unconfined, today = { day })
        val cal = s.ensureStarterCalendar("On this phone", "Personal", 0xFF3366CC.toInt())!!
        return s to cal
    }

    private fun at(d: Int, h: Int, m: Int = 0) = TimeSpec.Zoned(LocalDateTime.of(2026, 11, d, h, m), zone)

    private fun week() = DayRange(day, day.plusDays(6))

    @Test fun createdEventShowsAndUndoRemovesIt() = runTest {
        val (s, cal) = store()
        val (_, token) = s.create(Item(collectionId = cal, uid = "", title = "Dentist", start = at(24, 10), end = at(24, 11)))
        assertEquals(listOf("Dentist"), s.queryInstances(week(), zone).map { it.title })
        s.undo(token)
        assertTrue(s.queryInstances(week(), zone).isEmpty())
    }

    @Test fun editThisOccurrenceLeavesTheRest() = runTest {
        val (s, cal) = store()
        val (id, _) = s.create(Item(collectionId = cal, uid = "", title = "Standup", start = at(23, 9), end = at(23, 9, 15), rules = listOf(RRuleCodec.parse("FREQ=DAILY"))))
        val master = s.item(id)!!
        val occ = LocalDateTime.of(2026, 11, 25, 9, 0)
        val edited = master.copy(title = "Standup (moved)", start = at(25, 10), end = at(25, 10, 15))
        assertEquals(1, s.previewEdit(id, occ, edited, EditScope.THIS).affected)
        s.edit(id, occ, edited, EditScope.THIS)
        val list = s.queryInstances(week(), zone)
        assertEquals(7, list.size)
        assertEquals(1, list.count { it.title == "Standup (moved)" && it.startLocal.hour == 10 })
    }

    @Test fun editFollowingSplitsAndKeepsLaterChanges() = runTest {
        val (s, cal) = store()
        val (id, _) = s.create(Item(collectionId = cal, uid = "", title = "Gym", start = at(23, 18), end = at(23, 19), rules = listOf(RRuleCodec.parse("FREQ=DAILY;COUNT=7"))))
        val master = s.item(id)!!
        // One later occurrence changed on its own first.
        s.edit(id, LocalDateTime.of(2026, 11, 28, 18, 0), master.copy(title = "Gym with Sam", start = at(28, 18), end = at(28, 19)), EditScope.THIS)
        val preview = s.previewEdit(id, LocalDateTime.of(2026, 11, 26, 18, 0), master.copy(start = at(26, 7), end = at(26, 8)), EditScope.FOLLOWING)
        assertEquals(4, preview.affected)
        assertEquals(1, preview.overridesKept)
        s.edit(id, LocalDateTime.of(2026, 11, 26, 18, 0), master.copy(start = at(26, 7), end = at(26, 8)), EditScope.FOLLOWING)
        val list = s.queryInstances(week(), zone)
        assertEquals(7, list.size)
        assertEquals(listOf(18, 18, 18, 7, 7, 7, 7), list.map { it.startLocal.hour })
        assertTrue(list.any { it.title == "Gym with Sam" && it.startLocal.hour == 7 })
    }

    @Test fun deleteThisThenUndoBringsItBack() = runTest {
        val (s, cal) = store()
        val (id, _) = s.create(Item(collectionId = cal, uid = "", title = "Walk", start = at(23, 7), end = at(23, 8), rules = listOf(RRuleCodec.parse("FREQ=DAILY"))))
        val token = s.delete(id, LocalDateTime.of(2026, 11, 24, 7, 0), EditScope.THIS)
        assertEquals(6, s.queryInstances(week(), zone).size)
        s.undo(token)
        assertEquals(7, s.queryInstances(week(), zone).size)
    }

    @Test fun deleteFollowingEndsTheSeries() = runTest {
        val (s, cal) = store()
        val (id, _) = s.create(Item(collectionId = cal, uid = "", title = "Course", start = at(23, 7), end = at(23, 8), rules = listOf(RRuleCodec.parse("FREQ=DAILY"))))
        s.delete(id, LocalDateTime.of(2026, 11, 26, 7, 0), EditScope.FOLLOWING)
        assertEquals(3, s.queryInstances(week(), zone).size)
        assertTrue(s.queryInstances(DayRange(day.plusYears(1), day.plusYears(1).plusDays(6)), zone).isEmpty())
    }

    @Test fun allDayEventStaysOnItsDayInEveryZone() = runTest {
        val (s, cal) = store()
        s.create(Item(collectionId = cal, uid = "", title = "Holiday", start = TimeSpec.AllDay(day), end = TimeSpec.AllDay(day.plusDays(1))))
        for (z in listOf("Pacific/Kiritimati", "Pacific/Pago_Pago", "UTC", "Asia/Dhaka")) {
            val list = s.queryInstances(DayRange(day.minusDays(1), day.plusDays(1)), zoneOf(z))
            assertEquals(z, listOf(day), list.map { it.startDay })
            assertEquals(z, day, list.single().endDay)
        }
    }

    @Test fun searchFindsByPrefixAndPersonAcrossHistory() = runTest {
        val (s, cal) = store()
        s.create(Item(collectionId = cal, uid = "", title = "Quarterly review", location = "Room 4", start = TimeSpec.Zoned(LocalDateTime.of(2019, 3, 1, 10, 0), zone)))
        s.create(Item(collectionId = cal, uid = "", title = "Lunch", start = at(30, 13)))
        assertEquals(listOf("Quarterly review"), s.runSearch("quart", zone).map { it.title })
        assertEquals(listOf("Quarterly review"), s.runSearch("room", zone).map { it.title })
        assertTrue(s.runSearch("zzz", zone).isEmpty())
    }

    @Test fun historyRecordsEveryChange() = runTest {
        val (s, cal) = store()
        val (id, _) = s.create(Item(collectionId = cal, uid = "", title = "A", start = at(24, 9)))
        val item = s.item(id)!!
        s.edit(id, item.start.local, item.copy(title = "B"), EditScope.ALL)
        val h = s.history(item.uid)
        assertEquals(listOf("update", "insert"), h.map { it.op })
        assertEquals("A", h.first().before!!.title)
        assertEquals("B", h.first().after!!.title)
    }

    @Test fun deletingACalendarIsUndoable() = runTest {
        val (s, cal) = store()
        s.create(Item(collectionId = cal, uid = "", title = "Kept", start = at(24, 9), rules = listOf(RRuleCodec.parse("FREQ=WEEKLY"))))
        val token = s.deleteCollection(cal)
        assertNull(s.collections.value.firstOrNull { it.id == cal })
        s.undo(token)
        assertNotNull(s.collections.value.firstOrNull { it.id == cal })
        assertEquals(1, s.queryInstances(week(), zone).size)
    }

    @Test fun farFutureQueryWidensTheIndex() = runTest {
        val (s, cal) = store()
        s.create(Item(collectionId = cal, uid = "", title = "Birthday", start = TimeSpec.AllDay(LocalDate.of(1990, 5, 4)), rules = listOf(RRuleCodec.parse("FREQ=YEARLY"))))
        val list = s.queryInstances(DayRange(LocalDate.of(2061, 5, 1), LocalDate.of(2061, 5, 31)), zone)
        assertEquals(listOf(LocalDate.of(2061, 5, 4)), list.map { it.startDay })
    }

    /** Any run of changes, undone step by step in reverse, leaves the store as it was. */
    @Test fun randomChangesUndoneInReverseRestoreEverything() = runTest {
        val (s, cal) = store()
        val r = Random(7)
        s.create(Item(collectionId = cal, uid = "", title = "Seed", start = at(23, 8), rules = listOf(RRuleCodec.parse("FREQ=DAILY;COUNT=10"))))
        val range = DayRange(day, day.plusDays(13))
        val before = s.queryInstances(range, zone).map { Triple(it.title, it.startLocal, it.endLocal) }
        val tokens = ArrayList<com.wasimaster.wmcalendar.engine.UndoToken>()
        repeat(40) {
            val list = s.queryInstances(range, zone)
            val pick = list.randomOrNull(r)
            when (if (pick == null) 0 else r.nextInt(4)) {
                0 -> tokens += s.create(Item(collectionId = cal, uid = "", title = "N$it", start = at(23 + r.nextInt(6), 6 + r.nextInt(12)))).second
                1 -> {
                    val m = s.item(pick!!.masterId)!!
                    val scope = EditScope.entries[r.nextInt(3)]
                    val shift = r.nextLong(-2, 3)
                    val st = m.start.withLocal(pick.key.occurrence.plusHours(shift))
                    tokens += s.edit(pick.masterId, pick.key.occurrence, m.copy(title = "E$it", start = st, end = st.plus(m.duration)), scope)
                }
                2 -> tokens += s.delete(pick!!.masterId, pick.key.occurrence, EditScope.entries[r.nextInt(3)])
                else -> tokens += s.duplicate(pick!!.masterId).second
            }
        }
        for (t in tokens.asReversed()) s.undo(t)
        assertEquals(before, s.queryInstances(range, zone).map { Triple(it.title, it.startLocal, it.endLocal) })
    }
}
