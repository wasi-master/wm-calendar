package com.wasimaster.wmcalendar.ui.insights

import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.heightIn
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Insights
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.calendar.longDate
import com.wasimaster.wmcalendar.ui.settings.ZonePicker
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Close
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.LocationOn
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Public
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.QueryStats
import com.wasimaster.wmsuite.settings.SettingsGroup
import com.wasimaster.wmsuite.settings.WmRow
import com.wasimaster.wmsuite.settings.WmScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toJavaDayOfWeek
import kotlinx.datetime.toJavaLocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private enum class Period(val label: Int) { WEEK(R.string.period_week), MONTH(R.string.period_month), QUARTER(R.string.period_quarter), YEAR(R.string.period_year) }

private fun rangeOf(period: Period, back: Int, today: LocalDate, firstDay: DayOfWeek): DayRange = when (period) {
    Period.WEEK -> today.previousOrSame(firstDay).minusWeeks(back.toLong()).let { DayRange(it, it.plusDays(6)) }
    Period.MONTH -> today.withDayOfMonth(1).minusMonths(back.toLong()).let { DayRange(it, it.plusMonths(1).minusDays(1)) }
    Period.QUARTER -> today.withDayOfMonth(1).withMonth(((today.monthValue - 1) / 3) * 3 + 1).minusMonths(3L * back).let { DayRange(it, it.plusMonths(3).minusDays(1)) }
    Period.YEAR -> today.withDayOfYear(1).minusYears(back.toLong()).let { DayRange(it, it.plusYears(1).minusDays(1)) }
}

private fun hours(minutes: Long): String = if (minutes % 60 == 0L) "${minutes / 60} h" else "%.1f h".format(Locale.getDefault(), minutes / 60.0)

/**
 * Where the time went: hours per calendar, per weekday and per hour of the day, for a week, a
 * month, a quarter or a year, said against the same stretch before it. Drawn from the shown
 * calendars only.
 */
