package com.wasimaster.wmcalendar.shared.ui.calendar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.UndoToken
import com.wasimaster.wmcalendar.shared.AppCommand
import com.wasimaster.wmcalendar.shared.AppGraph
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.LocalPrefs
import com.wasimaster.wmcalendar.shared.Prefs
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.common.AppClock
import com.wasimaster.wmcalendar.shared.ui.common.LocalClock
import com.wasimaster.wmcalendar.shared.ui.common.change
import com.wasimaster.wmcalendar.shared.ui.common.offer
import com.wasimaster.wmcalendar.shared.ui.common.offerUndo
import com.wasimaster.wmcalendar.shared.ui.common.sayOnly
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone

/**
 * What the calendar's views share, in the words the phone's views were written in: the store,
 * the settings, the clock and the one place an undo is offered. A thin view of [AppGraph] and
 * [AppClock]; every value it reads is Compose state, so a view reading `host.today` redraws at midnight.
 */
@Stable
internal class Cal(val graph: AppGraph, val prefs: Prefs, private val clock: AppClock) {
    val store: CalendarStore get() = graph.store
    val scope: CoroutineScope get() = graph.scope
    val now: LocalDateTime get() = clock.now
    val today: LocalDate get() = clock.today
    val zone: TimeZone get() = clock.zone

    fun say(text: String) = graph.sayOnly(text)
    fun offerUndo(token: UndoToken) = graph.offerUndo(token)
    fun change(block: suspend () -> UndoToken) = graph.change(block)
    fun offer(text: String, action: String, run: suspend () -> UndoToken?) = graph.offer(text, action, prefs[S.undoSeconds], run)
}

@Composable
internal fun rememberCal(): Cal {
    val graph = LocalGraph.current
    val prefs = LocalPrefs.current
    val clock = LocalClock.current
    return remember(graph, prefs, clock) { Cal(graph, prefs, clock) }
}

/**
 * How the rest of the app reaches the calendar screen without holding it: commands from menus
 * and shortcuts wait in [commands] until the calendar is there to take them, and [open] names an
 * occurrence whose details it should show (a search result, a pressed reminder).
 */
object CalendarBus {
    val commands = Channel<AppCommand>(capacity = 16)
    val open = MutableStateFlow<Instance?>(null)
}
