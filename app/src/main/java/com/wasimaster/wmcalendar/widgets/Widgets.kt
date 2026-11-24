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
import androidx.glance.appwidget.provideContent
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
import com.wasimaster.wmcalendar.ui.grids.monthWeeks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as JTextStyle
import java.util.Locale

private fun time(context: Context, t: LocalDateTime): String =
    t.format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"))

private fun dayTitle(context: Context, d: LocalDate, today: LocalDate): String = when (d) {
    today -> context.getString(R.string.today)
    today.plusDays(1) -> context.getString(R.string.tomorrow)
    else -> d.format(DateTimeFormatter.ofPattern("EEE, d MMM", Locale.getDefault()))
}

private fun whenText(context: Context, i: Instance): String =
    if (i.allDay) context.getString(R.string.all_day) else time(context, i.startLocal) + " – " + time(context, i.endLocal)

/** Upcoming events, day by day: the widget most people put on their home screen. */
open class AgendaWidget(private val days: Int? = null) : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val p = Wiring.prefs(context)
        val today = LocalDate.now()
        val list = withContext(Dispatchers.IO) { WidgetKit.upcoming(context, today, days ?: p[S.widgetDays]) }
        val colors = WidgetKit.colors(context)
        provideContent { Agenda(context, today, list, colors, todayOnly = days == 1) }
    }

    @Composable
    private fun Agenda(context: Context, today: LocalDate, list: List<Instance>, colors: WidgetColors, todayOnly: Boolean) {
        val ts = colors.textSize
        Column(GlanceModifier.fillMaxSize().appWidgetBackground().background(colors.background).cornerRadius(24.dp).padding(14.dp)) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(GlanceModifier.defaultWeight().clickable(WidgetKit.openDay(context, today))) {
                    Text(today.dayOfWeek.getDisplayName(JTextStyle.FULL, Locale.getDefault()), style = WidgetKit.style(colors.today, (ts - 1).sp, FontWeight.Medium))
                    Text(today.format(DateTimeFormatter.ofPattern("d MMMM", Locale.getDefault())), style = WidgetKit.style(colors.text, (ts + 6).sp, FontWeight.Bold))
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
            // events beside it as chips in their own colours.
            val days = list.groupBy { maxOf(it.startDay, today) }.toList()
            LazyColumn(GlanceModifier.fillMaxSize()) {
                items(days.size) { n ->
                    val (d, events) = days[n]
                    Row(GlanceModifier.fillMaxWidth().padding(top = if (n == 0) 0.dp else 8.dp)) {
                        if (!todayOnly) DayColumn(context, d, today, colors)
                        Column(GlanceModifier.defaultWeight()) {
                            events.forEachIndexed { k, i -> EventChip(context, i, colors, GlanceModifier.fillMaxWidth().padding(top = if (k == 0) 0.dp else 4.dp)) }
                        }
                    }
                }
            }
        }
    }
}

