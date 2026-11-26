package com.wasimaster.wmcalendar.widgets

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.grids.SpanBar
import com.wasimaster.wmcalendar.ui.grids.WeekSpanLayout
import com.wasimaster.wmcalendar.ui.grids.monthWeeks
import com.wasimaster.wmsuite.time.between
import com.wasimaster.wmsuite.time.now
import com.wasimaster.wmsuite.time.plus
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.toMinutes
import com.wasimaster.wmsuite.time.yearMonthFrom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlinx.datetime.toJavaDayOfWeek
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toJavaLocalDateTime
import kotlinx.datetime.toJavaMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as JTextStyle
import java.util.Locale
import kotlin.time.Duration
import kotlin.time.Clock
import kotlin.time.Instant

/** The language the widget is drawn in: the context's, which follows a per-app language too. */
internal fun locale(context: Context): Locale = context.resources.configuration.locales[0] ?: Locale.getDefault()

private fun time(context: Context, t: LocalDateTime): String =
    t.toJavaLocalDateTime().format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"))

private fun dayTitle(context: Context, d: LocalDate, today: LocalDate): String = when (d) {
    today -> context.getString(R.string.today)
    today.plusDays(1) -> context.getString(R.string.tomorrow)
    else -> d.toJavaLocalDate().format(DateTimeFormatter.ofPattern("EEE, d MMM", locale(context)))
}

private fun whenText(context: Context, i: Instance): String =
    if (i.allDay) context.getString(R.string.all_day) else time(context, i.startLocal) + " – " + time(context, i.endLocal)

/** Upcoming events, day by day: the widget most people put on their home screen. */
open class AgendaWidget(private val days: Int? = null) : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideLive({
            val today = LocalDate.now()
            val list = withContext(Dispatchers.IO) { WidgetKit.upcoming(context, today, days ?: Wiring.prefs(context)[S.widgetDays]) }
            Triple(today, list, WidgetKit.colors(context))
        }) { (today, list, colors) -> Agenda(context, today, list, colors, todayOnly = days == 1) }
    }

    @Composable
    private fun Agenda(context: Context, today: LocalDate, list: List<Instance>, colors: WidgetColors, todayOnly: Boolean) {
        val ts = colors.textSize
        Column(GlanceModifier.fillMaxSize().appWidgetBackground().background(colors.background).cornerRadius(24.dp).padding(14.dp)) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(GlanceModifier.defaultWeight().clickable(WidgetKit.openDay(context, today))) {
                    Text(today.dayOfWeek.toJavaDayOfWeek().getDisplayName(JTextStyle.FULL, locale(context)), style = WidgetKit.style(colors.today, (ts - 1).sp, FontWeight.Medium))
                    Text(today.toJavaLocalDate().format(DateTimeFormatter.ofPattern("d MMMM", locale(context))), style = WidgetKit.style(colors.text, (ts + 6).sp, FontWeight.Bold))
                }
                Box(
                    GlanceModifier.size(36.dp).background(colors.primary).cornerRadius(18.dp).clickable(WidgetKit.newEvent(context))
                        .semantics { contentDescription = context.getString(R.string.new_event) },
                    contentAlignment = Alignment.Center,
                ) { Text("+", style = WidgetKit.style(colors.onPrimary, 20.sp, FontWeight.Bold)) }
            }
            Spacer(GlanceModifier.height(8.dp))
            if (list.isEmpty()) {
                Text(context.getString(if (todayOnly) R.string.widget_nothing_today else R.string.widget_nothing), style = WidgetKit.style(colors.textMid, ts.sp))
                return@Column
            }
            // As Google Calendar's schedule widget: one row per day, the day on the left and its
            // events beside it as chips in their own colours. A Glance column keeps only its first
            // ten children, so a busier day goes on over more rows, the day written on the first.
            val rows = list.groupBy { maxOf(it.startDay, today) }.flatMap { (d, events) -> events.chunked(MAX_CHILDREN).mapIndexed { k, part -> Triple(d, part, k == 0) } }
            LazyColumn(GlanceModifier.fillMaxSize()) {
                items(rows.size) { n ->
                    val (d, events, first) = rows[n]
                    Row(GlanceModifier.fillMaxWidth().padding(top = if (n == 0) 0.dp else if (first) 8.dp else 4.dp)) {
                        if (!todayOnly) {
                            if (first) DayColumn(context, d, today, colors) else Spacer(GlanceModifier.width(44.dp))
                        }
                        Column(GlanceModifier.defaultWeight()) {
                            events.forEachIndexed { k, i -> EventChip(context, i, colors, GlanceModifier.fillMaxWidth().padding(top = if (k == 0) 0.dp else 4.dp)) }
                        }
                    }
                }
            }
        }
    }
}

