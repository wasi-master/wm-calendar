package com.wasimaster.wmcalendar.ui

import android.content.Context
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.UndoToken
import com.wasimaster.wmcalendar.prefs.PrefStore
import com.wasimaster.wmcalendar.settings.S
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.wasimaster.wmsuite.time.now
import com.wasimaster.wmsuite.time.toLocalDate
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone

/**
 * What every screen shares: the store, the settings, the clock, and the one place an undo is
 * offered. Held once at the root and handed down through [LocalHost].
 */
@Stable
class AppHost(val context: Context, val store: CalendarStore, val prefs: PrefStore, val scope: CoroutineScope) {
    val snackbar = SnackbarHostState()
    var now by mutableStateOf(LocalDateTime.now())
        private set
    var zone by mutableStateOf(TimeZone.currentSystemDefault())
        private set
    val today: LocalDate get() = now.toLocalDate()

    /** An occurrence another screen asked the calendar to open, such as a search result. */
    var openRequest by mutableStateOf<com.wasimaster.wmcalendar.engine.Instance?>(null)

    fun tick() {
        now = LocalDateTime.now()
        zone = TimeZone.currentSystemDefault()
    }

    /** Shows what was done with an Undo button; the store can take any change back. */
    fun offerUndo(token: UndoToken) {
        // Group 0 is the store's "nothing was changed" (an event gone by the time it was edited): no Undo to offer.
        if (token.group <= 0L) return
        scope.launch {
            // A group that wrote no rows (every one already as asked) has nothing to take back.
            // Asked off the main thread; if the store cannot say, the Undo is offered as before.
            if (!runCatching { store.canUndo(token) }.getOrDefault(true)) return@launch
            snackbar.currentSnackbarData?.dismiss()
            val seconds = prefs[S.undoSeconds]
            val result = withTimeoutOrNull(seconds * 1000L) {
                snackbar.showSnackbar(token.label, context.getString(R.string.undo), withDismissAction = true, duration = SnackbarDuration.Indefinite)
            }
            if (result == null) snackbar.currentSnackbarData?.dismiss()
            if (result == SnackbarResult.ActionPerformed) attempt { store.undo(token) }
        }
    }

    /**
     * Runs a store call from a button, saying what went wrong instead of letting it end the app:
     * these coroutines have no handler, so a refused change (a read-only calendar, a full disk) would crash.
     */
    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        say(e.message ?: e.javaClass.simpleName)
        null
    }

    /** Shows [text] with an Undo that runs [undo]; for what the journal does not hold (habits, countdowns). */
    fun sayUndo(text: String, undo: () -> Unit) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = withTimeoutOrNull(prefs[S.undoSeconds] * 1000L) {
                snackbar.showSnackbar(text, context.getString(R.string.undo), withDismissAction = true, duration = SnackbarDuration.Indefinite)
            }
            if (result == null) snackbar.currentSnackbarData?.dismiss()
            if (result == SnackbarResult.ActionPerformed) undo()
        }
    }

    /** Shows [text] with a button that runs [run]; what it did can then be undone. */
    fun offer(text: String, action: String, run: suspend () -> UndoToken?) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = withTimeoutOrNull(prefs[S.undoSeconds] * 1000L) {
                snackbar.showSnackbar(text, action, withDismissAction = true, duration = SnackbarDuration.Indefinite)
            }
            if (result == null) snackbar.currentSnackbarData?.dismiss()
            if (result == SnackbarResult.ActionPerformed) attempt { run() }?.let { offerUndo(it) }
        }
    }

    fun say(text: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(text, duration = SnackbarDuration.Short)
        }
    }

    /** Runs a change and offers to take it back. */
    fun change(block: suspend () -> UndoToken) {
        scope.launch { attempt(block)?.let { offerUndo(it) } }
    }

    /**
     * A small write the journal does not hold (a habit's check-in, a countdown): off the main
     * thread, where a sync holding the database would stall the tap into an ANR, and one at a
     * time in the order they were made, so two quick taps cannot land the wrong way round.
     * [then] runs on the main thread with what [block] returned; a failure is said instead.
     */
    fun <T : Any> write(block: () -> T, then: (T) -> Unit = {}) {
        scope.launch { attempt { withContext(WRITES) { block() } }?.let(then) }
    }

    private companion object {
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        val WRITES = Dispatchers.IO.limitedParallelism(1)
    }
}

val LocalHost = staticCompositionLocalOf<AppHost> { error("No AppHost") }

@Composable
fun rememberAppHost(scope: CoroutineScope): AppHost {
    val context = LocalContext.current
    val host = remember { AppHost(context.applicationContext, Wiring.store(context), Wiring.prefs(context), scope) }
    // The clock moves once a minute, on the minute: the now line and "today" follow it.
    LaunchedEffect(host) {
        while (true) {
            host.tick()
            val n = LocalDateTime.now()
            delay(((60 - n.second) * 1000L - n.nanosecond / 1_000_000).coerceAtLeast(200))
        }
    }
    return host
}
