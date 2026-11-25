package com.wasimaster.wmcalendar

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import com.wasimaster.wmcalendar.bridge.TaskerPlugin
import com.wasimaster.wmcalendar.sync.SignIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream

/** The app's doors other apps can knock on: the activity, the sign-in port, the Tasker screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SecurityBugTest {
    private val context get() = RuntimeEnvironment.getApplication()

    // ---- what other apps hand to MainActivity ----

    @Test fun aFileInsideTheAppsOwnDataIsNotOpenedForAnotherApp() {
        val prefs = File(context.dataDir, "shared_prefs/prefs.xml")
        assertTrue(Incoming.ownPrivate(context, Uri.fromFile(prefs)))
        // The same file reached through "..", and the device-protected copy of the reminders.
        val sneaky = Uri.parse("file://" + File(context.cacheDir, "../shared_prefs/secrets.xml").path)
        assertTrue(Incoming.ownPrivate(context, sneaky))
        assertTrue(Incoming.ownPrivate(context, Uri.fromFile(File(context.createDeviceProtectedStorageContext().dataDir, "shared_prefs/reminder_mirror.xml"))))
    }

    @Test fun aFileElsewhereOpensAsBefore() {
        assertFalse(Incoming.ownPrivate(context, Uri.parse("file:///sdcard/Download/term.ics")))
        assertFalse(Incoming.ownPrivate(context, Uri.parse("content://com.android.providers.downloads.documents/document/42")))
        assertFalse(Incoming.ownPrivate(context, Uri.parse("webcal://example.com/cal.ics")))
    }

    @Test fun theAppsOwnProvidersAreNotReadForAnotherApp() {
        assertTrue(Incoming.ownPrivate(context, Uri.parse("content://${context.packageName}.files/shared/x.ics")))
        assertTrue(Incoming.ownPrivate(context, Uri.parse("content://0@${context.packageName}.files/shared/x.ics")))
    }

    @Test fun aViewOfThePrivateDatabaseIsNotTakenToTheImport() {
        Wiring.pendingImport.value = null
        val db = Uri.fromFile(File(context.dataDir, "databases/calendar.db"))
        Robolectric.buildActivity(MainActivity::class.java, Intent(Intent.ACTION_VIEW, db)).create()
        assertNull(Wiring.pendingImport.value)
    }

    @Test fun aSharedStreamOfTheWrongTypeDoesNotCloseTheApp() {
        Wiring.pendingPicture.value = null
        val i = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, Bundle())
        // Before: ClassCastException out of onCreate.
        Robolectric.buildActivity(MainActivity::class.java, i).create()
        assertNull(Wiring.pendingPicture.value)
    }

    // ---- the loopback sign-in ----

    private fun target(s: String): String? = SignIn.requestTarget(ByteArrayInputStream(s.toByteArray()))

    @Test fun theRedirectsPathIsReadFromTheRequestLine() {
        assertEquals("/?code=a&state=b", target("GET /?code=a&state=b HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n"))
        assertNull(target("POST / HTTP/1.1\r\n\r\n"))
        assertNull(target("garbage"))
        assertNull(target(""))
    }

    @Test fun aRequestLineWithoutEndIsCutOffNotHeldInMemory() {
        // A caller on the phone that writes forever without a line break.
        val endless = object : InputStream() { override fun read() = 'a'.code }
        assertNull(SignIn.requestTarget(endless))
    }

    @Test fun aRedirectWithNoSignInUnderWayIsNotTaken() {
        assertFalse(SignIn.deliver(context, "http://127.0.0.1/?code=x&state=nobody"))
    }

    // ---- the Tasker edit screen ----

    @Test fun theTaskerScreenNamesTheAppItHandsTheActionTo() {
        assertNull(TaskerPlugin.callerLabel(context, null))
        assertEquals("org.example.unknown", TaskerPlugin.callerLabel(context, "org.example.unknown"))
    }
}