/** The most children a Glance Row, Column or Box draws; it drops the rest. */
private const val MAX_CHILDREN = 10

/** A day's weekday and date beside its events; today in the today colour. */
@Composable
private fun DayColumn(context: Context, d: LocalDate, today: LocalDate, colors: WidgetColors) {
    val isToday = d == today
    Column(GlanceModifier.width(44.dp).clickable(WidgetKit.openDay(context, d))) {
        Text(
            d.dayOfWeek.toJavaDayOfWeek().getDisplayName(JTextStyle.SHORT, locale(context)),
            style = WidgetKit.style(if (isToday) colors.today else colors.textMid, (colors.textSize - 2).sp, FontWeight.Medium), maxLines = 1,
        )
        Text(d.day.toString(), style = WidgetKit.style(if (isToday) colors.today else colors.text, (colors.textSize + 7).sp, if (isToday) FontWeight.Bold else FontWeight.Normal), maxLines = 1)
    }
}

/** One event as a chip in its own colour: the title, and under it the time and place. */
@Composable
private fun EventChip(context: Context, i: Instance, colors: WidgetColors, modifier: GlanceModifier) {
    val ts = colors.textSize
    // The gap between chips sits outside the chip's colour, so it goes on a wrapper.
    Box(modifier) { Column(
        GlanceModifier.fillMaxWidth().background(WidgetKit.eventColor(i)).cornerRadius(8.dp).padding(horizontal = 10.dp, vertical = if (i.allDay) 4.dp else 6.dp)
            .clickable(WidgetKit.openEvent(context, i)),
    ) {
        Text((i.icon?.let { "$it " } ?: "") + i.title.ifBlank { context.getString(R.string.no_title) }, style = WidgetKit.style(WidgetKit.onEvent(i), ts.sp, FontWeight.Medium), maxLines = 1)
        if (!i.allDay) Text(whenText(context, i) + if (i.location.isNotBlank()) " · " + i.location else "", style = WidgetKit.style(WidgetKit.onEventMid(i), (ts - 2).sp), maxLines = 1)
    } }
}

class AgendaWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = AgendaWidget()
}

/** Today only, with "nothing else today" when it is done. */
class TodayWidget : AgendaWidget(days = 1)

class TodayWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TodayWidget()
}

/** The next event and how long until it: the smallest widget. */
class NextWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    private class Data(val today: LocalDate, val now: Instant, val next: Instance?, val colors: WidgetColors)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideLive({
            val today = LocalDate.now()
            val now = Clock.System.now()
            val next = withContext(Dispatchers.IO) { WidgetKit.upcoming(context, today, 14).firstOrNull { !it.allDay && it.end > now } }
            // Redrawn again when what it says next changes: "Now" at the start, the next one at the end.
            WidgetClock.armNext(context, WidgetClock.boundary(next?.start, next?.end, now))
            Data(today, now, next, WidgetKit.colors(context))
        }) { data ->
            val today = data.today
            val now = data.now
            val next = data.next
            val colors = data.colors
            val ts = colors.textSize
            Column(
                GlanceModifier.fillMaxSize().appWidgetBackground().background(colors.background).cornerRadius(24.dp).padding(12.dp)
                    .clickable(next?.let { WidgetKit.openEvent(context, it) } ?: WidgetKit.openApp(context)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (next == null) {
                    Text(context.getString(R.string.widget_nothing), style = WidgetKit.style(colors.textMid, ts.sp))
                    return@Column
                }
                val mins = Duration.between(now, next.start).toMinutes()
                val soon = when {
                    next.start <= now -> context.getString(R.string.widget_now)
                    mins < 60 -> context.getString(R.string.widget_in_min, mins.coerceAtLeast(1))
                    mins < 24 * 60 -> context.getString(R.string.widget_in_h, mins / 60, mins % 60)
                    else -> dayTitle(context, next.startDay, today)
                }
                Text(soon, style = WidgetKit.style(colors.today, (ts - 1).sp, FontWeight.Medium), maxLines = 1)
                Text(next.title.ifBlank { context.getString(R.string.no_title) }, style = WidgetKit.style(colors.text, (ts + 3).sp, FontWeight.Bold), maxLines = 2)
                Text(whenText(context, next), style = WidgetKit.style(colors.textMid, (ts - 1).sp), maxLines = 1)
                if (next.location.isNotBlank() && LocalSize.current.height > 110.dp) Text(next.location, style = WidgetKit.style(colors.textMid, (ts - 1).sp), maxLines = 1)
            }
        }
    }
}

class NextWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NextWidget()
}

/**
 * This month as a grid, drawn as Google Calendar's month widget draws it: the day numbers at the
 * top of their cells, today in a filled circle, and under them each week's events as bars that run
 * across the days they cover. With room, a bar carries its title; in a small widget it is a thin
 * line of colour. A day with more than fits says "+n". A day's number opens that day, a bar its event.
 */
class MonthWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(
        setOf(DpSize(180.dp, 180.dp), DpSize(250.dp, 250.dp), DpSize(250.dp, 380.dp), DpSize(320.dp, 320.dp), DpSize(320.dp, 460.dp)),
    )

    private class Data(val today: LocalDate, val first: kotlinx.datetime.DayOfWeek, val weeks: List<LocalDate>, val bars: List<List<SpanBar>>, val colors: WidgetColors)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideLive({
            val today = LocalDate.now()
            val first = Looks.firstDay(Wiring.prefs(context))
            val weeks = monthWeeks(yearMonthFrom(today), first, false)
            val bars = withContext(Dispatchers.IO) {
                val list = Wiring.store(context).queryInstances(com.wasimaster.wmcalendar.engine.DayRange(weeks.first(), weeks.last().plusDays(6)), TimeZone.currentSystemDefault())
                weeks.map { WeekSpanLayout.layout(list, it) }
            }
            Data(today, first, weeks, bars, WidgetKit.colors(context))
        }) { data ->
            val today = data.today
            val month = yearMonthFrom(today)
            val first = data.first
            val weeks = data.weeks
            val bars = data.bars
            val colors = data.colors
            val size = LocalSize.current
            val cell = (size.width - 16.dp) / 7
            // Header, weekday letters and padding take about 62 dp; the weeks share the rest.
            val rowHeight = (size.height - 62.dp) / weeks.size
            val titled = cell >= 30.dp && rowHeight >= 36.dp
            val number = if (titled) 22.dp else 15.dp
            val lane = if (titled) 13.dp else 3.dp
            val lanes = ((rowHeight - number) / lane).toInt().coerceIn(0, if (titled) 6 else 3)
            Column(GlanceModifier.fillMaxSize().appWidgetBackground().background(colors.background).cornerRadius(24.dp).padding(8.dp)) {
                Row(GlanceModifier.fillMaxWidth().padding(start = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        month.month.toJavaMonth().getDisplayName(JTextStyle.FULL_STANDALONE, locale(context)).replaceFirstChar { it.titlecase() },
                        GlanceModifier.defaultWeight().clickable(WidgetKit.openApp(context)),
                        style = WidgetKit.style(colors.text, (colors.textSize + 2).sp, FontWeight.Bold),
                    )
                    Box(
                        GlanceModifier.size(28.dp).background(colors.primary).cornerRadius(14.dp).clickable(WidgetKit.newEvent(context))
                            .semantics { contentDescription = context.getString(R.string.new_event) },
                        contentAlignment = Alignment.Center,
                    ) { Text("+", style = WidgetKit.style(colors.onPrimary, 16.sp, FontWeight.Bold)) }
                }
                Row(GlanceModifier.fillMaxWidth()) {
                    for (k in 0 until 7) {
                        val d = first.plus(k.toLong())
                        Text(d.toJavaDayOfWeek().getDisplayName(JTextStyle.NARROW, locale(context)), GlanceModifier.width(cell), style = WidgetKit.style(colors.textMid, 10.sp).copy(textAlign = TextAlign.Center))
                    }
                }
                weeks.forEachIndexed { n, w ->
                    Column(GlanceModifier.fillMaxWidth().defaultWeight()) {
                        Row(GlanceModifier.fillMaxWidth()) {
                            for (k in 0 until 7) {
                                val d = w.plusDays(k.toLong())
                                DayNumber(context, d, today, month, colors, cell, number)
                            }
                        }
                        WeekBars(context, bars[n], colors, cell, lane, lanes, titled)
                    }
                }
            }
        }
    }
}

