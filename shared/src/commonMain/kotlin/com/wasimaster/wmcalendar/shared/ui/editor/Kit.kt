package com.wasimaster.wmcalendar.shared.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.UndoToken
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.AppGraph
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.Prefs
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.common.Fmt
import com.wasimaster.wmcalendar.shared.ui.common.ScreenScaffold
import com.wasimaster.wmkeyboard.core.tools.Weekend
import com.wasimaster.wmsuite.platform.localeTag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlin.time.Instant

/*
 * What the editor, task, habit, countdown, insight, invitation, zone and place screens share:
 * the clock, the way a change is run and offered back, the settings turned into days, and a few
 * small pieces of layout. Internal to :shared.
 */

// ---- The clock ---------------------------------------------------------------------------

/** The zone the calendar is drawn in, as state. */
@Composable
internal fun rememberZone(): TimeZone = LocalGraph.current.zone.collectAsState().value

/** The wall clock in the calendar's zone, moving on once a minute, on the minute. */
@Composable
internal fun rememberNow(): LocalDateTime {
    val zone = rememberZone()
    var now by remember(zone) { mutableStateOf(Clock.System.now().toLocalDateTime(zone)) }
    LaunchedEffect(zone) {
        while (true) {
            val n = Clock.System.now().toLocalDateTime(zone)
            now = n
            delay(((60 - n.second) * 1000L - n.nanosecond / 1_000_000).coerceAtLeast(200L))
        }
    }
    return now
}

// ---- Changes and their Undo --------------------------------------------------------------

/** Writes the journal does not hold (habits, countdowns) go one at a time, in the order they were made. */
private val writes = Mutex()

/**
 * Runs [block], saying what went wrong instead of letting it end the app: these coroutines have
 * no handler, so a refused change (a read-only calendar, a full disk) would otherwise crash.
 */
internal suspend fun <T> AppGraph.attempt(block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    say(e.message ?: e::class.simpleName ?: "Something went wrong")
    null
}

/** Shows what [token] did with an Undo; nothing for a change that wrote no rows. */
internal fun AppGraph.offerUndo(token: UndoToken) {
    // Group 0 is the store's "nothing was changed": no Undo to offer.
    if (token.group <= 0L) return
    scope.launch {
        if (!runCatching { store.canUndo(token) }.getOrDefault(true)) return@launch
        say(token.label, token)
    }
}

/** Runs a store change and offers to take it back. */
internal fun AppGraph.change(block: suspend () -> UndoToken?) {
    scope.launch { attempt(block)?.let { offerUndo(it) } }
}

/**
 * A small write the journal does not hold, off the screen's thread and one at a time. [then]
 * gets what [block] returned; a failure is said instead.
 */
internal fun <T : Any> AppGraph.write(block: () -> T, then: suspend (T) -> Unit = {}) {
    scope.launch {
        val r = attempt { writes.withLock { withContext(IoDispatcher) { block() } } }
        if (r != null) then(r)
    }
}

/** Shows [text] with an Undo that runs [undo]; for what the journal does not hold (settings, habits, countdowns). */
internal fun AppGraph.sayUndo(text: String, undo: suspend () -> Unit) {
    scope.launch {
        snackbar.currentSnackbarData?.dismiss()
        val r = withTimeoutOrNull(prefs[S.undoSeconds] * 1000L) {
            snackbar.showSnackbar(text, actionLabel = "Undo", withDismissAction = true, duration = SnackbarDuration.Indefinite)
        }
        if (r == null) snackbar.currentSnackbarData?.dismiss()
        if (r == SnackbarResult.ActionPerformed) attempt { undo() }
    }
}

// ---- Settings turned into days -----------------------------------------------------------

/** The region of the person's language tag, "GB" from "en-GB", or null. */
internal fun regionCode(): String? =
    localeTag().split('-', '_').drop(1).firstOrNull { it.length == 2 && it.all(Char::isLetter) }?.uppercase()

