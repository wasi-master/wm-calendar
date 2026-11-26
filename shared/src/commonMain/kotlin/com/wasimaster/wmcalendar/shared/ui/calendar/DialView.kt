package com.wasimaster.wmcalendar.shared.ui.calendar

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.shared.Looks
import com.wasimaster.wmcalendar.shared.ui.common.wheelSteps
import com.wasimaster.wmcalendar.shared.ui.grids.chipTitle
import com.wasimaster.wmcalendar.shared.ui.grids.clock
import com.wasimaster.wmcalendar.shared.ui.grids.rememberLastingMeasurer
import com.wasimaster.wmcalendar.shared.ui.grids.two
import com.wasimaster.wmcalendar.shared.ui.kit.LocalCalendarColors
import com.wasimaster.wmcalendar.shared.ui.kit.LocalMotion
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ChevronLeft
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ChevronRight
import com.wasimaster.wmsuite.time.atStartOfDay
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.minutesBetween
import com.wasimaster.wmsuite.time.plusDays
import kotlinx.datetime.LocalDate
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** A day's timed events on one ring, as arcs on a 24-hour clock face; a ring per overlap. */
private data class Arc(val i: Instance, val from: Float, val to: Float, val lane: Int)

private fun arcsOf(list: List<Instance>, day: LocalDate): List<Arc> {
    val start = day.atStartOfDay()
    val end = day.plusDays(1).atStartOfDay()
    val timed = list.filter { !it.allDay && it.endLocal > start && it.startLocal < end }.sortedBy { it.startLocal }
    val laneEnds = ArrayList<Float>()
    return timed.map { i ->
        val a = start.minutesBetween(maxOf(i.startLocal, start)) / 1440f
        val b = (start.minutesBetween(minOf(i.endLocal, end)) / 1440f).coerceAtLeast(a + 1f / 288)
        val lane = laneEnds.indexOfFirst { it <= a }.let { if (it < 0) { laneEnds += 0f; laneEnds.size - 1 } else it }
        laneEnds[lane] = b
        Arc(i, a, b, lane.coerceAtMost(3))
    }
}

