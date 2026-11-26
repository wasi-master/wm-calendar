package com.wasimaster.wmcalendar.shared.ui.insights

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Insights
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.SeriesPatterns
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.LocalNavigator
import com.wasimaster.wmcalendar.shared.Pending
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.common.Fmt
import com.wasimaster.wmcalendar.shared.ui.editor.Group
import com.wasimaster.wmcalendar.shared.ui.editor.GroupScreen
import com.wasimaster.wmcalendar.shared.ui.editor.Line
import com.wasimaster.wmcalendar.shared.ui.editor.clockText
import com.wasimaster.wmcalendar.shared.ui.editor.firstDayOfWeek
import com.wasimaster.wmcalendar.shared.ui.editor.hoursText
import com.wasimaster.wmcalendar.shared.ui.editor.mediumDate
import com.wasimaster.wmcalendar.shared.ui.editor.plural
import com.wasimaster.wmcalendar.shared.ui.editor.rememberNow
import com.wasimaster.wmcalendar.shared.ui.editor.rememberZone
import com.wasimaster.wmsuite.platform.dayName
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.minusMonths
import com.wasimaster.wmsuite.time.minusWeeks
import com.wasimaster.wmsuite.time.minusYears
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.plusMonths
import com.wasimaster.wmsuite.time.plusYears
import com.wasimaster.wmsuite.time.previousOrSame
import com.wasimaster.wmsuite.time.withDayOfMonth
import com.wasimaster.wmsuite.time.withDayOfYear
import com.wasimaster.wmsuite.time.withMonth
import kotlinx.coroutines.withContext
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.number

private enum class Period(val label: String) { WEEK("Week"), MONTH("Month"), QUARTER("Quarter"), YEAR("Year") }

private fun rangeOf(period: Period, back: Int, today: LocalDate, firstDay: DayOfWeek): DayRange = when (period) {
    Period.WEEK -> today.previousOrSame(firstDay).minusWeeks(back).let { DayRange(it, it.plusDays(6)) }
    Period.MONTH -> today.withDayOfMonth(1).minusMonths(back).let { DayRange(it, it.plusMonths(1).minusDays(1)) }
    Period.QUARTER -> today.withDayOfMonth(1).withMonth(((today.month.number - 1) / 3) * 3 + 1).minusMonths(3 * back).let { DayRange(it, it.plusMonths(3).minusDays(1)) }
    Period.YEAR -> today.withDayOfYear(1).minusYears(back).let { DayRange(it, it.plusYears(1).minusDays(1)) }
}

/** The seven days in the order the week starts on. */
private fun weekOrder(first: DayOfWeek): List<DayOfWeek> = (0 until 7).map { DayOfWeek((first.isoDayNumber - 1 + it) % 7 + 1) }

/** Opens [i] in the calendar: back to it, with the occurrence asked for. */
internal fun openInCalendar(i: Instance, home: () -> Unit) {
    Pending.open.value = i.itemId to i.key.occurrence
    home()
}

/**
 * Where the time went: hours per calendar, per weekday and per hour of the day, for a week, a
 * month, a quarter or a year, said against the same stretch before it. Drawn from the shown
 * calendars only.
 */
