package com.wasimaster.wmcalendar.ui

import android.app.Application
import android.net.Uri
import com.wasimaster.wmcalendar.ui.countdowns.CountdownSaver
import com.wasimaster.wmcalendar.ui.files.Files
import com.wasimaster.wmcalendar.ui.habits.HabitSaver
import com.wasimaster.wmcalendar.ui.tasks.TaskTargetSaver
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/**
 * Fourth bug hunt: saved state written by another version of the app must not crash the screen
 * that reads it back, and a settings or theme file picked by mistake is read only so far.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FourthPassTest {
    @Test
    fun savedStateOfAnotherShapeIsDropped() {
        assertNull(TaskTargetSaver.restore(listOf("edit")))
        assertNull(TaskTargetSaver.restore(listOf("new", 5, null, null)))
        assertNull(CountdownSaver.restore(listOf(1L, "Trip")))
        assertNull(HabitSaver.restore(listOf("Run")))
    }

    @Test
    fun aSmallFileIsReadAndABigOneRefused() {
        val context = RuntimeEnvironment.getApplication()
        val small = File.createTempFile("theme", ".json").apply { writeText("{\"kind\":\"wmcalendar-theme\"}"); deleteOnExit() }
        assertArrayEquals(small.readBytes(), Files.read(context, Uri.fromFile(small), Files.SMALL))
        // A video picked instead of a theme: refused once past the cap, not read whole into memory.
        val big = File.createTempFile("video", ".mp4").apply { writeBytes(ByteArray((Files.SMALL + 1).toInt())); deleteOnExit() }
        assertThrows(IOException::class.java) { Files.read(context, Uri.fromFile(big), Files.SMALL) }
        // The calendar import's own, larger cap still takes it.
        Files.read(context, Uri.fromFile(big))
    }
}