/** One day as a 24-hour dial, its events as arcs round it, and the same events listed under it. */
@Composable
internal fun DialView(day: LocalDate, onDay: (LocalDate) -> Unit, onOpen: (Instance) -> Unit) {
    val host = rememberCal()
    val motion = LocalMotion.current
    val cal = LocalCalendarColors.current
    val range = remember(day) { DayRange.of(day) }
    val past = LocalPast.current
    val list by remember(range, host.zone, past) { instancesOf(host, range, past) }.collectAsState(initial = emptyList())
    val arcs = remember(list, day) { arcsOf(list, day) }
    val allDay = list.filter { it.allDay }
    val use24 = Looks.use24h(host.prefs)
    val measurer = rememberLastingMeasurer("dial", 64)
    val onSurface = MaterialTheme.colorScheme.onSurfaceVariant
    val track = MaterialTheme.colorScheme.surfaceContainerHigh
    val nowFrac = if (day == host.today) (host.now.hour * 60 + host.now.minute) / 1440f else -1f
    val grow by animateFloatAsState(1f, motion.glide(), label = "dial")
    val described = "${longDate(day)} on a 24-hour dial, ${arcs.size} timed events"
    // Right to left, the day before is on the right: its arrow points right and a swipe leftward reaches it.
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .pointerInput(day, rtl) {
                var dx = 0f
                detectHorizontalDragGestures(onDragEnd = {
                    val back = if (rtl) -dx else dx
                    if (back > 120) onDay(day.minusDays(1)) else if (back < -120) onDay(day.plusDays(1))
                    dx = 0f
                }) { _, d -> dx += d }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onDay(day.minusDays(1)) }) { Icon(if (rtl) Icons.Outlined.ChevronRight else Icons.Outlined.ChevronLeft, "Previous") }
            Text(longDate(day), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = if (day == host.today) cal.today else MaterialTheme.colorScheme.onSurface)
            IconButton(onClick = { onDay(day.plusDays(1)) }) { Icon(if (rtl) Icons.Outlined.ChevronLeft else Icons.Outlined.ChevronRight, "Next") }
        }
        Box(
            Modifier.widthIn(max = 420.dp).fillMaxWidth().aspectRatio(1f).padding(16.dp)
                .semantics { contentDescription = described }
                // The wheel over the dial goes a day back or on.
                .wheelSteps { dir -> onDay(day.plusDays(dir)) },
        ) {
            Canvas(
                Modifier.fillMaxSize().pointerInput(arcs) {
                    detectTapGestures { p ->
                        val c = Offset(size.width / 2f, size.height / 2f)
                        val r = minOf(size.width, size.height) / 2f
                        val d = hypot(p.x - c.x, p.y - c.y)
                        var ang = (atan2(p.y - c.y, p.x - c.x) + PI / 2).toFloat()
                        if (ang < 0) ang += (2 * PI).toFloat()
                        val frac = ang / (2 * PI).toFloat()
                        val band = r * 0.1f
                        arcs.firstOrNull { a -> frac in a.from..a.to && d in (r * 0.86f - a.lane * band - band / 2)..(r * 0.86f - a.lane * band + band / 2) }?.let { onOpen(it.i) }
                    }
                },
            ) {
                val c = center
                val r = size.minDimension / 2
                val band = r * 0.1f
                // Hours around the edge; the night quieter than the day.
                drawCircle(track, r * 0.86f + band / 2, c, style = Stroke(band * 0.08f))
                for (h in 0 until 24) {
                    val a = (h / 24f) * 2 * PI.toFloat() - PI.toFloat() / 2
                    val inner = if (h % 6 == 0) r * 0.9f else r * 0.93f
                    drawLine(onSurface.copy(alpha = if (h % 6 == 0) 0.8f else 0.35f), Offset(c.x + cos(a) * inner, c.y + sin(a) * inner), Offset(c.x + cos(a) * r * 0.96f, c.y + sin(a) * r * 0.96f), strokeWidth = 1.5.dp.toPx())
                    if (h % 3 == 0) {
                        val label = if (use24) two(h) else (if (h % 12 == 0) "12" else (h % 12).toString()) + if (h < 12) "a" else "p"
                        val t = measurer.measure(label, TextStyle(fontSize = 11.sp, color = onSurface))
                        val lr = r * 0.79f - 3 * band
                        drawText(t, topLeft = Offset(c.x + cos(a) * lr - t.size.width / 2, c.y + sin(a) * lr - t.size.height / 2))
                    }
                }
                for (a in arcs) {
                    val rr = r * 0.86f - a.lane * band
                    val sweep = (a.to - a.from) * 360f * grow
                    drawArc(
                        Color(a.i.color).copy(alpha = if (a.i.isTask && a.i.done) 0.4f else 1f), a.from * 360f - 90f, sweep, false,
                        Offset(c.x - rr, c.y - rr), Size(rr * 2, rr * 2), style = Stroke(band * 0.8f, cap = StrokeCap.Butt),
                    )
                }
                if (nowFrac >= 0f) {
                    val a = nowFrac * 2 * PI.toFloat() - PI.toFloat() / 2
                    drawLine(cal.today, c, Offset(c.x + cos(a) * r * 0.96f, c.y + sin(a) * r * 0.96f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                    drawCircle(cal.today, 4.dp.toPx(), c)
                }
            }
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(day.day.toString(), style = MaterialTheme.typography.displaySmall)
                Text(if (arcs.size == 1) "1 event" else "${arcs.size} events", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // The same day as a list, for reading and for screen readers.
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 96.dp)) {
            for (i in allDay + arcs.map { it.i }) Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable { onOpen(i) }.padding(vertical = 8.dp, horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(Color(i.color)))
                Text(if (i.allDay) "All day" else clock(i.startLocal.hour * 60 + i.startLocal.minute, use24), Modifier.padding(start = 10.dp).widthIn(min = 72.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(chipTitle(i, "(No title)"), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
