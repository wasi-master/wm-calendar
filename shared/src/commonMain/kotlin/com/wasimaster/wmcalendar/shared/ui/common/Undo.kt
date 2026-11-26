package com.wasimaster.wmcalendar.shared.ui.common

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import com.wasimaster.wmcalendar.engine.UndoToken
import com.wasimaster.wmcalendar.shared.AppGraph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/*
 * The ways a screen offers a change back, over [AppGraph.say]: every change the store makes can
 * be undone, and these say so in the one snackbar above whichever screen is open.
 */

/** Says what was done, with Undo; nothing when the change wrote no rows (there is nothing to take back). */
fun AppGraph.offerUndo(token: UndoToken) {
    // Group 0 is the store's "nothing was changed" (an event gone by the time it was edited).
    if (token.group <= 0L) return
    scope.launch {
        // If the store cannot say, the Undo is offered as before.
        if (!runCatching { store.canUndo(token) }.getOrDefault(true)) return@launch
        snackbar.currentSnackbarData?.dismiss()
        say(token.label, token)
    }
}

/** Says [text], with no button. */
fun AppGraph.sayOnly(text: String) {
    scope.launch {
        snackbar.currentSnackbarData?.dismiss()
        snackbar.showSnackbar(text, withDismissAction = true, duration = SnackbarDuration.Short)
    }
}

/** The words for a failure: its message, or its kind when it has none. */
fun Throwable.words(): String = message ?: this::class.simpleName ?: "Something went wrong"

/**
 * Runs a store call from a button, saying what went wrong instead of letting it end the app:
 * these coroutines have no handler, so a refused change (a read-only calendar, a full disk) would crash.
 */
suspend fun <T> AppGraph.attempt(block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    sayOnly(e.words())
    null
}

/** Runs a change and offers to take it back. */
fun AppGraph.change(block: suspend () -> UndoToken) {
    scope.launch { attempt(block)?.let { offerUndo(it) } }
}

/** Shows [text] with a button that runs [run]; what it did can then be undone. */
fun AppGraph.offer(text: String, action: String, seconds: Int = 8, run: suspend () -> UndoToken?) {
    scope.launch {
        snackbar.currentSnackbarData?.dismiss()
        val result = withTimeoutOrNull(seconds * 1000L) {
            snackbar.showSnackbar(text, action, withDismissAction = true, duration = SnackbarDuration.Indefinite)
        }
        if (result == null) snackbar.currentSnackbarData?.dismiss()
        if (result == SnackbarResult.ActionPerformed) attempt { run() }?.let { offerUndo(it) }
    }
}

/** Shows [text] with an Undo that runs [undo]; for what the journal does not hold (settings, habits). */
fun AppGraph.sayUndo(text: String, seconds: Int = 8, undo: () -> Unit) {
    scope.launch {
        snackbar.currentSnackbarData?.dismiss()
        val result = withTimeoutOrNull(seconds * 1000L) {
            snackbar.showSnackbar(text, "Undo", withDismissAction = true, duration = SnackbarDuration.Indefinite)
        }
        if (result == null) snackbar.currentSnackbarData?.dismiss()
        if (result == SnackbarResult.ActionPerformed) undo()
    }
}
