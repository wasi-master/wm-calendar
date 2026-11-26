package com.wasimaster.wmcalendar.shared.smart

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.AlertLevel
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.DueAlarm
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Meetings
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.Status
import com.wasimaster.wmcalendar.engine.Travel
import com.wasimaster.wmcalendar.engine.Wake
import com.wasimaster.wmcalendar.shared.KeyValueStore
import com.wasimaster.wmcalendar.shared.Prefs
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.common.Fmt
import com.wasimaster.wmcalendar.shared.ui.editor.weekendOf
import com.wasimaster.wmsuite.time.plusDays
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * The reminders WM Calendar adds of its own (when to leave, the wake-up) and what it adds to
 * every reminder (Join, Dial in, Running late, the weather where the event is), as plain
 * functions for the reminder service. The places and forecasts come from what [Ahead] kept;
 * nothing here reaches the network.
 */
object Plans {
    /** The key prefixes of the reminders made here, so the service can tell them apart. */
    const val LEAVE = "leave|"
    const val WAKE = "wake|"

    /** A button on a reminder's notice. [id] is what [com.wasimaster.wmcalendar.shared.NoticeButton.id] should carry. */
    sealed interface Action {
        val id: String
        val label: String

        /** Opens [url], the meeting's video link. */
        data class Join(val url: String, override val label: String) : Action {
            override val id: String get() = "join"
        }

        /** Dials in: [tel] is a tel: address with the PIN after pauses. Where nothing can dial, the service can copy it. */
        data class Dial(val tel: String) : Action {
            override val id: String get() = "dial"
            override val label: String get() = "Dial in"
        }

        /** Running late by [minutes]: the service calls [Late.shift] for the reminder's occurrence. */
        data class Late(val minutes: Int) : Action {
            override val id: String get() = "late"
            override val label: String get() = "Late $minutes min"
        }
    }

    /** What a reminder's notice says beyond its title, and its buttons in order. */
    data class Extras(val lines: List<String> = emptyList(), val actions: List<Action> = emptyList())

    fun mode(prefs: Prefs): Travel.Mode = runCatching { Travel.Mode.valueOf(prefs[S.travelMode]) }.getOrDefault(Travel.Mode.CAR)

    /** The trip to [target]: where from (the event before it, or null for home), how long, and where to. Null when there is nowhere known to start or no trip to make. */
    fun trip(kv: KeyValueStore, prefs: Prefs, day: List<Instance>, target: Instance): Triple<Instance?, Duration, Travel.Point>? {
        val to = Ahead.point(kv, target.location) ?: return null
        val (from, prev) = Travel.origin(day, target, { Ahead.point(kv, it.location) }, Ahead.home(prefs)) ?: return null
        val d = Travel.duration(from, to, mode(prefs))
        return if (d == Duration.ZERO) null else Triple(prev, d, to)
    }

