package com.wasimaster.wmcalendar.ui.countdowns

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.Countdown
import com.wasimaster.wmcalendar.engine.Countdowns
import com.wasimaster.wmcalendar.engine.Remaining
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.common.CALENDAR_COLORS
import com.wasimaster.wmcalendar.ui.common.ColorPicker
import com.wasimaster.wmcalendar.ui.common.orNull
import com.wasimaster.wmkeyboard.core.icons.symbols.automirrored.outlined.ArrowBack
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Add
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toJavaLocalDateTime
import kotlinx.datetime.toJavaLocalTime
import kotlin.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The big number of a countdown and its unit, by the unit setting. */
@Composable
fun remainingText(r: Remaining, allDay: Boolean, unit: String): Pair<String, String> {
    if (!allDay && r.days == 0L) return (if (r.hours > 0) "${r.hours} h ${r.minutes}" else "${r.minutes}") to stringResource(if (r.hours > 0) R.string.cd_min_short else R.string.cd_minutes)
    if (r.days == 0L) return "0" to stringResource(R.string.cd_today)
    val weeks = unit == "weeks" || (unit == "auto" && r.days >= 70)
    return if (weeks) {
        val w = r.days / 7; val d = r.days % 7
        (if (d == 0L) "$w" else "$w·$d") to (if (d == 0L) pluralStringResource(R.plurals.cd_weeks, w.toInt(), w.toInt()) else stringResource(R.string.cd_weeks_days))
    } else "${r.days}" to pluralStringResource(R.plurals.cd_days, r.days.toInt(), r.days.toInt())
}

/** At most four characters of a countdown's icon, never ending in half of an emoji's surrogate pair; blank is none. */
internal fun iconText(typed: String): String? =
    typed.take(4).let { if (it.isNotEmpty() && it.last().isHighSurrogate()) it.dropLast(1) else it }.ifBlank { null }

/** A countdown field by field, so an open dialog and what was typed in it survive a rotation or the app being killed. */
internal val CountdownSaver = listSaver<Countdown, Any?>(
    save = { listOf(it.id, it.title, it.target.toString(), it.allDay, it.color, it.icon, it.yearly, it.itemUid, it.order, it.showOnWidget) },
    // A shape this build does not know (saved by another version) is dropped rather than crashing.
    restore = {
        runCatching {
            Countdown(
                it[0] as Long, it[1] as String, LocalDateTime.parse(it[2] as String), it[3] as Boolean, it[4] as Int,
                it[5] as String?, it[6] as Boolean, it[7] as String?, it[8] as Int, it[9] as Boolean,
            )
        }.getOrNull()
    },
)