/** A day's weekday and date beside its events; today in the today colour. */
@Composable
private fun DayColumn(context: Context, d: LocalDate, today: LocalDate, colors: WidgetColors) {
    val isToday = d == today
    Column(GlanceModifier.width(44.dp).clickable(WidgetKit.openDay(context, d))) {
        Text(
            d.dayOfWeek.getDisplayName(JTextStyle.SHORT, Locale.getDefault()),
            style = WidgetKit.style(if (isToday) colors.today else colors.textMid, (colors.textSize - 2).sp, FontWeight.Medium), maxLines = 1,
        )
        Text(d.dayOfMonth.toString(), style = WidgetKit.style(if (isToday) colors.today else colors.text, (colors.textSize + 7).sp, if (isToday) FontWeight.Bold else FontWeight.Normal), maxLines = 1)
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

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val today = LocalDate.now()
        val now = Instant.now()
        val next = withContext(Dispatchers.IO) { WidgetKit.upcoming(context, today, 14).firstOrNull { !it.allDay && it.end > now } }
        val colors = WidgetKit.colors(context)
        provideContent {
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
 * This month as a grid, as Google Calendar's month widget draws it: today ringed, a "+" for a new
 * event, and in each day its events as chips in their colours when the widget is tall enough for
 * them (a dot under the day when it is not). Each day opens there.
 */
class MonthWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(
        setOf(DpSize(180.dp, 180.dp), DpSize(250.dp, 250.dp), DpSize(250.dp, 380.dp), DpSize(320.dp, 320.dp), DpSize(320.dp, 460.dp)),
    )

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val p = Wiring.prefs(context)
        val today = LocalDate.now()
        val month = YearMonth.from(today)
        val first = Looks.firstDay(p)
        val weeks = monthWeeks(month, first, false)
        val byDay = withContext(Dispatchers.IO) {
            val store = Wiring.store(context)
            store.queryInstances(com.wasimaster.wmcalendar.engine.DayRange(weeks.first(), weeks.last().plusDays(6)), ZoneId.systemDefault())
                .sortedWith(compareBy<Instance>({ !it.allDay }, { it.start }))
                .flatMap { i -> i.days.map { it to i } }.groupBy({ it.first }, { it.second })
        }
        val colors = WidgetKit.colors(context)
        provideContent {
            val size = LocalSize.current
            val cell = (size.width - 16.dp) / 7
            val small = cell < 32.dp
            // Header, weekday letters and padding take about 62 dp; what is left is shared by the weeks.
            val rowHeight = (size.height - 62.dp) / weeks.size
            val chips = if (small) 0 else ((rowHeight - 22.dp) / 13.dp).toInt().coerceIn(0, 3)
            Column(GlanceModifier.fillMaxSize().appWidgetBackground().background(colors.background).cornerRadius(24.dp).padding(8.dp)) {
                Row(GlanceModifier.fillMaxWidth().padding(start = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        month.month.getDisplayName(JTextStyle.FULL_STANDALONE, Locale.getDefault()).replaceFirstChar { it.titlecase() },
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
                        Text(d.getDisplayName(JTextStyle.NARROW, Locale.getDefault()), GlanceModifier.width(cell), style = WidgetKit.style(colors.textMid, 10.sp).copy(textAlign = TextAlign.Center))
                    }
                }
                for (w in weeks) {
                    Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                        for (k in 0 until 7) {
                            val d = w.plusDays(k.toLong())
                            val inMonth = YearMonth.from(d) == month
                            val isToday = d == today
                            val events = if (inMonth) byDay[d].orEmpty() else emptyList()
                            Column(
                                GlanceModifier.width(cell).fillMaxHeight().clickable(WidgetKit.openDay(context, d)),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalAlignment = if (chips > 0) Alignment.Top else Alignment.CenterVertically,
                            ) {
                                Box(
                                    GlanceModifier.size(if (small) 20.dp else 22.dp).then(if (isToday) GlanceModifier.background(colors.today).cornerRadius(11.dp) else GlanceModifier),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        d.dayOfMonth.toString(),
                                        style = WidgetKit.style(if (isToday) colors.onToday else if (inMonth) colors.text else colors.textMid, if (small) 10.sp else 11.sp, if (isToday) FontWeight.Bold else FontWeight.Normal).copy(textAlign = TextAlign.Center),
                                    )
                                }
                                if (chips == 0) {
                                    Box(GlanceModifier.size(4.dp).cornerRadius(2.dp).background(if (events.isNotEmpty()) colors.primary else androidx.glance.unit.ColorProvider(androidx.compose.ui.graphics.Color.Transparent))) {}
                                } else {
                                    val shown = if (events.size > chips) chips - 1 else events.size
                                    for (i in events.take(shown)) DayChip(i)
                                    if (events.size > shown) Text("+${events.size - shown}", style = WidgetKit.style(colors.textMid, 8.sp), maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** An event inside a month cell: its title on its colour, one line. */
@Composable
private fun DayChip(i: Instance) {
    Box(GlanceModifier.fillMaxWidth().padding(start = 1.dp, end = 1.dp, top = 1.dp)) {
        Text(
            i.title.ifBlank { " " }, GlanceModifier.fillMaxWidth().background(WidgetKit.eventColor(i)).cornerRadius(3.dp).padding(horizontal = 2.dp),
            style = WidgetKit.style(WidgetKit.onEvent(i), 8.sp, FontWeight.Medium), maxLines = 1,
        )
    }
}

class MonthWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MonthWidget()
}
