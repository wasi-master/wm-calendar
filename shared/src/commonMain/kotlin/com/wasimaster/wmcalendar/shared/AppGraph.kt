package com.wasimaster.wmcalendar.shared

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.UndoToken
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.sync.SyncEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone

/**
 * The shared app's one of everything, made once by the platform's entry point (the desktop's
 * main, the web page's main) and handed to [App]. No DI, as in the other WM apps.
 *
 * Build it with [AppGraph.open]; [startServices] (Services.kt) then runs what keeps going while
 * the app is open: sync on schedule, reminders, the database watch, backups.
 */
class AppGraph private constructor(
    val host: Host,
    val store: CalendarStore,
    val prefs: Prefs,
) {
    /** Every coroutine that outlives a screen. */
    val scope = CoroutineScope(SupervisorJob() + IoDispatcher)

    /** The zone the calendar is drawn in: the machine's, or the one the person pinned in settings. */
    val zone: StateFlow<TimeZone> get() = _zone
    internal val _zone = MutableStateFlow(TimeZone.currentSystemDefault())

    /** One place for every message and its Undo, above whichever screen is open. */
    val snackbar = SnackbarHostState()

    /** Set by [startServices]; the sync engine for every account, with the host's network and secrets. */
    lateinit var sync: SyncEngine
        internal set

    /** Shows [message]; with [undo], an Undo button that takes the change back. */
    fun say(message: String, undo: UndoToken? = null) {
        scope.launch {
            val r = snackbar.showSnackbar(message, actionLabel = if (undo != null) "Undo" else null, withDismissAction = undo == null, duration = SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed && undo != null) {
                val back = store.undo(undo)
                if (back == null) snackbar.showSnackbar("That change can no longer be undone")
            }
        }
    }

    companion object {
        /** Opens the store on the host's database and reads the settings. */
        suspend fun open(host: Host): AppGraph {
            val sql = host.openDatabase()
            val store = CalendarStore(sql, io = IoDispatcher)
            return AppGraph(host, store, Prefs(host.keyValue))
        }
    }
}
