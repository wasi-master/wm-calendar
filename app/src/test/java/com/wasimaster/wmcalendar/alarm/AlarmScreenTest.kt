package com.wasimaster.wmcalendar.alarm

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import com.wasimaster.wmcalendar.engine.AlertLevel
import com.wasimaster.wmcalendar.engine.DueAlarm
import com.wasimaster.wmcalendar.reminders.ReminderReceiver
import com.wasimaster.wmcalendar.reminders.Reminders
import com.wasimaster.wmsuite.time.minusSeconds
import com.wasimaster.wmsuite.time.plusSeconds
import com.wasimaster.wmsuite.time.toEpochMilli
import kotlinx.datetime.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.time.Instant

/** The full-screen reminder: what reaches it, what it shows over the lock screen, and how it answers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AlarmScreenTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private val start = Instant.parse("2026-11-26T09:00:00Z")
    private val due = DueAlarm(
        key = "uid-1|2026-11-26T09:00|10|s", itemId = 42, masterId = 42, occurrence = LocalDateTime.parse("2026-11-26T09:00"),
        title = "Dentist", location = "12 High St", start = start, end = start.plusSeconds(1800), allDay = false,
        fireAt = start.minusSeconds(600), level = AlertLevel.FULLSCREEN, collectionId = 1, color = 0xFF1E5BC6.toInt(), minutesBefore = 10,
    )

    private fun intent(a: DueAlarm?, title: String?, details: Boolean) =
        Reminders.alarmScreenIntent(context, AlarmActivity::class.java, a, a?.key ?: "k", title, AlertLevel.FULLSCREEN, listOf(5, 10, 30), details)

    @Test fun theReminderComesThroughWhole() {
        val s = AlarmShown.from(intent(due, due.title, details = false))!!
        assertEquals(due.key, s.key)
        assertEquals("Dentist", s.title)
        assertEquals(start.toEpochMilli(), s.start)
        assertEquals(start.plusSeconds(1800).toEpochMilli(), s.end)
        assertEquals("12 High St", s.place)
        assertEquals(42L, s.item)
        assertEquals("2026-11-26T09:00", s.occurrence)
        assertEquals(AlertLevel.FULLSCREEN, s.level)
        // Two snooze buttons, as on the notification.
        assertEquals(listOf(5, 10), s.snoozes)
    }

    @Test fun lockedWithoutDetailsItSaysOnlyThatAReminderIsDue() {
        val s = AlarmShown.from(intent(due, due.title, details = false))!!
        val locked = s.visible(unlocked = false)
        assertNull(locked.title)
        assertNull(locked.place)
        assertFalse(locked.showTimes)
        // Unlocked, or with details allowed on the lock screen, it says what it is.
        assertEquals("Dentist", s.visible(unlocked = true).title)
        assertEquals("12 High St", AlarmShown.from(intent(due, due.title, details = true))!!.visible(unlocked = false).place)
    }

    @Test fun beforeTheFirstUnlockItHasOnlyWhatTheCopyHad() {
        // No plan: no times, no place, no event to open; the title only if the copy kept one.
        val s = AlarmShown.from(intent(null, null, details = false))!!
        assertNull(s.start)
        assertNull(s.place)
        assertEquals(0L, s.item)
        assertNull(s.visible(unlocked = true).title)
    }

    @Test fun anIntentWithoutAReminderShowsNothing() {
        assertNull(AlarmShown.from(Intent(context, AlarmActivity::class.java)))
        assertNull(AlarmShown.from(null))
        assertNull(AlarmShown.from(Intent().putExtra(Reminders.EXTRA_KEY, "")))
    }

    @Test fun eachReminderHasItsOwnScreenIntent() {
        val a = intent(due, "A", false)
        val b = intent(due.copy(key = "uid-2|2026-11-26T09:00|10|s"), "B", false)
        // PendingIntents tell intents apart by their data, never their extras.
        assertFalse(a.filterEquals(b))
    }

    @Test fun snoozeAndDismissGoThroughTheReceiver() {
        Reminders.answer(context, due.key, Reminders.ACTION_SNOOZE, 10, "Dentist", AlertLevel.FULLSCREEN)
        val sent = shadowOf(context).broadcastIntents.last()
        assertEquals(ComponentName(context, ReminderReceiver::class.java), sent.component)
        assertEquals(Reminders.ACTION_SNOOZE, sent.action)
        assertEquals(due.key, sent.getStringExtra(Reminders.EXTRA_KEY))
        assertEquals(10, sent.getIntExtra(Reminders.EXTRA_MINUTES, 0))
        assertEquals(AlertLevel.FULLSCREEN.name, sent.getStringExtra(Reminders.EXTRA_LEVEL))
        Reminders.answer(context, due.key, Reminders.ACTION_DISMISS)
        assertEquals(Reminders.ACTION_DISMISS, shadowOf(context).broadcastIntents.last().action)
    }

    @Test fun theScreenIsPrivateAndRunsBeforeUnlock() {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getActivityInfo(ComponentName(context, AlarmActivity::class.java), PackageManager.MATCH_DIRECT_BOOT_AWARE or PackageManager.MATCH_DIRECT_BOOT_UNAWARE)
        assertFalse(info.exported)
        assertTrue(info.directBootAware)
        assertTrue(info.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS != 0)
        assertTrue(info.taskAffinity != context.packageName)
    }
}