/** The days off by the weekend setting: the region's when it says "locale". */
internal fun weekendOf(prefs: Prefs): Set<DayOfWeek> {
    val v = prefs[S.weekend]
    val preset = if (v == "locale") Weekend.forRegion(regionCode()) else Weekend.fromId(v)
    // The suite's type counts Sunday = 0 to Saturday = 6.
    return preset.days.map { if (it == 0) DayOfWeek.SUNDAY else DayOfWeek(it) }.toSet()
}

/** The day weeks start on, as the theme set it from the settings. */
internal fun firstDayOfWeek(): DayOfWeek = Fmt.config.weekStart

/** A minute of the day on the person's clock: 540 is "09:00" or "9:00 AM". */
internal fun clockText(minuteOfDay: Int): String {
    val m = ((minuteOfDay % 1440) + 1440) % 1440
    return Fmt.time(LocalTime(m / 60, m % 60))
}

/** "12 h", "1.5 h". */
internal fun hoursText(minutes: Long): String =
    if (minutes % 60 == 0L) "${minutes / 60} h" else (minutes / 6.0).roundToLong().let { "${it / 10}.${it % 10} h" }

/** [one] for 1, else [other]. */
internal fun plural(n: Long, one: String, other: String): String = if (n == 1L) one else other

internal fun plural(n: Int, one: String, other: String): String = plural(n.toLong(), one, other)

// ---- Date and time pickers ---------------------------------------------------------------

/** The Material date picker counts days as UTC midnights in milliseconds. */
internal fun LocalDate.toPickerMillis(): Long = atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()

internal fun pickerDate(ms: Long): LocalDate = Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.UTC).date

/** A date picker; [onPick] gets the day and the caller closes it. */
@Composable
internal fun DateDialog(initial: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val state = rememberDatePickerState(initialSelectedDateMillis = initial.toPickerMillis())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { state.selectedDateMillis?.let { onPick(pickerDate(it)) } ?: onDismiss() }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) { DatePicker(state) }
}

/**
 * A time picker. It opens on the fields, which take typing and Tab; the dial is a click away
 * for the mouse. [onPick] gets the time and the caller closes it.
 */
@Composable
internal fun TimeDialog(initial: LocalTime, onPick: (LocalTime) -> Unit, onDismiss: () -> Unit) {
    val state = rememberTimePickerState(initial.hour, initial.minute, Fmt.config.h24)
    var dial by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { onPick(LocalTime(state.hour, state.minute)) }) { Text("OK") } },
        dismissButton = {
            Row {
                TextButton(onClick = { dial = !dial }) { Text(if (dial) "Type" else "Dial") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
        text = { if (dial) TimePicker(state) else TimeInput(state) },
    )
}

// ---- Layout ------------------------------------------------------------------------------

/**
 * A screen of groups under a title bar: it scrolls, and keeps to a readable width in a wide
 * window rather than stretching rows across it.
 */
@Composable
internal fun GroupScreen(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    floating: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    ScreenScaffold(title, onBack, actions = actions, floating = floating) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 760.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 32.dp), content = content)
        }
    }
}

/** A titled block of rows on a card, with an optional note under its title. */
@Composable
internal fun Group(title: String? = null, info: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (title != null) Text(title, Modifier.padding(start = 8.dp, top = 8.dp, bottom = 6.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        if (info != null) Text(info, Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(vertical = 4.dp), content = content)
        }
    }
}

/** One row of a [Group]: a title, a line or two under it, something below, and something at the end. */
@Composable
internal fun Line(
    title: String,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    supporting: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (!subtitle.isNullOrEmpty()) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (supporting != null) Box(Modifier.padding(top = 6.dp)) { supporting() }
        }
        if (trailing != null) Box(Modifier.padding(start = 8.dp)) { trailing() }
    }
}

/** A right click (or any secondary button), for the menu a long press opens on the phone. */
internal fun Modifier.onSecondaryClick(action: () -> Unit): Modifier = composed {
    val current by rememberUpdatedState(action)
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                if (e.type == PointerEventType.Press && e.buttons.isSecondaryPressed) {
                    e.changes.forEach { it.consume() }
                    current()
                }
            }
        }
    }
}
