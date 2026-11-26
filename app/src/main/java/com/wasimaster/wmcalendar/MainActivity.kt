package com.wasimaster.wmcalendar

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import android.provider.CalendarContract
import com.wasimaster.wmcalendar.platform.device.DeviceMirror
import com.wasimaster.wmcalendar.reminders.Reminders
import com.wasimaster.wmcalendar.sync.Prefill
import com.wasimaster.wmcalendar.ui.AppRoot
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toKotlinLocalDate
import kotlinx.datetime.toKotlinLocalDateTime

class MainActivity : ComponentActivity() {
    /** What another app sent with ACTION_INSERT, in CalendarContract's extras. */
    private fun prefill(i: Intent): Prefill {
        fun time(key: String) = i.getLongExtra(key, -1L).takeIf { it > 0 }?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime().toKotlinLocalDateTime() }
        return Prefill(
            title = i.getStringExtra(CalendarContract.Events.TITLE) ?: i.getStringExtra(Intent.EXTRA_SUBJECT) ?: "",
            location = i.getStringExtra(CalendarContract.Events.EVENT_LOCATION) ?: "",
            description = i.getStringExtra(CalendarContract.Events.DESCRIPTION) ?: i.getStringExtra(Intent.EXTRA_TEXT) ?: "",
            start = time(CalendarContract.EXTRA_EVENT_BEGIN_TIME),
            end = time(CalendarContract.EXTRA_EVENT_END_TIME),
            allDay = i.getBooleanExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, false),
            rrule = i.getStringExtra(CalendarContract.Events.RRULE),
            emails = i.getStringExtra(Intent.EXTRA_EMAIL)?.split(',', ';')?.map { it.trim() }?.filter { '@' in it }.orEmpty(),
            busy = i.getIntExtra(CalendarContract.Events.AVAILABILITY, CalendarContract.Events.AVAILABILITY_BUSY) != CalendarContract.Events.AVAILABILITY_FREE,
        )
    }

    /** A provider event another app pointed at: its copy here, opened. */
    private fun openProviderEvent(eventId: Long, edit: Boolean) {
        val store = Wiring.store(this)
        Thread {
            val item = DeviceMirror.itemFor(store, eventId)
            if (item != null) Wiring.pendingOpen.value = (item.masterId ?: item.id) to item.recurrenceId?.local
        }.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Reopened from Recents after Back closed it (Android 11 and older finish the root activity
        // on Back), the activity gets the intent it first came with: the file it imported, the event
        // another app added or the reminder tapped would all come again. Only a new intent counts.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) takeSafely(intent)
        setContent { AppRoot() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeSafely(intent)
    }

    /**
     * Any app can start this activity with any extras: one it cannot unparcel, or of the wrong
     * type, throws on first read, and would close the app the person was in the middle of.
     */
    private fun takeSafely(intent: Intent?) {
        runCatching { take(intent) }
    }

    /** Quick add with [text] typed in, trimmed to what fits one event. */
    private fun quickRoute(text: String?): String =
        "quickadd" + (text?.trim()?.take(500)?.takeIf { it.isNotEmpty() }?.let { "?text=" + android.net.Uri.encode(it) } ?: "")

    /** A tapped reminder opens its event; a calendar file opens the import; a webcal link, subscribing. */
    private fun take(intent: Intent?) {
        when (intent?.action) {
            "com.wasimaster.wmcalendar.TODAY" -> {
                Wiring.pendingDate.value = java.time.LocalDate.now().toKotlinLocalDate(); return
            }
            "com.wasimaster.wmcalendar.OPEN" -> {
                // Only the app's own screens: a widget names one of these.
                intent.getStringExtra("route")?.takeIf { it in setOf("tasks", "habits", "countdowns", "planner") }?.let { Wiring.pendingRoute.value = it }
                return
            }
            "com.wasimaster.wmcalendar.SEARCH" -> {
                Wiring.pendingRoute.value = "search"; return
            }
            "com.wasimaster.wmcalendar.QUICK_ADD" -> {
                Wiring.pendingRoute.value = quickRoute(intent.getStringExtra(Intent.EXTRA_TEXT)); return
            }
            Intent.ACTION_PROCESS_TEXT -> {
                // Text picked in another app: "Add to calendar" in its selection menu.
                Wiring.pendingRoute.value = quickRoute(intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()); return
            }
            Intent.ACTION_INSERT, Intent.ACTION_EDIT -> {
                // Another app (a mail, a booking, Maps) adding an event: the editor opens with what it sent.
                val data = intent.data
                if (intent.action == Intent.ACTION_EDIT && data != null && data.authority == CalendarContract.AUTHORITY) {
                    data.lastPathSegment?.toLongOrNull()?.let { openProviderEvent(it, edit = true); return }
                }
                Wiring.pendingInsert.value = prefill(intent)
                return
            }
            Intent.ACTION_VIEW -> {
                val data = intent.data ?: return
                if (data.scheme.equals("webcal", true) || data.scheme.equals("webcals", true)) Wiring.pendingSubscribe.value = data.toString()
                else if (data.authority == CalendarContract.AUTHORITY) {
                    val segs = data.pathSegments
                    when {
                        segs.firstOrNull() == "time" -> segs.getOrNull(1)?.toLongOrNull()?.let {
                            Wiring.pendingDate.value = java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toKotlinLocalDate()
                        }
                        segs.firstOrNull() == "events" -> segs.getOrNull(1)?.toLongOrNull()?.let { openProviderEvent(it, edit = false) }
                    }
                } else if (!Incoming.ownPrivate(this, data)) Wiring.pendingImport.value = data
                return
            }
            Intent.ACTION_SEND -> {
                if (intent.type == "text/plain") {
                    Wiring.pendingRoute.value = quickRoute(intent.getStringExtra(Intent.EXTRA_TEXT)); return
                }
                @Suppress("DEPRECATION")
                val uri = intent.getParcelableExtra<android.os.Parcelable>(Intent.EXTRA_STREAM) as? android.net.Uri ?: return
                if (Incoming.ownPrivate(this, uri)) return
                // A picture goes to quick add, which has WM Keyboard read it; a file, to the import.
                if (intent.type?.startsWith("image/") == true) {
                    Wiring.pendingPicture.value = uri
                    Wiring.pendingRoute.value = "quickadd"
                    return
                }
                Wiring.pendingImport.value = uri
                return
            }
        }
        val id = intent?.getLongExtra(Reminders.EXTRA_OPEN_ITEM, 0L) ?: 0L
        if (id == 0L) return
        val occ = intent?.getStringExtra(Reminders.EXTRA_OPEN_OCC)?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }
        Wiring.pendingOpen.value = id to occ
        intent?.removeExtra(Reminders.EXTRA_OPEN_ITEM)
    }
}

/** Checks on what other apps hand to [MainActivity]. */
internal object Incoming {
    /**
     * Whether [uri] points into this app's own files or providers. Another app cannot read
     * those, but it can hand the address over: the import or the picture reader would then
     * read the app's own data (its database, its settings) on the sender's behalf.
     */
    fun ownPrivate(context: android.content.Context, uri: android.net.Uri): Boolean = when (uri.scheme?.lowercase()) {
        "file" -> {
            val path = uri.path?.let { runCatching { java.io.File(it).canonicalPath }.getOrNull() }
            path == null || listOf(context.dataDir, context.createDeviceProtectedStorageContext().dataDir).any { d ->
                val root = runCatching { d.canonicalPath }.getOrDefault(d.path)
                path == root || path.startsWith(root + java.io.File.separator)
            }
        }
        // "0@authority" names the same provider for user 0.
        "content" -> uri.authority?.substringAfterLast('@')?.let { context.packageManager.resolveContentProvider(it, 0)?.packageName == context.packageName } ?: true
        else -> false
    }
}
