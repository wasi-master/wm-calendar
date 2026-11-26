package com.wasimaster.wmcalendar.widgets

import android.content.Context
import android.content.Intent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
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
import androidx.glance.text.TextDecoration
import androidx.glance.unit.ColorProvider
import androidx.compose.ui.graphics.Color
import com.wasimaster.wmcalendar.MainActivity
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.engine.Countdowns
import com.wasimaster.wmcalendar.engine.Habits
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Tasks
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmsuite.time.isAfter
import com.wasimaster.wmsuite.time.now
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlin.time.Clock
import kotlin.time.Instant

private fun openRoute(context: Context, route: String): Action = actionStartActivity(
    Intent(context, MainActivity::class.java).setAction("com.wasimaster.wmcalendar.OPEN").putExtra("route", route)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
)

private val ID = ActionParameters.Key<Long>("id")

/** The date a task was shown for, so a second tap on a widget not yet redrawn does nothing. */
private val SHOWN = ActionParameters.Key<String>("shown")

/** One tap at a time: two quick taps would both read the same task or count and write over each other. */
private val taps = Mutex()

private fun shownFor(t: Item) = Tasks.whenOf(t)?.local?.toString().orEmpty()

/** Ticks a task from the widget, as the app would (a repeating one moves on). */
class ToggleTaskAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[ID] ?: return
        val store = Wiring.store(context)
        taps.withLock {
            withContext(Dispatchers.IO) {
                val t = store.itemNow(id) ?: return@withContext
                // The widget lists open tasks only. One already done, or a repeating one already
                // moved on to its next date, was ticked by an earlier tap: a second must not take
                // it back or skip a date.
                if (t.isDone || parameters[SHOWN]?.let { it != shownFor(t) } == true) return@withContext
                store.put(Tasks.complete(t, Clock.System.now()), context.getString(R.string.task_completed, t.title), actor = "widget")
            }
        }
        WidgetKit.updateAll(context)
    }
}

/** Checks in one habit for today from the widget. */
class CheckInAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[ID] ?: return
        val habits = Wiring.store(context).habits
        taps.withLock {
            withContext(Dispatchers.IO) {
                val h = habits.habits.value.firstOrNull { it.id == id } ?: return@withContext
                val today = LocalDate.now()
                val c = habits.log.value[id]?.get(today) ?: 0
                habits.set(id, today, if (c >= h.target) 0 else c + 1)
            }
        }
        WidgetKit.updateAll(context)
    }
}

/** Tasks due today, overdue ones and those with no date: tick them without opening the app. */
class TasksWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    private class Data(val today: LocalDate, val zone: TimeZone, val list: List<Item>, val colors: WidgetColors, val colls: Map<Long, com.wasimaster.wmcalendar.engine.Collection>)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideLive({
            val zone = TimeZone.currentSystemDefault()
            val today = LocalDate.now(zone)
            // The day on the person's clock: a task due at 09:00 in New York is tomorrow's in Dhaka.
            val list = withContext(Dispatchers.IO) {
                Wiring.store(context).tasks().filter { !it.isDone && Tasks.dayOf(it, zone)?.let { d -> !d.isAfter(today) } ?: true }
                    .sortedWith(compareBy<Item> { Tasks.group(it, today, zone).ordinal }.then(Tasks.order)).take(30)
            }
            Data(today, zone, list, WidgetKit.colors(context), Wiring.store(context).collections.value.associateBy { it.id })
        }) { data ->
            val today = data.today
            val list = data.list
            val colors = data.colors
            val colls = data.colls
            val ts = colors.textSize
            Column(GlanceModifier.fillMaxSize().appWidgetBackground().background(colors.background).cornerRadius(24.dp).padding(14.dp)) {
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(context.getString(R.string.tasks_title), GlanceModifier.defaultWeight().clickable(openRoute(context, "tasks")), style = WidgetKit.style(colors.text, (ts + 3).sp, FontWeight.Bold))
                    Box(
                        GlanceModifier.size(32.dp).background(colors.primary).cornerRadius(16.dp).clickable(openRoute(context, "tasks"))
                            .semantics { contentDescription = context.getString(R.string.task_add_hint) },
                        contentAlignment = Alignment.Center,
                    ) { Text("+", style = WidgetKit.style(colors.onPrimary, 18.sp, FontWeight.Bold)) }
                }
                Spacer(GlanceModifier.height(6.dp))
                if (list.isEmpty()) {
                    Text(context.getString(R.string.widget_no_tasks), style = WidgetKit.style(colors.textMid, ts.sp))
                    return@Column
                }
                LazyColumn(GlanceModifier.fillMaxSize()) {
                    items(list, itemId = { it.id }) { t ->
                        val c = ColorProvider(Color(t.color ?: colls[t.collectionId]?.shownColor ?: 0xFF2E7D5B.toInt()))
                        val overdue = Tasks.group(t, today, data.zone) == Tasks.Group.OVERDUE
                        Row(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                GlanceModifier.size(26.dp).cornerRadius(13.dp).background(c).padding(2.dp).clickable(actionRunCallback<ToggleTaskAction>(actionParametersOf(ID to t.id, SHOWN to shownFor(t))))
                                    .semantics { contentDescription = context.getString(R.string.task_mark_done) },
                                contentAlignment = Alignment.Center,
                            ) { Box(GlanceModifier.fillMaxSize().cornerRadius(11.dp).background(colors.background)) {} }
                            Spacer(GlanceModifier.width(10.dp))
                            Column(GlanceModifier.defaultWeight().clickable(openRoute(context, "tasks"))) {
                                Text(t.title.ifBlank { context.getString(R.string.no_title) }, style = WidgetKit.style(colors.text, ts.sp, FontWeight.Medium), maxLines = 2)
                                if (overdue) Text(context.getString(R.string.tasks_overdue), style = WidgetKit.style(colors.alert, (ts - 2).sp))
                            }
                        }
                    }
                }
            }
        }
    }
}

class TasksWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TasksWidget()
}

/** The nearest countdown, or a list of them when there is room. */
class CountdownWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideLive({
            val now = LocalDateTime.now()
            val list = withContext(Dispatchers.IO) {
                val all = Wiring.store(context).countdowns.also { it.reload() }.all.value
                all.filter { it.showOnWidget }.map { it to Countdowns.remaining(it, now) }.filter { !it.second.past }.sortedBy { Countdowns.next(it.first, now) }
            }
            list to WidgetKit.colors(context)
        }) { (list, colors) ->
            val ts = colors.textSize
            val big = LocalSize.current.height > 160.dp
            // One cell tall leaves about 60 dp: less padding, and the title on one line.
            val short = LocalSize.current.height < 80.dp
            Column(
                GlanceModifier.fillMaxSize().appWidgetBackground().background(colors.background).cornerRadius(24.dp)
                    .padding(horizontal = 14.dp, vertical = if (short) 6.dp else 14.dp).clickable(openRoute(context, "countdowns")),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (list.isEmpty()) {
                    Text(context.getString(R.string.countdowns_empty), style = WidgetKit.style(colors.textMid, ts.sp))
                    return@Column
                }
                for ((c, r) in list.take(if (big) 4 else 1)) {
                    val accent = ColorProvider(Color(c.color))
                    val days = r.days
                    Row(GlanceModifier.fillMaxWidth().padding(vertical = if (short) 0.dp else 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(GlanceModifier.defaultWeight()) {
                            Text(listOfNotNull(c.icon, c.title).joinToString(" "), style = WidgetKit.style(colors.text, ts.sp, FontWeight.Medium), maxLines = if (short) 1 else 2)
                            if (!big) Text(context.resources.getQuantityString(R.plurals.widget_days_left, days.toInt(), days.toInt()), style = WidgetKit.style(colors.textMid, (ts - 2).sp), maxLines = 1)
                        }
                        Text(
                            if (days == 0L && !c.allDay) "${r.hours}h" else days.toString(),
                            style = WidgetKit.style(accent, (if (big) ts + 8 else if (short) ts + 9 else ts + 16).sp, FontWeight.Bold).copy(textAlign = TextAlign.End),
                        )
                    }
                }
            }
        }
    }
}

class CountdownWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CountdownWidget()
}

/** Today's habits as buttons: tap to check in, tap again (when done) to take it back. */
class HabitsWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    private class Data(val today: LocalDate, val list: List<com.wasimaster.wmcalendar.engine.Habit>, val log: Map<Long, Map<LocalDate, Int>>, val colors: WidgetColors)

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideLive({
            val today = LocalDate.now()
            val store = Wiring.store(context).habits
            val (list, log) = withContext(Dispatchers.IO) {
                store.reload()
                store.habits.value.filter { !it.archived && Habits.isDue(it, today) } to store.log.value
            }
            Data(today, list, log, WidgetKit.colors(context))
        }) { data ->
            val today = data.today
            val list = data.list
            val log = data.log
            val colors = data.colors
            val ts = colors.textSize
            Column(GlanceModifier.fillMaxSize().appWidgetBackground().background(colors.background).cornerRadius(24.dp).padding(14.dp)) {
                Text(context.getString(R.string.habits_title), GlanceModifier.clickable(openRoute(context, "habits")), style = WidgetKit.style(colors.text, (ts + 3).sp, FontWeight.Bold))
                Spacer(GlanceModifier.height(6.dp))
                if (list.isEmpty()) {
                    Text(context.getString(R.string.habits_empty), style = WidgetKit.style(colors.textMid, ts.sp))
                    return@Column
                }
                LazyColumn(GlanceModifier.fillMaxSize()) {
                    items(list, itemId = { it.id }) { h ->
                        val count = log[h.id]?.get(today) ?: 0
                        val done = count >= h.target
                        val accent = ColorProvider(Color(h.color))
                        val streak = Habits.streak(h, log[h.id].orEmpty(), today).length
                        Row(
                            GlanceModifier.fillMaxWidth().padding(vertical = 3.dp).clickable(actionRunCallback<CheckInAction>(actionParametersOf(ID to h.id))),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(GlanceModifier.size(28.dp).cornerRadius(14.dp).background(if (done) accent else colors.surface), contentAlignment = Alignment.Center) {
                                Text(if (done) "✓" else if (h.target > 1) "$count" else "", style = WidgetKit.style(if (done) colors.background else colors.text, (ts - 1).sp, FontWeight.Bold))
                            }
                            Spacer(GlanceModifier.width(10.dp))
                            Text(listOfNotNull(h.icon, h.name).joinToString(" "), GlanceModifier.defaultWeight(), style = WidgetKit.style(colors.text, ts.sp, FontWeight.Medium).copy(textDecoration = null), maxLines = 1)
                            if (streak > 0) Text("$streak", style = WidgetKit.style(accent, ts.sp, FontWeight.Bold))
                        }
                    }
                }
            }
        }
    }
}

class HabitsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = HabitsWidget()
}
