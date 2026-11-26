package com.wasimaster.wmcalendar.smart

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.engine.AlertLevel
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.DueAlarm
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Meetings
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.Status
import com.wasimaster.wmcalendar.engine.Travel
import com.wasimaster.wmcalendar.engine.Wake
import com.wasimaster.wmcalendar.reminders.NoteExtras
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.weather.DayWeather
import com.wasimaster.wmcalendar.weather.Weather
import com.wasimaster.wmsuite.time.MIDNIGHT
import com.wasimaster.wmsuite.time.atZone
import com.wasimaster.wmsuite.time.isAfter
import com.wasimaster.wmsuite.time.isZero
import com.wasimaster.wmsuite.time.now
import com.wasimaster.wmsuite.time.ofHours
import com.wasimaster.wmsuite.time.ofMinutes
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.plusMinutes
import com.wasimaster.wmsuite.time.toEpochMilli
import com.wasimaster.wmsuite.time.toLocalDate
import com.wasimaster.wmsuite.time.toLocalTime
import com.wasimaster.wmsuite.time.toMinutes
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toJavaLocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.time.Duration
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * The reminders WM Calendar adds of its own (when to leave, the wake-up) and what it adds to
 * every reminder (Join, Dial in, Running late, the weather where the event is).
 */
object Plans {
    const val LEAVE = "leave|"
    const val WAKE = "wake|"
    private val timeFmt = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)

    fun mode(context: Context) = runCatching { Travel.Mode.valueOf(Wiring.prefs(context)[S.travelMode]) }.getOrDefault(Travel.Mode.CAR)

    /** The trip to [target]: where from, and how long. Null when there is nowhere known to start or no trip to make. */
    fun trip(context: Context, day: List<Instance>, target: Instance): Triple<Instance?, Duration, Travel.Point>? {
        val to = Ahead.point(context, target.location) ?: return null
        val (from, prev) = Travel.origin(day, target, { Ahead.point(context, it.location) }, Ahead.home(context)) ?: return null
        val d = Travel.duration(from, to, mode(context))
        return if (d.isZero) null else Triple(prev, d, to)
    }

    /** For the ledger: the reminders no event's alarm asks for. */
    fun extra(context: Context, instances: List<Instance>, from: Instant, to: Instant, zone: TimeZone): List<DueAlarm> {
        val p = Wiring.prefs(context)
        val out = ArrayList<DueAlarm>()
        val byDay = instances.groupBy { it.startDay }
        if (p[S.leaveBy]) {
            val buffer = Duration.ofMinutes(p[S.travelBuffer].toLong())
            for (i in instances) {
                if (i.allDay || i.isTask || i.location.isBlank() || !i.busy || i.status == Status.CANCELLED || i.selfPartstat == Partstat.DECLINED) continue
                if (i.start < from || i.start.isAfter(to.plus(Duration.ofHours(6)))) continue
                val (_, d, _) = trip(context, byDay[i.startDay].orEmpty(), i) ?: continue
                val fire = Travel.leaveAt(i.start, d, buffer)
                out += DueAlarm(
                    LEAVE + i.masterId + "|" + i.key.occurrence, i.itemId, i.masterId, i.key.occurrence,
                    context.getString(R.string.leave_title, i.title.ifBlank { context.getString(R.string.no_title) }), i.location,
                    i.start, i.end, false, fire, AlertLevel.NOTIFY, i.collectionId, i.color, (d.plus(buffer)).toMinutes().toInt(),
                )
            }
        }
        if (p[S.wake]) {
            val lead = Duration.ofMinutes(p[S.wakeLead].toLong())
            val latest = LocalTime.MIDNIGHT.plusMinutes(p[S.wakeLatest].toLong())
            val weekend = Looks.weekend(p)
            var day = from.atZone(zone).toLocalDate()
            val last = to.atZone(zone).toLocalDate()
            while (!day.isAfter(last)) {
                if (p[S.wakeDays] == "all" || day.dayOfWeek !in weekend) {
                    Wake.plan(day, byDay[day].orEmpty(), lead, latest, zone = zone)?.let { w ->
                        val f = w.first
                        out += DueAlarm(
                            WAKE + day, f.itemId, f.masterId, f.key.occurrence,
                            context.getString(R.string.wake_title, f.title.ifBlank { context.getString(R.string.no_title) }, f.startLocal.toLocalTime().toJavaLocalTime().format(timeFmt)),
                            f.location, f.start, f.end, false, w.at.atZone(zone).toInstant(), AlertLevel.ALARM, f.collectionId, f.color, lead.toMinutes().toInt(),
                        )
                    }
                }
                day = day.plusDays(1)
            }
        }
        return out
    }

    /** For the notification of reminder [a]. */
    fun notes(context: Context, a: DueAlarm): NoteExtras {
        if (a.key.startsWith(WAKE)) return NoteExtras()
        val p = Wiring.prefs(context)
        val store = Wiring.store(context)
        val item = store.itemNow(a.itemId) ?: return NoteExtras()
        val zone = TimeZone.currentSystemDefault()
        // The day the occurrence is on here. Its occurrence time is the series' own wall time,
        // which for one moved to another day, or kept in another zone, names a different day.
        val onDay = DayRange.of(a.start.atZone(zone).toLocalDate())
        val lines = ArrayList<String>()
        val actions = ArrayList<Pair<String, PendingIntent>>()
        val code = (a.key.hashCode() and 0x0fffffff) * 8
        if (a.key.startsWith(LEAVE)) {
            val dayList = store.queryInstances(onDay, zone)
            dayList.firstOrNull { it.masterId == a.masterId && it.key.occurrence == a.occurrence }?.let { target ->
                trip(context, dayList, target)?.let { (prev, d, _) ->
                    val modeWord = context.getString(when (mode(context)) { Travel.Mode.WALK -> R.string.c_walk; Travel.Mode.BIKE -> R.string.c_bike; Travel.Mode.TRANSIT -> R.string.c_transit; Travel.Mode.CAR -> R.string.c_car }).lowercase()
                    lines += context.getString(R.string.leave_text, d.toMinutes().toInt(), modeWord, p[S.travelBuffer]) + ", " +
                        (prev?.let { context.getString(R.string.leave_from, it.title) } ?: context.getString(R.string.leave_from_home))
                }
            }
        }
        if (p[S.venueWeather] && !a.allDay) {
            val wanted = store.queryInstances(onDay, zone).firstOrNull { it.masterId == a.masterId && it.key.occurrence == a.occurrence }
            wanted?.let { Ahead.forecast(context, it) }?.let { (wcode, temp, rain) ->
                val icon = DayWeather(a.occurrence.toLocalDate(), wcode, temp, temp, rain).icon
                lines += context.getString(R.string.venue_weather_line, icon, Weather.temp(temp, p[S.weatherUnit] == "F"), a.start.atZone(zone).toLocalTime().toJavaLocalTime().format(timeFmt)) +
                    (rain?.takeIf { it >= 20 }?.let { " · " + context.getString(R.string.weather_rain, it) } ?: "")
            }
        }
        if (p[S.joinButtons]) {
            val way = Meetings.find(item)
            way.join?.let { link ->
                val view = Intent(Intent.ACTION_VIEW, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                actions += context.getString(way.service?.let { R.string.join_service } ?: R.string.join_plain, way.service) to
                    PendingIntent.getActivity(context, code + 1, view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            }
            way.dial?.let { tel ->
                val dial = Intent(Intent.ACTION_DIAL, Uri.parse(tel)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                actions += context.getString(R.string.dial_in) to PendingIntent.getActivity(context, code + 2, dial, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            }
        }
        if (p[S.lateButton] && !a.allDay && a.end.isAfter(Clock.System.now())) {
            val m = p[S.lateMinutes]
            val late = Intent(context, LateActivity::class.java)
                .putExtra(LateActivity.EXTRA_MASTER, a.masterId).putExtra(LateActivity.EXTRA_OCCURRENCE, a.occurrence.toString())
                .putExtra(LateActivity.EXTRA_MINUTES, m).putExtra(LateActivity.EXTRA_NOTE, a.key).putExtra(LateActivity.EXTRA_START, a.start.toEpochMilli())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // Late comes second: the way into the meeting is what most people reach for first.
            actions.add(minOf(1, actions.size), context.getString(R.string.late_action, m) to
                PendingIntent.getActivity(context, code + 3, late, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        return NoteExtras(lines, actions)
    }
}
