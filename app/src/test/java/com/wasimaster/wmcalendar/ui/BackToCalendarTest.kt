package com.wasimaster.wmcalendar.ui

import android.app.Application
import android.os.Looper
import com.wasimaster.wmcalendar.MainActivity
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmsuite.time.now
import com.wasimaster.wmsuite.time.plusDays
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * A reminder tapped, or a day asked for by a widget, while the calendar is already showing must
 * not stack a second calendar under the first.
 *
 * Opening an event goes back to the calendar the same way (AppRoot's backToCalendar), but is
 * not tested here: under Robolectric the event page's opening animation never settles, so its
 * Back handler keeps every press.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BackToCalendarTest {
    private fun idle(ms: Long) {
        val looper = shadowOf(Looper.getMainLooper())
        var left = ms
        while (left > 0) {
            looper.idleFor(Duration.ofMillis(16))
            Thread.sleep(4)
            left -= 16
        }
        looper.idle()
    }

    /** Opens the calendar, runs [ask] once it shows, and counts the presses of Back that leave the app. */
    private fun backsToLeave(ask: () -> Unit): Int {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        idle(1500)
        ask()
        idle(1500)
        val activity = controller.get()
        var presses = 0
        while (!activity.isFinishing && presses < 5) {
            activity.onBackPressedDispatcher.onBackPressed()
            presses++
            idle(800)
        }
        controller.pause().stop().destroy()
        idle(100)
        return presses
    }

    @Test fun aDayAskedForOverTheCalendarDoesNotStackAnother() {
        Wiring.prefs(RuntimeEnvironment.getApplication())[S.onboarded] = true
        assertEquals(1, backsToLeave { Wiring.pendingDate.value = LocalDate.now().plusDays(3) })
    }
}
