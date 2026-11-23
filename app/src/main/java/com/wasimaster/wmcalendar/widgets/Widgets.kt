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
            val rows = ArrayList<Pair<LocalDate?, Instance?>>()
            var last: LocalDate? = null
            for (i in list) {
                val d = maxOf(i.startDay, today)
                if (!todayOnly && d != last) rows += d to null
                last = d
                rows += null to i
            }
            LazyColumn(GlanceModifier.fillMaxSize()) {
                items(rows.size) { n ->
                    val (d, i) = rows[n]
                    if (d != null) Text(
                        dayTitle(context, d, today), GlanceModifier.padding(top = if (n == 0) 0.dp else 8.dp, bottom = 2.dp).clickable(WidgetKit.openDay(context, d)),
                        style = WidgetKit.style(if (d == today) colors.today else colors.textMid, (ts - 1).sp, FontWeight.Medium),
                    )
                    else if (i != null) EventRow(context, i, colors)
                }
            }
        }
    }
}

@Composable
private fun EventRow(context: Context, i: Instance, colors: WidgetColors) {
    val ts = colors.textSize
    Row(
        GlanceModifier.fillMaxWidth().padding(vertical = 2.dp).background(WidgetKit.tint(i)).cornerRadius(10.dp).clickable(WidgetKit.openEvent(context, i)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(GlanceModifier.width(4.dp).height(34.dp).background(WidgetKit.eventColor(i))) {}
        Column(GlanceModifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Text((i.icon?.let { "$it " } ?: "") + i.title.ifBlank { context.getString(R.string.no_title) }, style = WidgetKit.style(colors.text, ts.sp, FontWeight.Medium), maxLines = 1)
            Text(whenText(context, i) + if (i.location.isNotBlank()) " · " + i.location else "", style = WidgetKit.style(colors.textMid, (ts - 2).sp), maxLines = 1)
        }
    }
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

/** This month as a grid: today ringed, a dot under days with events, each day opens there. */
class MonthWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(DpSize(180.dp, 180.dp), DpSize(250.dp, 250.dp), DpSize(320.dp, 320.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val p = Wiring.prefs(context)
        val today = LocalDate.now()
        val month = YearMonth.from(today)
        val first = Looks.firstDay(p)
        val weeks = monthWeeks(month, first, false)
        val busy = withContext(Dispatchers.IO) {
            val store = Wiring.store(context)
            store.queryInstances(com.wasimaster.wmcalendar.engine.DayRange(weeks.first(), weeks.last().plusDays(6)), ZoneId.systemDefault())
                .flatMap { i -> i.days.toList() }.groupingBy { it }.eachCount()
        }
        val colors = WidgetKit.colors(context)
        provideContent {
            val cell = (LocalSize.current.width - 16.dp) / 7
            val small = cell < 32.dp
            Column(GlanceModifier.fillMaxSize().appWidgetBackground().background(colors.background).cornerRadius(24.dp).padding(8.dp)) {
                Text(
                    month.month.getDisplayName(JTextStyle.FULL_STANDALONE, Locale.getDefault()).replaceFirstChar { it.titlecase() },
                    GlanceModifier.padding(start = 6.dp, bottom = 4.dp).clickable(WidgetKit.openApp(context)),
                    style = WidgetKit.style(colors.text, (colors.textSize + 2).sp, FontWeight.Bold),
                )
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
                            Column(GlanceModifier.width(cell).fillMaxHeight().clickable(WidgetKit.openDay(context, d)), horizontalAlignment = Alignment.CenterHorizontally, verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    GlanceModifier.size(if (small) 20.dp else 26.dp).then(if (isToday) GlanceModifier.background(colors.today).cornerRadius(13.dp) else GlanceModifier),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        d.dayOfMonth.toString(),
                                        style = WidgetKit.style(if (isToday) colors.onToday else if (inMonth) colors.text else colors.textMid, if (small) 10.sp else 12.sp, if (isToday) FontWeight.Bold else FontWeight.Normal).copy(textAlign = TextAlign.Center),
                                    )
                                }
                                Box(GlanceModifier.size(4.dp).cornerRadius(2.dp).background(if ((busy[d] ?: 0) > 0 && inMonth) colors.primary else androidx.glance.unit.ColorProvider(androidx.compose.ui.graphics.Color.Transparent))) {}
                            }
                        }
                    }
                }
            }
        }
    }
}

class MonthWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MonthWidget()
}
