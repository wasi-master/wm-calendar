package com.wasimaster.wmcalendar.shared.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.wasimaster.wmcalendar.shared.AppGraph
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

/**
 * The time every screen shows by: now, to the minute, and the zone the calendar is drawn in.
 * Both are Compose state, so the now line, "today" and every list keyed by the zone follow them.
 * Made once by [com.wasimaster.wmcalendar.shared.App] and handed down through [LocalClock].
 */
@Stable
class AppClock(zone: TimeZone) {
    var zone by mutableStateOf(zone)
        internal set

    var now by mutableStateOf(Clock.System.now().toLocalDateTime(zone))
        private set

    val today: LocalDate get() = now.date

    /** Reads the clock again: on the minute, and whenever the zone changes. */
    fun tick() {
        now = Clock.System.now().toLocalDateTime(zone)
    }
}

val LocalClock = staticCompositionLocalOf<AppClock> { error("No AppClock") }

/**
 * The app's clock, moving once a minute on the minute, in the zone [AppGraph.zone] holds (the
 * machine's, or the one pinned in settings).
 */
@Composable
fun rememberAppClock(graph: AppGraph): AppClock {
    val clock = remember(graph) { AppClock(graph.zone.value) }
    LaunchedEffect(clock) {
        launch {
            graph.zone.collect {
                clock.zone = it
                clock.tick()
            }
        }
        while (true) {
            clock.tick()
            val n = Clock.System.now().toLocalDateTime(clock.zone)
            delay(((60 - n.second) * 1000L - n.nanosecond / 1_000_000).coerceAtLeast(200))
        }
    }
    return clock
}