@Composable
fun InsightsScreen(onBack: () -> Unit) {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val zone = rememberZone()
    val today = rememberNow().date
    var period by remember { mutableStateOf(Period.WEEK) }
    var back by remember { mutableIntStateOf(0) }
    val first = firstDayOfWeek()
    val range = rangeOf(period, back, today, first)
    val calendars by graph.store.collections.collectAsState()
    val changes by graph.store.changes.collectAsState()
    // Held with the stretch they are for: while a new stretch is read (a year takes a while),
    // the last one's numbers are not shown under its dates.
    val loaded by produceState<Pair<DayRange, Pair<Insights.Report, Insights.Report>>?>(null, range, changes, zone) {
        value = range to withContext(IoDispatcher) {
            val prev = Insights.previous(range)
            Insights.report(graph.store.queryInstances(range, zone), range) to Insights.report(graph.store.queryInstances(prev, zone), prev)
        }
    }
    val reports = loaded?.takeIf { it.first == range }?.second
    GroupScreen(title = "Insights", onBack = onBack) {
        Group(mediumDate(range.first) + " – " + mediumDate(range.last)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                for (x in Period.entries) FilterChip(period == x, { period = x; back = 0 }, { Text(x.label) })
            }
            Row(Modifier.padding(horizontal = 8.dp)) {
                TextButton(onClick = { back++ }) { Text("Earlier") }
                if (back > 0) TextButton(onClick = { back-- }) { Text("Later") }
            }
            if (reports != null) {
                val (r, prev) = reports
                val diff = r.busyMinutes - prev.busyMinutes
                val compare = when {
                    prev.busyMinutes == 0L && r.busyMinutes == 0L -> ""
                    diff == 0L -> " The same as the time before."
                    diff > 0 -> " ${hoursText(diff)} more than the time before."
                    else -> " ${hoursText(-diff)} less than the time before."
                }
                Text(
                    "${hoursText(r.busyMinutes)} of ${r.events} ${plural(r.events, "event", "events")}." + compare +
                        (if (r.withGuests > 0) " ${r.withGuests} had guests." else "") +
                        (r.busiestDay?.let { " The fullest day was ${Fmt.dayLong(it.first)}, with ${hoursText(it.second)}." } ?: "") +
                        (if (r.tasksDone > 0) " ${r.tasksDone} ${plural(r.tasksDone, "task", "tasks")} done." else ""),
                    Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
        val r = reports?.first ?: return@GroupScreen
        if (r.byCalendar.isNotEmpty()) Group("By calendar") {
            val max = r.byCalendar.values.maxOrNull()?.coerceAtLeast(1L) ?: 1L
            for ((id, m) in r.byCalendar.entries.sortedByDescending { it.value }) {
                val c = calendars.firstOrNull { it.id == id }
                Bar(c?.title ?: "?", m, max, Color(c?.shownColor ?: 0xFF888888.toInt()))
            }
        }
        if (r.busyMinutes > 0) Group("By day") {
            val order = weekOrder(first)
            val max = r.byWeekday.values.maxOrNull()?.coerceAtLeast(1L) ?: 1L
            val bar = MaterialTheme.colorScheme.primary
            // At least this tall, and taller in large text.
            Row(Modifier.fillMaxWidth().heightIn(min = 140.dp).padding(horizontal = 24.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                for (d in order) {
                    val m = r.byWeekday[d] ?: 0L
                    Column(Modifier.weight(1f).clearAndSetSemantics { contentDescription = dayName(d) + ", " + hoursText(m) }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Canvas(Modifier.width(18.dp).height(100.dp)) {
                            val h = size.height * m / max
                            drawRoundRect(bar, Offset(0f, size.height - h), Size(size.width, h), CornerRadius(6f, 6f))
                        }
                        Text(dayName(d, short = true), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            // Days down, hours across: darker where more of the hour was taken.
            val base = MaterialTheme.colorScheme.primary
            val empty = MaterialTheme.colorScheme.surfaceVariant
            val heatMax = r.heat.flatten().maxOrNull()?.coerceAtLeast(1L) ?: 1L
            Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
                Text("Hours of the day", style = MaterialTheme.typography.labelLarge)
                // Read aloud as the fullest hour, since the grid itself cannot be.
                val peak = r.heat.withIndex().flatMap { (d, row) -> row.withIndex().map { (h, m) -> Triple(d, h, m) } }.maxByOrNull { it.third }
                val spoken = peak?.takeIf { it.third > 0 }?.let { (d, h, _) -> "Fullest hour: ${dayName(DayOfWeek(d + 1))} at ${clockText(h * 60)}" }.orEmpty()
                Canvas(Modifier.fillMaxWidth().height(120.dp).padding(top = 8.dp).semantics { contentDescription = spoken }) {
                    val cw = size.width / 24f
                    val ch = size.height / 7f
                    order.forEachIndexed { row, d ->
                        for (h in 0 until 24) {
                            val v = r.heat[d.isoDayNumber - 1][h].toFloat() / heatMax
                            drawRoundRect(if (v == 0f) empty else base.copy(alpha = 0.15f + 0.85f * v), Offset(h * cw + 1, row * ch + 1), Size(cw - 2, ch - 2), CornerRadius(3f, 3f))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth()) {
                    for (h in listOf(0, 6, 12, 18)) Text(clockText(h * 60), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        SeriesToLookAt(onOpen = { openInCalendar(it) { nav.home() } })
    }
}

/** Series that keep moving to another slot, or that the person keeps skipping. Each opens in the calendar. */
@Composable
private fun SeriesToLookAt(onOpen: (Instance) -> Unit) {
    val graph = LocalGraph.current
    val p = graph.prefs
    val zone = rememberZone()
    val now = rememberNow()
    if (!p[S.driftHints] && !p[S.skipHints]) return
    val changes by graph.store.changes.collectAsState()
    val found by produceState(emptyList<Triple<Instance, SeriesPatterns.Drift?, Int?>>(), changes, zone) {
        value = withContext(IoDispatcher) {
            val mine = graph.store.senderPolicy.mine
            val soon = graph.store.queryInstances(DayRange(now.date, now.date.plusDays(60)), zone).filter { it.recurring && !it.readOnly }.distinctBy { it.masterId }
            soon.mapNotNull { i ->
                val (m, o) = graph.store.seriesNowOf(i.masterId) ?: return@mapNotNull null
                val d = if (p[S.driftHints]) SeriesPatterns.drift(m, o, now) else null
                val k = if (p[S.skipHints]) SeriesPatterns.skipped(m, o, mine, now)?.takeIf { it >= p[S.skipRun] } else null
                if (d == null && k == null) null else Triple(i, d, k)
            }
        }
    }
    Group("Repeating events to look at") {
        if (found.isEmpty()) Text("Nothing to look at: no series keeps moving or goes unanswered.", Modifier.padding(horizontal = 16.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for ((i, d, k) in found) {
            val why = listOfNotNull(
                d?.let { "Moved to ${dayName(it.day)} ${clockText(it.time.hour * 60 + it.time.minute)} in ${it.moved} of the last ${it.of} weeks" },
                k?.let { "You declined or did not answer the last $it" },
            ).joinToString("\n")
            // The next meeting opens in the calendar; its details hold the change to make.
            Line(title = i.title.ifBlank { "(No title)" }, subtitle = why, onClick = { onOpen(i) })
        }
    }
}

@Composable
private fun Bar(label: String, minutes: Long, max: Long, color: Color) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp)) {
        Row {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(hoursText(minutes), style = MaterialTheme.typography.labelLarge)
        }
        val track = MaterialTheme.colorScheme.surfaceVariant
        Canvas(Modifier.fillMaxWidth().height(10.dp).padding(top = 4.dp)) {
            drawRoundRect(track, cornerRadius = CornerRadius(size.height / 2))
            drawRoundRect(color, size = Size(size.width * minutes / max, size.height), cornerRadius = CornerRadius(size.height / 2))
        }
    }
}
