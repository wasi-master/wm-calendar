package com.wasimaster.wmcalendar.widgets

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.CalendarContract
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceComposable
import androidx.glance.action.Action
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.text.FontWeight
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.wasimaster.wmcalendar.MainActivity
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.reminders.Reminders
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.kit.Accent
import com.wasimaster.wmsuite.time.atTime
import com.wasimaster.wmsuite.time.atZone
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.toEpochMilli
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import androidx.glance.color.ColorProvider as DayNight

/** What widgets draw with: the theme's colours for day and night, and the chosen backdrop. */
class WidgetColors(
    val background: ColorProvider,
    val surface: ColorProvider,
    val text: ColorProvider,
    val textMid: ColorProvider,
    val primary: ColorProvider,
    val onPrimary: ColorProvider,
    val today: ColorProvider,
    val onToday: ColorProvider,
    /** Overdue and other warnings: always the warm red, whatever marks today. */
    val alert: ColorProvider,
    val textSize: Float,
)

/** Counts [WidgetKit.updateAll]s, so a widget whose composition is still running reloads on one. */
private val widgetChanges = MutableStateFlow(0L)

/**
 * [content] drawn from what [load] reads, read again at every [WidgetKit.updateAll]. Glance keeps
 * a widget's composition running for up to 45 s after it starts, and an update in that time only
 * recomposes it: data read once in provideGlance would stay as it was (a ticked task still there,
 * a new event missing) until the next quarter-hour tick.
 */
suspend fun <T> GlanceAppWidget.provideLive(load: suspend () -> T, content: @Composable @GlanceComposable (T) -> Unit): Nothing {
    val seen = widgetChanges.value
    val first = load()
    provideContent {
        val data by produceState(first) {
            // A failed read keeps what is shown rather than ending the widget's session.
            widgetChanges.filter { it != seen }.collect { runCatching { load() }.onSuccess { value = it } }
        }
        content(data)
    }
}

object WidgetKit {
    fun colors(context: Context): WidgetColors {
        val p = Wiring.prefs(context)
        val dynamic = p[S.dynamicColor] && Build.VERSION.SDK_INT >= 31
        val accent = if (p[S.accent] == "custom") Color(p[S.customAccent]) else Color(Accent.of(p[S.accent]).light)
        val day: ColorScheme = if (dynamic) dynamicLightColorScheme(context) else lightColorScheme(primary = accent, surface = Color(0xFFF7F8FA), surfaceContainer = Color(0xFFEBEEF2), onSurface = Color(0xFF171C21), onSurfaceVariant = Color(0xFF424850))
        val night: ColorScheme = if (dynamic) dynamicDarkColorScheme(context) else darkColorScheme(primary = lerp(accent, Color.White, 0.45f), surface = Color(0xFF101418), surfaceContainer = Color(0xFF1C2024), onSurface = Color(0xFFE0E3E8), onSurfaceVariant = Color(0xFFC2C7CF))
        val alpha = when (p[S.widgetBackdrop]) {
            "translucent" -> 0.8f
            "none" -> 0f
            else -> 1f
        }
        fun pick(a: Float = 1f, role: (ColorScheme) -> Color) = DayNight(role(day).copy(alpha = a), role(night).copy(alpha = a))
        val red = Color(0xFFE5533D)
        // Today in the colour the app marks it with: the theme's primary by default, as Google Calendar does.
        val warm = when (p[S.todayColor]) {
            "coral" -> Color(0xFFEF6F55)
            "gold" -> Color(0xFFD39A1C)
            "tomato" -> red
            else -> null
        }
        return WidgetColors(
            background = pick(alpha) { it.surface },
            surface = pick(if (alpha == 0f) 0.55f else 1f) { it.surfaceContainer },
            text = pick { it.onSurface },
            textMid = pick { it.onSurfaceVariant },
            primary = pick { it.primary },
            onPrimary = pick { it.onPrimary },
            today = if (warm != null) DayNight(warm, lerp(warm, Color.White, 0.18f)) else pick { it.primary },
            onToday = if (warm != null) DayNight(Color.White, Color.White) else pick { it.onPrimary },
            alert = DayNight(red, lerp(red, Color.White, 0.18f)),
            textSize = p[S.widgetText],
        )
    }

    fun style(color: ColorProvider, size: TextUnit, weight: FontWeight = FontWeight.Normal) = TextStyle(color = color, fontSize = size, fontWeight = weight)

    /** Occurrences from [from] for [days] days, past ones of today left out. */
    fun upcoming(context: Context, from: LocalDate, days: Int): List<Instance> {
        val store = Wiring.store(context)
        val zone = TimeZone.currentSystemDefault()
        val now = kotlin.time.Clock.System.now()
        return store.queryInstances(DayRange(from, from.plusDays(days.coerceAtLeast(1).toLong() - 1)), zone).filter { it.end > now || it.allDay && it.endDay >= from }
    }

    private fun activity(context: Context) = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /** Opens the app on [day]. */
    fun openDay(context: Context, day: LocalDate): Action = actionStartActivity(
        activity(context).setAction(Intent.ACTION_VIEW)
            .setData(Uri.parse("content://${CalendarContract.AUTHORITY}/time/${day.atTime(12, 0).atZone(TimeZone.currentSystemDefault()).toInstant().toEpochMilli()}")),
    )

    /** Opens one occurrence. */
    fun openEvent(context: Context, i: Instance): Action = actionStartActivity(
        activity(context).setAction("com.wasimaster.wmcalendar.OPEN_${i.itemId}_${i.key.occurrence}")
            .putExtra(Reminders.EXTRA_OPEN_ITEM, i.masterId).putExtra(Reminders.EXTRA_OPEN_OCC, i.key.occurrence.toString()),
    )

    /** The editor, for a new event. */
    fun newEvent(context: Context): Action = actionStartActivity(activity(context).setAction(Intent.ACTION_INSERT).setType("vnd.android.cursor.dir/event"))

    fun openApp(context: Context): Action = actionStartActivity(activity(context))

    /** Redraws every widget. */
    suspend fun updateAll(context: Context) {
        // Before the updates, so a session they start counts this change as seen.
        widgetChanges.update { it + 1 }
        runCatching { AgendaWidget().updateAll(context) }
        runCatching { TodayWidget().updateAll(context) }
        runCatching { NextWidget().updateAll(context) }
        runCatching { MonthWidget().updateAll(context) }
        runCatching { TasksWidget().updateAll(context) }
        runCatching { CountdownWidget().updateAll(context) }
        runCatching { HabitsWidget().updateAll(context) }
    }

    fun eventColor(i: Instance) = ColorProvider(Color(i.color))

    /** Text on an event's own colour, as Google Calendar writes it: white, or near-black on a pale colour. */
    fun onEvent(i: Instance) = ColorProvider(if (Color(i.color).luminance() > 0.6f) Color(0xFF171C21) else Color.White)

    /** The time line under a chip's title, a little quieter than the title. */
    fun onEventMid(i: Instance) = ColorProvider(if (Color(i.color).luminance() > 0.6f) Color(0xCC171C21) else Color(0xDDFFFFFF))

    val SMALL = 11.sp
}