/** Countdowns to dates: trips, deadlines, birthdays that come round every year. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CountdownsScreen(onBack: () -> Unit) {
    val host = LocalHost.current
    val all by host.store.countdowns.all.collectAsState()
    var editing by rememberSaveable(stateSaver = CountdownSaver.orNull()) { mutableStateOf<Countdown?>(null) }
    val now = host.now
    val unit = host.prefs[S.countdownUnit]
    val showPast = host.prefs[S.countdownPast]
    val list = all.map { it to Countdowns.remaining(it, now, host.zone) }.filter { showPast || !it.second.past }
        .sortedWith(compareBy({ it.second.past }, { if (it.second.past) -Countdowns.next(it.first, now).toLocalDate().toEpochDay() else Countdowns.next(it.first, now).toLocalDate().toEpochDay() }))
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.countdowns_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) } },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { editing = Countdown(title = "", target = host.today.plusDays(30).atStartOfDay(), color = CALENDAR_COLORS[all.size % CALENDAR_COLORS.size].first.toInt()) },
                icon = { Icon(Icons.Outlined.Add, null) }, text = { Text(stringResource(R.string.countdown_new)) },
            )
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (list.isEmpty()) Text(stringResource(R.string.countdowns_empty), Modifier.align(Alignment.Center).padding(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(list, key = { it.first.id }) { (c, r) ->
                    val (big, small) = remainingText(r, c.allDay, unit)
                    Surface(Modifier.animateItem().fillMaxWidth().clip(MaterialTheme.shapes.large).clickable { editing = c }, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(6.dp).height(56.dp).clip(CircleShape).background(Color(c.color)))
                            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                                Text(listOfNotNull(c.icon, c.title).joinToString(" "), style = MaterialTheme.typography.titleMedium)
                                val t = Countdowns.next(c, now)
                                Text(
                                    t.toJavaLocalDateTime().format(DateTimeFormatter.ofPattern(if (c.allDay) "EEEE d MMMM yyyy" else "EEEE d MMMM yyyy, " + (if (Looks.use24h(host.context, host.prefs)) "HH:mm" else "h:mm a"), Locale.getDefault())),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(big, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, color = if (r.past) MaterialTheme.colorScheme.onSurfaceVariant else Color(c.color))
                                Text(if (r.past) stringResource(R.string.cd_ago, small) else small, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
    editing?.let { CountdownDialog(it) { editing = null } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CountdownDialog(start: Countdown, onDismiss: () -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    var c by rememberSaveable(stateSaver = CountdownSaver) { mutableStateOf(start) }
    var pickDate by rememberSaveable { mutableStateOf(false) }
    var pickTime by rememberSaveable { mutableStateOf(false) }
    // Save and Delete act once: a second tap before the dialog closes would add the countdown twice.
    var done by remember { mutableStateOf(false) }
    val use24 = Looks.use24h(context, host.prefs)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (start.id == 0L) R.string.countdown_new else R.string.countdown_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(c.icon.orEmpty(), { c = c.copy(icon = iconText(it)) }, Modifier.width(72.dp), singleLine = true, label = { Text(stringResource(R.string.habit_icon)) })
                    OutlinedTextField(c.title, { c = c.copy(title = it) }, Modifier.weight(1f).padding(start = 8.dp), singleLine = true, label = { Text(stringResource(R.string.countdown_name)) })
                }
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(true, { pickDate = true }, { Text(c.target.toLocalDate().toJavaLocalDate().format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault()))) })
                    FilterChip(!c.allDay, { pickTime = true }, { Text(if (c.allDay) stringResource(R.string.add_time) else c.target.toLocalTime().toJavaLocalTime().format(DateTimeFormatter.ofPattern(if (use24) "HH:mm" else "h:mm a", Locale.getDefault()))) })
                    if (!c.allDay) TextButton(onClick = { c = c.copy(allDay = true, target = c.target.toLocalDate().atStartOfDay()) }) { Text(stringResource(R.string.all_day)) }
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.countdown_yearly))
                        Text(stringResource(R.string.countdown_yearly_sum), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(c.yearly, { c = c.copy(yearly = it) })
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.countdown_widget), Modifier.weight(1f))
                    Switch(c.showOnWidget, { c = c.copy(showOnWidget = it) })
                }
                Text(stringResource(R.string.color), Modifier.padding(top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge)
                ColorPicker(c.color, { c = c.copy(color = it) })
                if (start.id != 0L) TextButton(onClick = {
                    if (done) return@TextButton
                    done = true
                    val store = host.store.countdowns
                    host.write({ store.delete(start.id) }) { undo ->
                        com.wasimaster.wmcalendar.widgets.WidgetClock.refresh(context)
                        host.sayUndo(context.getString(R.string.countdown_deleted, start.title)) {
                            host.write({ undo() }) { com.wasimaster.wmcalendar.widgets.WidgetClock.refresh(context) }
                        }
                    }
                    onDismiss()
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = c.title.isNotBlank() && !done, onClick = {
                if (done) return@TextButton
                done = true
                val next = c.copy(title = c.title.trim())
                val store = host.store.countdowns
                host.write({ store.save(next) }) { com.wasimaster.wmcalendar.widgets.WidgetClock.refresh(context) }
                onDismiss()
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
    if (pickDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = c.target.toLocalDate().atStartOfDay().atZone(TimeZone.UTC).toInstant().toEpochMilli())
        DatePickerDialog(onDismissRequest = { pickDate = false }, confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { c = c.copy(target = Instant.ofEpochMilli(it).atZone(TimeZone.UTC).toLocalDate().atTime(c.target.toLocalTime())) }
                pickDate = false
            }) { Text(stringResource(android.R.string.ok)) }
        }) { DatePicker(state) }
    }
    if (pickTime) {
        val state = rememberTimePickerState(c.target.hour.takeIf { !c.allDay } ?: 9, c.target.minute, use24)
        AlertDialog(
            onDismissRequest = { pickTime = false },
            confirmButton = { TextButton(onClick = { c = c.copy(allDay = false, target = c.target.toLocalDate().atTime(LocalTime.of(state.hour, state.minute))); pickTime = false }) { Text(stringResource(android.R.string.ok)) } },
            text = { TimePicker(state) },
        )
    }
}