@Composable
private fun DayNumber(context: Context, d: LocalDate, today: LocalDate, month: YearMonth, colors: WidgetColors, cell: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp) {
    val isToday = d == today
    Box(GlanceModifier.width(cell).height(height).clickable(WidgetKit.openDay(context, d)), contentAlignment = Alignment.TopCenter) {
        Box(
            GlanceModifier.size(if (height > 18.dp) height - 2.dp else height).then(if (isToday) GlanceModifier.background(colors.today).cornerRadius(height / 2) else GlanceModifier),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                d.day.toString(),
                style = WidgetKit.style(
                    if (isToday) colors.onToday else if (yearMonthFrom(d) == month) colors.text else colors.textMid,
                    if (height > 18.dp) 11.sp else 10.sp, if (isToday) FontWeight.Bold else FontWeight.Normal,
                ).copy(textAlign = TextAlign.Center),
            )
        }
    }
}

/**
 * A week's events as bars in lanes. With titles, when they do not all fit, the last lane counts
 * what is left per day; thin lines just stop at the last lane, as there is no room to write a count.
 */
@Composable
private fun WeekBars(context: Context, bars: List<SpanBar>, colors: WidgetColors, cell: androidx.compose.ui.unit.Dp, lane: androidx.compose.ui.unit.Dp, lanes: Int, titled: Boolean) {
    if (lanes == 0) return
    val needed = (bars.maxOfOrNull { it.lane } ?: -1) + 1
    val counted = titled && needed > lanes
    val shown = if (counted) lanes - 1 else minOf(needed, lanes)
    for (l in 0 until shown) {
        Row(GlanceModifier.fillMaxWidth().height(lane)) {
            var col = 0
            for (b in bars.filter { it.lane == l }.sortedBy { it.firstCol }) {
                if (b.firstCol > col) Spacer(GlanceModifier.width(cell * (b.firstCol - col)))
                val span = b.lastCol - b.firstCol + 1
                Box(
                    GlanceModifier.width(cell * span).fillMaxHeight().padding(horizontal = 1.dp, vertical = if (titled) 1.dp else 0.5.dp)
                        .clickable(WidgetKit.openEvent(context, b.instance)),
                ) {
                    Box(
                        GlanceModifier.fillMaxSize().background(WidgetKit.eventColor(b.instance)).cornerRadius(if (titled) 4.dp else 1.5.dp)
                            .padding(horizontal = if (titled) 3.dp else 0.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (titled) Text(b.instance.title.ifBlank { context.getString(R.string.no_title) }, style = WidgetKit.style(WidgetKit.onEvent(b.instance), 8.sp, FontWeight.Medium), maxLines = 1)
                    }
                }
                col = b.lastCol + 1
            }
        }
    }
    if (counted) {
        Row(GlanceModifier.fillMaxWidth().height(lane)) {
            for (k in 0 until 7) {
                val more = bars.count { it.lane >= shown && k in it.firstCol..it.lastCol }
                Text(
                    if (more > 0) "+$more" else "", GlanceModifier.width(cell),
                    style = WidgetKit.style(colors.textMid, 8.sp, FontWeight.Medium).copy(textAlign = TextAlign.Center), maxLines = 1,
                )
            }
        }
    }
}

class MonthWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MonthWidget()
}
