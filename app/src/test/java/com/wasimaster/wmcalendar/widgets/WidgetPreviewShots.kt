package com.wasimaster.wmcalendar.widgets

import android.app.Activity
import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.compose
import com.github.takahirom.roborazzi.captureRoboImage
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.engine.Countdown
import com.wasimaster.wmcalendar.engine.Habit
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Tasks
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmsuite.time.MIDNIGHT
import com.wasimaster.wmsuite.time.atTime
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.now
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.plusHours
import com.wasimaster.wmsuite.time.plusMinutes
import com.wasimaster.wmsuite.time.withNano
import com.wasimaster.wmsuite.time.withSecond
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale

/**
 * Three pictures per home-screen widget, side by side in build/outputs/roborazzi: the widget as
 * placed (its Glance code drawing sample data from the store), its picker preview layout
 * (layout/widget_*_preview.xml, Android 12 and up) and its preview image
 * (drawable/widget_*_preview_image.xml, older launchers). All three at the widget's default size
 * on grey, so a preview that drifts from its widget shows.
 *
 * SDK 33 because Robolectric's RemoteViews redraw fails in SparseArray on 35; a plain
 * Application so CalendarApp's start-up (WorkManager, sync, alarms) stays out of it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], application = Application::class, qualifiers = "en-rGB-w411dp-h891dp-xxhdpi")
@OptIn(androidx.glance.ExperimentalGlanceApi::class)
class WidgetPreviewShots {
    private class Spec(
        val name: String,
        val receiver: Class<out AppWidgetProvider>,
        val widget: GlanceAppWidget,
        val widthDp: Int,
        val heightDp: Int,
        val layout: Int,
        val image: Int,
    )

    private val specs = listOf(
        Spec("agenda", AgendaWidgetReceiver::class.java, AgendaWidget(), 250, 180, R.layout.widget_agenda_preview, R.drawable.widget_agenda_preview_image),
        Spec("today", TodayWidgetReceiver::class.java, TodayWidget(), 250, 110, R.layout.widget_today_preview, R.drawable.widget_today_preview_image),
        Spec("next", NextWidgetReceiver::class.java, NextWidget(), 110, 110, R.layout.widget_next_preview, R.drawable.widget_next_preview_image),
        Spec("month", MonthWidgetReceiver::class.java, MonthWidget(), 180, 180, R.layout.widget_month_preview, R.drawable.widget_month_preview_image),
        Spec("tasks", TasksWidgetReceiver::class.java, TasksWidget(), 180, 110, R.layout.widget_tasks_preview, R.drawable.widget_tasks_preview_image),
        Spec("countdown", CountdownWidgetReceiver::class.java, CountdownWidget(), 110, 60, R.layout.widget_countdown_preview, R.drawable.widget_countdown_preview_image),
        Spec("habits", HabitsWidgetReceiver::class.java, HabitsWidget(), 180, 110, R.layout.widget_habits_preview, R.drawable.widget_habits_preview_image),
    )

    private val blue = 0xFF1E5BC6.toInt()
    private val green = 0xFF2E7D5B.toInt()
    private val red = 0xFFA4452C.toInt()
    private val purple = 0xFF7B4FB3.toInt()

    /** The previews' sample content, put in the store so the placed widgets draw the same. */
    private fun seed(app: Application) = runBlocking {
        val store = Wiring.store(app)
        val cal = store.ensureStarterCalendar("On this phone", "Personal", blue) ?: store.collections.value.first().id
        val zone = TimeZone.currentSystemDefault()
        val today = LocalDate.now()
        val soon = LocalDateTime.now().plusMinutes(26).withSecond(0).withNano(0)
        fun event(title: String, place: String, color: Int, from: LocalDateTime, minutes: Long) = Item(
            collectionId = cal, uid = "", title = title, location = place, color = color,
            start = TimeSpec.Zoned(from, zone), end = TimeSpec.Zoned(from.plusMinutes(minutes), zone),
        )
        store.create(event("Team standup", "Room 4B", blue, soon, 15))
        store.create(event("Lunch with Maya", "Café Lina", green, soon.plusHours(3), 60))
        store.create(event("Dentist check-up", "Elm Street Clinic", red, today.plusDays(1).atTime(10, 0), 45))
        // Two whole days, so the month widget shows a bar across both.
        store.create(Item(collectionId = cal, uid = "", title = "Design conference", color = purple, start = TimeSpec.AllDay(today.plusDays(1)), end = TimeSpec.AllDay(today.plusDays(3))))

        store.create(Tasks.new(cal, "Renew passport", today.minusDays(2), today = today).copy(color = red))
        store.create(Tasks.new(cal, "Pay the electricity bill", today, today = today).copy(color = green))
        store.create(Tasks.new(cal, "Book the car service", today, today = today).copy(color = blue))

        store.countdowns.save(Countdown(title = "Lisbon trip", target = today.plusDays(12).atTime(LocalTime.MIDNIGHT), color = purple))

        val habits = store.habits
        val walk = habits.save(Habit(name = "Morning walk", color = green, created = today.minusDays(60)))
        val water = habits.save(Habit(name = "Drink water", color = blue, target = 8, created = today.minusDays(60)))
        val read = habits.save(Habit(name = "Read 20 pages", color = purple, created = today.minusDays(60)))
        for (d in 0L until 12) habits.set(walk, today.minusDays(d), 1)
        for (d in 1L..4) habits.set(water, today.minusDays(d), 8)
        habits.set(water, today, 5)
        for (d in 1L..9) habits.set(read, today.minusDays(d), 1)
        habits.reload()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    @Test fun shots() {
        Locale.setDefault(Locale.UK)
        val app = RuntimeEnvironment.getApplication()
        seed(app)
        val manager = AppWidgetManager.getInstance(app)
        val shadow = shadowOf(manager)
        val density = app.resources.displayMetrics.density
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()

        for (s in specs) {
            val w = (s.widthDp * density).toInt()
            val h = (s.heightDp * density).toInt()

            // Placing the widget runs the receiver's onUpdate, which hands the drawing to a
            // coroutine (goAsync). Let that finish before drawing again, or the two race.
            val id = shadow.createWidget(s.receiver, androidx.glance.appwidget.R.layout.glance_default_loading_layout)
            Thread.sleep(300)
            idle()
            val views: RemoteViews = runBlocking {
                s.widget.compose(app, size = DpSize(s.widthDp.dp, s.heightDp.dp))
            }
            manager.updateAppWidget(id, views)
            idle()
            capture(activity, shadow.getViewFor(id), w, h, "widget-${s.name}-placed")

            // Applied through RemoteViews, so a view class the launcher would refuse fails here too.
            val preview = RemoteViews(app.packageName, s.layout).apply(activity, FrameLayout(activity))
            capture(activity, preview, w, h, "widget-${s.name}-preview-layout")
            File("build/outputs/roborazzi/widget-${s.name}-preview-layout.json").writeText(geometry(preview))

            val image = ImageView(activity).apply { setImageDrawable(ContextCompat.getDrawable(activity, s.image)) }
            capture(activity, image, w, h, "widget-${s.name}-preview-image")
        }

        // The month at a size roomy enough for event chips in its days, which the previews never show.
        val big = runBlocking { MonthWidget().compose(app, size = DpSize(320.dp, 460.dp)) }
        val bigId = shadow.createWidget(MonthWidgetReceiver::class.java, androidx.glance.appwidget.R.layout.glance_default_loading_layout)
        Thread.sleep(300)
        idle()
        manager.updateAppWidget(bigId, big)
        idle()
        capture(activity, shadow.getViewFor(bigId), (320 * density).toInt(), (460 * density).toInt(), "widget-month-large-placed")
    }

    /**
     * The laid-out preview, view by view in the XML's order: bounds in dp and, for text, each
     * line as drawn (ellipsis included) with its start and baseline. tools/widget_preview_images.py
     * turns this into the preview images, so they match the preview layout.
     */
    private fun geometry(root: View): String {
        val d = root.resources.displayMetrics.density
        val out = StringBuilder("[")
        val at = IntArray(2)
        val origin = IntArray(2).also { root.getLocationInWindow(it) }
        fun num(px: Float) = "%.2f".format(Locale.ROOT, px / d)
        fun walk(v: View) {
            v.getLocationInWindow(at)
            val x = (at[0] - origin[0]).toFloat()
            val y = (at[1] - origin[1]).toFloat()
            if (out.length > 1) out.append(",")
            out.append("{\"x\":${num(x)},\"y\":${num(y)},\"w\":${num(v.width.toFloat())},\"h\":${num(v.height.toFloat())}")
            if (v is TextView && v.layout != null) {
                val l = v.layout
                out.append(",\"size\":${num(v.textSize)},\"lines\":[")
                for (n in 0 until l.lineCount) {
                    var text = v.text.subSequence(l.getLineStart(n), l.getLineEnd(n)).toString().trimEnd('\n')
                    if (l.getEllipsisCount(n) > 0) text = text.substring(0, l.getEllipsisStart(n)) + "…"
                    if (n > 0) out.append(",")
                    val left = x + v.totalPaddingLeft + l.getLineLeft(n)
                    val base = y + v.totalPaddingTop + l.getLineBaseline(n)
                    out.append("{\"text\":\"${text.replace("\\", "\\\\").replace("\"", "\\\"")}\",\"x\":${num(left)},\"base\":${num(base)}}")
                }
                out.append("]")
            }
            out.append("}")
            if (v is ViewGroup) for (k in 0 until v.childCount) walk(v.getChildAt(k))
        }
        walk(root)
        return out.append("]").toString()
    }

    private fun capture(activity: Activity, view: View, w: Int, h: Int, name: String) {
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        val pad = (16 * activity.resources.displayMetrics.density).toInt()
        val frame = LinearLayout(activity).apply {
            setBackgroundColor(Color.rgb(0x9E, 0x9E, 0x9E))
            setPadding(pad, pad, pad, pad)
            addView(view, LinearLayout.LayoutParams(w, h))
        }
        activity.setContentView(frame, android.view.ViewGroup.LayoutParams(w + 2 * pad, h + 2 * pad))
        idle()
        frame.captureRoboImage("build/outputs/roborazzi/$name.png")
    }
}
