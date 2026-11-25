package com.wasimaster.wmcalendar.alarm

import android.app.Application
import com.wasimaster.wmcalendar.engine.AlertLevel
import com.wasimaster.wmcalendar.reminders.Reminders
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the before-unlock copy sets again when the clock moves, or the phone restarts again, before the first unlock. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LockedPlanTest {
    private val now = 1_800_000_000_000L

    private fun mirror(vararg rows: Triple<String, Long, String?>) = JSONArray().apply {
        for ((k, t, level) in rows) put(JSONObject().put("k", k).put("t", t).put("alarm", level == "ALARM").apply { level?.let { put("level", it) } })
    }

    @Test fun whatIsStillToComeIsSet() {
        val plan = Reminders.lockedPlan(mirror(Triple("a", now + 60_000, "ALARM"), Triple("b", now - 3_600_000, null)), emptySet(), emptyMap(), now)
        assertEquals(listOf("a"), plan.map { it.key })
        // The level rides along, so a wake-up still rings as an alarm before the settings can be read.
        assertEquals(AlertLevel.ALARM, plan.single().level)
        assertTrue(plan.single().alarmClock)
    }

    @Test fun oneThatRangSinceTheRebootIsNotSetAgain() {
        // Rang half a minute ago; a time-zone change re-arming from the copy would ring it twice.
        val plan = Reminders.lockedPlan(mirror(Triple("a", now - 30_000, null)), setOf("a"), emptyMap(), now)
        assertTrue(plan.isEmpty())
    }

    @Test fun aSnoozeKeepsItsSnoozedTime() {
        val plan = Reminders.lockedPlan(mirror(Triple("a", now - 30_000, null)), setOf("a"), mapOf("a" to now + 600_000), now)
        assertEquals(now + 600_000, plan.single().at)
    }

    @Test fun aSnoozeWhoseTimePassedDuringARestartRingsAtOnce() {
        val plan = Reminders.lockedPlan(mirror(Triple("a", now - 3_600_000, null)), setOf("a"), mapOf("a" to now - 120_000), now)
        assertEquals(now, plan.single().at)
    }

    @Test fun aCopyFromBeforeLevelsWereKeptStillRings() {
        val arr = JSONArray().put(JSONObject().put("k", "a").put("t", now + 1000))
        val plan = Reminders.lockedPlan(arr, emptySet(), emptyMap(), now)
        assertNull(plan.single().level)
        assertNull(plan.single().title)
    }
}