    /**
     * For the reminder ledger: the reminders no event's alarm asks for, firing between [from]
     * and [to]. [instances] are the occurrences of those days, as the ledger read them.
     */
    fun extra(kv: KeyValueStore, prefs: Prefs, instances: List<Instance>, from: Instant, to: Instant, zone: TimeZone): List<DueAlarm> {
        val out = ArrayList<DueAlarm>()
        val byDay = instances.groupBy { it.startDay }
        if (prefs[S.leaveBy]) {
            val buffer = prefs[S.travelBuffer].minutes
            for (i in instances) {
                if (i.allDay || i.isTask || i.location.isBlank() || !i.busy || i.status == Status.CANCELLED || i.selfPartstat == Partstat.DECLINED) continue
                if (i.start < from || i.start > to + 6.hours) continue
                val (_, d, _) = trip(kv, prefs, byDay[i.startDay].orEmpty(), i) ?: continue
                val fire = Travel.leaveAt(i.start, d, buffer)
                out += DueAlarm(
                    LEAVE + i.masterId + "|" + i.key.occurrence, i.itemId, i.masterId, i.key.occurrence,
                    "Time to leave for " + i.title.ifBlank { "(No title)" }, i.location,
                    i.start, i.end, false, fire, AlertLevel.NOTIFY, i.collectionId, i.color, (d + buffer).inWholeMinutes.toInt(),
                )
            }
        }
        if (prefs[S.wake]) {
            val lead = prefs[S.wakeLead].minutes
            val latestMinutes = prefs[S.wakeLatest].coerceIn(0, 1439)
            val latest = LocalTime(latestMinutes / 60, latestMinutes % 60)
            val weekend = weekendOf(prefs)
            var day = from.toLocalDateTime(zone).date
            val last = to.toLocalDateTime(zone).date
            while (day <= last) {
                if (prefs[S.wakeDays] == "all" || day.dayOfWeek !in weekend) {
                    Wake.plan(day, byDay[day].orEmpty(), lead, latest, zone = zone)?.let { w ->
                        val f = w.first
                        out += DueAlarm(
                            WAKE + day, f.itemId, f.masterId, f.key.occurrence,
                            "Good morning: " + f.title.ifBlank { "(No title)" } + " at " + Fmt.time(f.startLocal.time),
                            f.location, f.start, f.end, false, w.at.toInstant(zone), AlertLevel.ALARM, f.collectionId, f.color, lead.inWholeMinutes.toInt(),
                        )
                    }
                }
                day = day.plusDays(1)
            }
        }
        return out
    }

    /**
     * For the notice of reminder [a]: the trip, the weather, and the buttons the settings ask
     * for. Reads the store on the calling thread.
     */
    fun notes(store: CalendarStore, prefs: Prefs, kv: KeyValueStore, a: DueAlarm, zone: TimeZone, now: Instant): Extras {
        if (a.key.startsWith(WAKE)) return Extras()
        val item = store.itemNow(a.itemId) ?: return Extras()
        // The day the occurrence is on here. Its occurrence time is the series' own wall time,
        // which for one moved to another day, or kept in another zone, names a different day.
        val onDay = DayRange.of(a.start.toLocalDateTime(zone).date)
        val dayList by lazy { store.queryInstances(onDay, zone) }
        val lines = ArrayList<String>()
        val actions = ArrayList<Action>()
        if (a.key.startsWith(LEAVE)) {
            dayList.firstOrNull { it.masterId == a.masterId && it.key.occurrence == a.occurrence }?.let { target ->
                trip(kv, prefs, dayList, target)?.let { (prev, d, _) ->
                    val modeWord = when (mode(prefs)) {
                        Travel.Mode.WALK -> "on foot"
                        Travel.Mode.BIKE -> "by bike"
                        Travel.Mode.TRANSIT -> "by bus or train"
                        Travel.Mode.CAR -> "by car"
                    }
                    lines += "${d.inWholeMinutes} min $modeWord, to be there ${prefs[S.travelBuffer]} min early, " +
                        (prev?.let { "from ${it.title}" } ?: "from where you start the day")
                }
            }
        }
        if (prefs[S.venueWeather] && !a.allDay) {
            dayList.firstOrNull { it.masterId == a.masterId && it.key.occurrence == a.occurrence }?.let { Ahead.forecast(kv, it) }?.let { f ->
                lines += "${f.icon} ${f.temp(prefs[S.weatherUnit] == "F")} at ${Fmt.time(a.start.toLocalDateTime(zone).time)}" +
                    (f.rain?.takeIf { it >= 20 }?.let { " · $it% rain" } ?: "")
            }
        }
        if (prefs[S.joinButtons]) {
            val way = Meetings.find(item)
            way.join?.let { link -> actions += Action.Join(link, way.service?.let { "Join $it" } ?: "Join") }
            way.dial?.let { tel -> actions += Action.Dial(tel) }
        }
        if (prefs[S.lateButton] && !a.allDay && a.end > now) {
            // Late comes second: the way into the meeting is what most people reach for first.
            actions.add(minOf(1, actions.size), Action.Late(prefs[S.lateMinutes]))
        }
        return Extras(lines, actions)
    }
}