@Composable
fun InsightsScreen(onBack: () -> Unit, onOpen: (Instance) -> Unit = {}) {
    val host = LocalHost.current
    val p = host.prefs
    val context = LocalContext.current
    // Saved, so turning the phone keeps the stretch being looked at.
    var period by rememberSaveable { mutableStateOf(Period.WEEK) }
    var back by rememberSaveable { mutableIntStateOf(0) }
    val range = rangeOf(period, back, host.today, Looks.firstDay(p))
    val calendars by host.store.collections.collectAsState()
    val changes = host.store.changes.collectAsState().value
    // Held with the stretch they are for: while a new stretch is read (a year takes a while),
    // the last one's numbers are not shown under its dates.
    val loaded by produceState<Pair<DayRange, Pair<Insights.Report, Insights.Report>>?>(null, range, changes, host.zone) {
        value = range to withContext(Dispatchers.IO) {
            val prev = Insights.previous(range)
            Insights.report(host.store.queryInstances(range, host.zone), range) to Insights.report(host.store.queryInstances(prev, host.zone), prev)
        }
    }
    val reports = loaded?.takeIf { it.first == range }?.second
    val fmt = remember { DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault()) }
    WmScreen(title = stringResource(R.string.insights_title), onBack = onBack, route = "insights", icon = { Icon(Icons.Outlined.QueryStats, null) }) {
        SettingsGroup(range.first.toJavaLocalDate().format(fmt) + " – " + range.last.toJavaLocalDate().format(fmt)) {
            item("period") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    for (x in Period.entries) FilterChip(period == x, { period = x; back = 0 }, { Text(stringResource(x.label)) })
                }
                Row(Modifier.padding(horizontal = 8.dp)) {
                    TextButton(onClick = { back++ }) { Text(stringResource(R.string.insights_earlier)) }
                    if (back > 0) TextButton(onClick = { back-- }) { Text(stringResource(R.string.insights_later)) }
                }
            }
            val (r, prev) = reports ?: return@SettingsGroup
            item("summary") {
                val diff = r.busyMinutes - prev.busyMinutes
                val compare = when {
                    prev.busyMinutes == 0L && r.busyMinutes == 0L -> ""
                    diff == 0L -> " " + stringResource(R.string.insights_same)
                    diff > 0 -> " " + stringResource(R.string.insights_more, hours(diff))
                    else -> " " + stringResource(R.string.insights_less, hours(-diff))
                }
                Text(
                    stringResource(R.string.insights_summary, hours(r.busyMinutes), pluralStringResource(R.plurals.insights_events, r.events, r.events)) + compare +
                        (if (r.withGuests > 0) " " + pluralStringResource(R.plurals.insights_guests, r.withGuests, r.withGuests) else "") +
                        (r.busiestDay?.let { " " + stringResource(R.string.insights_busiest, longDate(it.first), hours(it.second)) } ?: "") +
                        (if (r.tasksDone > 0) " " + pluralStringResource(R.plurals.insights_tasks, r.tasksDone, r.tasksDone) else ""),
                    Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
        val (r, _) = reports ?: return@WmScreen
        if (r.byCalendar.isNotEmpty()) SettingsGroup(stringResource(R.string.insights_by_calendar)) {
            val max = r.byCalendar.values.maxOrNull()?.coerceAtLeast(1) ?: 1
            for ((id, m) in r.byCalendar.entries.sortedByDescending { it.value }) item("cal$id") {
                val c = calendars.firstOrNull { it.id == id }
                Bar(c?.title ?: "?", m, max, Color(c?.shownColor ?: 0xFF888888.toInt()))
            }
        }
        if (r.busyMinutes > 0) SettingsGroup(stringResource(R.string.insights_by_day)) {
            item("days") {
                val order = DayOfWeek.entries.let { all -> val f = Looks.firstDay(p); all.drop(f.value - 1) + all.take(f.value - 1) }
                val max = r.byWeekday.values.maxOrNull()?.coerceAtLeast(1) ?: 1
                val bar = MaterialTheme.colorScheme.primary
                // At least this tall, and taller in large text: a fixed height cut the day letters off at twice the font size.
                Row(Modifier.fillMaxWidth().heightIn(min = 140.dp).padding(horizontal = 24.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                    for (d in order) {
                        val m = r.byWeekday[d] ?: 0
                        Column(Modifier.weight(1f).clearAndSetSemantics { contentDescription = d.toJavaDayOfWeek().getDisplayName(TextStyle.FULL, Locale.getDefault()) + ", " + hours(m) }, horizontalAlignment = Alignment.CenterHorizontally) {
                            Canvas(Modifier.width(18.dp).height(100.dp)) {
                                val h = size.height * m / max
                                drawRoundRect(bar, Offset(0f, size.height - h), Size(size.width, h), CornerRadius(6f, 6f))
                            }
                            Text(d.toJavaDayOfWeek().getDisplayName(TextStyle.NARROW, Locale.getDefault()), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            item("heat") {
                // Days down, hours across: darker where more of the hour was taken.
                val base = MaterialTheme.colorScheme.primary
                val empty = MaterialTheme.colorScheme.surfaceVariant
                val order = DayOfWeek.entries.let { all -> val f = Looks.firstDay(p); all.drop(f.value - 1) + all.take(f.value - 1) }
                val max = r.heat.flatten().maxOrNull()?.coerceAtLeast(1) ?: 1
                Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
                    Text(stringResource(R.string.insights_heat), style = MaterialTheme.typography.labelLarge)
                    // Read aloud as the fullest hour, since the grid itself cannot be.
                    val peak = r.heat.withIndex().flatMap { (d, row) -> row.withIndex().map { (h, m) -> Triple(d, h, m) } }.maxByOrNull { it.third }
                    val spoken = peak?.takeIf { it.third > 0 }?.let { (d, h, _) ->
                        stringResource(R.string.insights_heat_peak, java.time.DayOfWeek.of(d + 1).getDisplayName(TextStyle.FULL, Locale.getDefault()), com.wasimaster.wmcalendar.ui.grids.clock(h * 60, Looks.use24h(context, p)))
                    }.orEmpty()
                    Canvas(Modifier.fillMaxWidth().height(120.dp).padding(top = 8.dp).semantics { contentDescription = spoken }) {
                        val cw = size.width / 24f
                        val ch = size.height / 7f
                        order.forEachIndexed { row, d ->
                            for (h in 0 until 24) {
                                val v = r.heat[d.value - 1][h].toFloat() / max
                                drawRoundRect(if (v == 0f) empty else base.copy(alpha = 0.15f + 0.85f * v), Offset(h * cw + 1, row * ch + 1), Size(cw - 2, ch - 2), CornerRadius(3f, 3f))
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth()) {
                        for (h in listOf(0, 6, 12, 18)) Text(com.wasimaster.wmcalendar.ui.grids.clock(h * 60, Looks.use24h(context, p)), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        SeriesToLookAt(onOpen)
    }
}

/** Series that keep moving to another slot, or that the person keeps skipping. Each opens its details. */
@Composable
private fun SeriesToLookAt(onOpen: (Instance) -> Unit) {
    val host = LocalHost.current
    val p = host.prefs
    val context = LocalContext.current
    if (!p[S.driftHints] && !p[S.skipHints]) return
    val changes = host.store.changes.collectAsState().value
    val found by produceState(emptyList<Triple<Instance, com.wasimaster.wmcalendar.engine.SeriesPatterns.Drift?, Int?>>(), changes) {
        value = withContext(Dispatchers.IO) {
            val now = host.now
            val mine = host.store.senderPolicy.mine
            val soon = host.store.queryInstances(DayRange(host.today, host.today.plusDays(60)), host.zone).filter { it.recurring && !it.readOnly }.distinctBy { it.masterId }
            soon.mapNotNull { i ->
                val (m, o) = host.store.seriesNowOf(i.masterId) ?: return@mapNotNull null
                val d = if (p[S.driftHints]) com.wasimaster.wmcalendar.engine.SeriesPatterns.drift(m, o, now) else null
                val k = if (p[S.skipHints]) com.wasimaster.wmcalendar.engine.SeriesPatterns.skipped(m, o, mine, now)?.takeIf { it >= p[S.skipRun] } else null
                if (d == null && k == null) null else Triple(i, d, k)
            }
        }
    }
    SettingsGroup(stringResource(R.string.series_title)) {
        if (found.isEmpty()) item("none") { Text(stringResource(R.string.series_none), Modifier.padding(horizontal = 16.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        for ((i, d, k) in found) item("series${i.masterId}") {
            val use24 = Looks.use24h(context, p)
            val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
            val why = listOfNotNull(
                d?.let { stringResource(R.string.drift_line, it.day.toJavaDayOfWeek().getDisplayName(TextStyle.FULL, locale), com.wasimaster.wmcalendar.ui.grids.clock(it.time.hour * 60 + it.time.minute, use24), it.moved, it.of) },
                k?.let { stringResource(R.string.skip_line, it) },
            ).joinToString("\n")
            // The next meeting opens in the calendar; its details hold the change to make.
            WmRow(title = i.title.ifBlank { stringResource(R.string.no_title) }, subtitle = why, onClick = { onOpen(i) })
        }
    }
}

@Composable
private fun Bar(label: String, minutes: Long, max: Long, color: Color) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp)) {
        Row {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(hours(minutes), style = MaterialTheme.typography.labelLarge)
        }
        val track = MaterialTheme.colorScheme.surfaceVariant
        Canvas(Modifier.fillMaxWidth().height(10.dp).padding(top = 4.dp)) {
            drawRoundRect(track, cornerRadius = CornerRadius(size.height / 2))
            drawRoundRect(color, size = Size(size.width * minutes / max, size.height), cornerRadius = CornerRadius(size.height / 2))
        }
    }
}

/**
 * Time zones side by side for one day: an hour picked in one shows what it is everywhere else,
 * with each zone's working hours lit. For finding a time that suits people in other places.
 */
@Composable
fun ZonesScreen(onBack: () -> Unit, onNew: (LocalDateTime) -> Unit) {
    val host = LocalHost.current
    val p = host.prefs
    val context = LocalContext.current
    val home = host.zone
    val zones = listOf(home) + p[S.zonesList].lines().map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { runCatching { TimeZone.of(it) }.getOrNull() }.filter { it != home }
        // One row a zone: the list's keys are zone ids, and a line written twice (" Asia/Dhaka") would repeat one and throw.
        .distinct()
    var day by rememberSaveable(stateSaver = com.wasimaster.wmcalendar.ui.common.LocalDateSaver) { mutableStateOf(host.today) }
    var hour by rememberSaveable { mutableIntStateOf(host.now.hour) }
    var picking by remember { mutableStateOf(false) }
    val use24 = Looks.use24h(context, p)
    val work = p[S.workStart] / 60 until (p[S.workEnd] + 59) / 60
    WmScreen(title = stringResource(R.string.zones_title), onBack = onBack, route = "zones", icon = { Icon(Icons.Outlined.Public, null) }) {
        SettingsGroup(longDate(day), info = stringResource(R.string.zones_info)) {
            item("day") {
                Row(Modifier.padding(horizontal = 8.dp)) {
                    TextButton(onClick = { day = day.minusDays(1) }) { Text(stringResource(R.string.zones_day_before)) }
                    TextButton(onClick = { day = day.plusDays(1) }) { Text(stringResource(R.string.zones_day_after)) }
                }
            }
            for (z in zones) item(z.id) {
                val at = day.atTime(hour, 0).atZone(home).withZoneSameInstant(z)
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(z.id.substringAfterLast('/').replace('_', ' '), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        Text(com.wasimaster.wmcalendar.ui.grids.clock(at.hour * 60 + at.minute, use24) + (if (at.toLocalDate() != day) " (" + at.toLocalDate().dayOfWeek.toJavaDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.getDefault()) + ")" else ""), style = MaterialTheme.typography.labelLarge)
                        if (z != home) IconButton(onClick = {
                            val before = p[S.zonesList]
                            p[S.zonesList] = before.lines().filter { it.trim() != z.id }.joinToString("\n")
                            host.sayUndo(context.getString(R.string.zones_removed, z.id)) { p[S.zonesList] = before }
                        }) { Icon(Icons.Outlined.Close, stringResource(R.string.delete)) }
                    }
                    // One cell per home hour, showing that hour's time in this zone.
                    val lit = MaterialTheme.colorScheme.primaryContainer
                    val dark = MaterialTheme.colorScheme.surfaceVariant
                    val pick = MaterialTheme.colorScheme.primary
                    // An hour bar is a slider to TalkBack: it reads the hour picked, and swipes up or down move it.
                    val hourLabel = stringResource(R.string.zones_hour, z.id.substringAfterLast('/').replace('_', ' '))
                    val hourNow = com.wasimaster.wmcalendar.ui.grids.clock(at.hour * 60 + at.minute, use24)
                    Canvas(Modifier.fillMaxWidth().height(28.dp).pointerInput(Unit) {
                        detectTapGestures { o -> hour = (o.x / (size.width / 24f)).toInt().coerceIn(0, 23) }
                    }.semantics {
                        contentDescription = hourLabel
                        stateDescription = hourNow
                        progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(hour.toFloat(), 0f..23f, 22)
                        setProgress { v -> hour = kotlin.math.round(v).toInt().coerceIn(0, 23); true }
                    }) {
                        val cw = size.width / 24f
                        for (h in 0 until 24) {
                            val local = day.atTime(h, 0).atZone(home).withZoneSameInstant(z)
                            val working = local.hour in work && local.dayOfWeek.value <= 5
                            drawRoundRect(if (working) lit else dark, Offset(h * cw + 1, 0f), Size(cw - 2, size.height), CornerRadius(4f, 4f))
                        }
                        drawRoundRect(pick, Offset(hour * cw, 0f), Size(cw, size.height), CornerRadius(4f, 4f), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 4f))
                    }
                }
            }
            item("actions") {
                Row(Modifier.padding(8.dp)) {
                    TextButton(onClick = { picking = true }) { Text(stringResource(R.string.zones_add)) }
                    TextButton(onClick = { onNew(day.atTime(hour, 0)) }) { Text(stringResource(R.string.zones_new_event, com.wasimaster.wmcalendar.ui.grids.clock(hour * 60, use24))) }
                }
            }
        }
    }
    if (picking) ZonePicker(stringResource(R.string.zones_add), withNone = false, onPick = { z ->
        if (z != null) p[S.zonesList] = (p[S.zonesList].lines().filter { it.isNotBlank() } + z).distinct().joinToString("\n")
        picking = false
    }, onDismiss = { picking = false })
}

/**
 * The places events are at, most visited first, each opening in the phone's map app. A map
 * of its own would mean shipping a map library and a tile service; the map app already has both.
 */
@Composable
fun PlacesScreen(onBack: () -> Unit, onOpen: (Instance) -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val changes = host.store.changes.collectAsState().value
    val places by produceState(emptyList<Pair<String, List<Instance>>>(), changes) {
        value = withContext(Dispatchers.IO) {
            host.store.queryInstances(DayRange(host.today.minusDays(90), host.today.plusDays(180)), host.zone)
                .filter { it.location.isNotBlank() }
                .groupBy { it.location.trim() }
                .entries.sortedByDescending { it.value.size }
                .map { it.key to it.value }
        }
    }
    val fmt = remember { DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()) }
    WmScreen(title = stringResource(R.string.places_title), onBack = onBack, route = "places", icon = { Icon(Icons.Outlined.LocationOn, null) }) {
        SettingsGroup(info = stringResource(R.string.places_info)) {
            if (places.isEmpty()) item { WmRow(title = stringResource(R.string.places_none)) }
            for ((place, list) in places) item(place) {
                val next = list.firstOrNull { it.startDay >= host.today }
                WmRow(
                    title = place,
                    subtitle = pluralStringResource(R.plurals.places_events, list.size, list.size) + (next?.let { "\n" + stringResource(R.string.places_next, it.title, it.startDay.toJavaLocalDate().format(fmt)) } ?: ""),
                    onClick = {
                        val geo = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(place)))
                        runCatching { context.startActivity(geo) }.onFailure { host.say(context.getString(R.string.places_no_maps)) }
                    },
                    trailing = { next?.let { n -> TextButton(onClick = { onOpen(n) }) { Text(stringResource(R.string.menu_open)) } } },
                )
            }
        }
    }
}
