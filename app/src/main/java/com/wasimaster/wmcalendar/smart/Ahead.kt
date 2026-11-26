package com.wasimaster.wmcalendar.smart

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.wasimaster.wmcalendar.BuildConfig
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Travel
import com.wasimaster.wmcalendar.reminders.Reminders
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.weather.Place
import com.wasimaster.wmcalendar.weather.Weather
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toKotlinLocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlin.time.toJavaInstant

/**
 * Where events are, worked out ahead of their reminders: the places written in the next two
 * days' events, found on the map, and the forecast for the hour each starts. Reminders are
 * planned without the network, so whatever they show is looked up here first and kept.
 */
object Ahead {
    private fun geo(context: Context) = context.getSharedPreferences("geo", Context.MODE_PRIVATE)
    private fun wx(context: Context) = context.getSharedPreferences("venue_weather", Context.MODE_PRIVATE)
    private val client by lazy { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build() }

    /** A place's coordinates: written in it, or found earlier by a lookup. Never looks anything up. */
    fun point(context: Context, location: String): Travel.Point? {
        val text = location.trim()
        if (text.isEmpty()) return null
        Travel.parse(text)?.let { return it }
        val kept = geo(context).getString(key(text), null) ?: return null
        return Travel.parse(kept)
    }

    /** The day's start, when the person set one. */
    fun home(context: Context): Travel.Point? = Place.decode(Wiring.prefs(context)[S.homePlace])?.let { Travel.Point(it.lat, it.lon) }

    private fun key(text: String) = text.lowercase().replace(Regex("\\s+"), " ")

    /** Whether anything here is wanted at all. */
    fun wanted(context: Context): Boolean {
        val p = Wiring.prefs(context)
        return !BuildConfig.OFFLINE && (p[S.venueWeather] || (p[S.leaveBy] && p[S.placeLookup]))
    }

    /**
     * Asks for a look ahead soon; repeated asks while one waits are folded into it. Called off the
     * main thread: it reads WorkManager's state.
     */
    @Synchronized
    fun soon(context: Context) {
        if (!wanted(context)) return
        val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val wm = WorkManager.getInstance(context)
        val states = runCatching { wm.getWorkInfosForUniqueWork("ahead").get(5, TimeUnit.SECONDS).map { it.state } }.getOrDefault(emptyList())
        wm.enqueueUniqueWork(
            "ahead", policy(states),
            OneTimeWorkRequestBuilder<AheadWorker>().setInitialDelay(20, TimeUnit.SECONDS).setConstraints(net).build(),
        )
    }

    /**
     * KEEP alone missed a change made while a look was running (it had read the events already)
     * until the next ask. So a running look gets one more after it; one already waiting, to run
     * or after a running one, takes every later ask in, and repeated asks never chain more.
     */
    internal fun policy(states: List<WorkInfo.State>): ExistingWorkPolicy =
        if (WorkInfo.State.RUNNING in states && states.none { it == WorkInfo.State.ENQUEUED || it == WorkInfo.State.BLOCKED }) ExistingWorkPolicy.APPEND_OR_REPLACE
        else ExistingWorkPolicy.KEEP

    /** The next two days' timed events that have a place. */
    fun upcoming(context: Context, zone: TimeZone = TimeZone.currentSystemDefault()): List<Instance> {
        val today = LocalDateTime.now().toLocalDate()
        return Wiring.store(context).queryInstances(DayRange(today.toKotlinLocalDate(), today.plusDays(2).toKotlinLocalDate()), zone)
            .filter { !it.allDay && !it.isTask && it.location.isNotBlank() && it.end > kotlin.time.Clock.System.now() }
    }

    suspend fun run(context: Context) = withContext(Dispatchers.IO) {
        val p = Wiring.prefs(context)
        val events = upcoming(context)
        val g = geo(context)
        if (p[S.placeLookup] && (p[S.leaveBy] || p[S.venueWeather])) {
            for (text in events.map { it.location.trim() }.distinct()) {
                if (Travel.parse(text) != null || g.contains(key(text))) continue
                // The first place the search finds; "none" so a place it cannot find is not asked again.
                // A search that failed (no network, a server error) found nothing either way, and
                // is asked again next time rather than written off for good.
                val found = runCatching { Weather.search(text) }.getOrNull() ?: continue
                g.edit().putString(key(text), found.firstOrNull()?.let { coords(it.lat, it.lon) } ?: "none").apply()
            }
        }
        if (p[S.venueWeather]) {
            val fallback = Place.decode(p[S.weatherPlace])?.let { Travel.Point(it.lat, it.lon) }
            val kept = wx(context).all
            val w = wx(context).edit().clear()
            // One forecast per place, however many events are there.
            val fetched = HashMap<Travel.Point, String?>()
            for (i in events) {
                val at = point(context, i.location) ?: fallback ?: continue
                val text = fetched.getOrPut(at) { fetch(at) }
                // A forecast that could not be fetched now keeps the one fetched before.
                (text?.let { hourAt(it, i.start.toJavaInstant()) } ?: kept[lineKey(i)] as? String)?.let { w.putString(lineKey(i), it) }
            }
            w.apply()
        }
        Reminders.rearm(context, "ahead")
    }

    private fun lineKey(i: Instance) = "${i.masterId}|${i.key.occurrence}"

    /** The kept forecast for [i]'s hour: weather code, °C, chance of rain. */
    fun forecast(context: Context, i: Instance): Triple<Int, Double, Int?>? =
        wx(context).getString(lineKey(i), null)?.split('|')?.takeIf { it.size == 3 }
            ?.let { Triple(it[0].toIntOrNull() ?: return null, it[1].toDoubleOrNull()?.takeIf { t -> t.isFinite() } ?: return null, it[2].toIntOrNull()) }

    /**
     * Coordinates as Travel.parse reads them. Double's own text turns 0.0005 into "5.0E-4",
     * which it does not, and a place near the equator or the Greenwich line would be lost.
     */
    internal fun coords(lat: Double, lon: Double) = "%.5f,%.5f".format(java.util.Locale.ROOT, lat, lon)

    /**
     * Three days of hourly forecast at [at], with times in UTC: the phone's zone id is not always
     * one the service knows, and UTC hours are each there once, whatever the clocks do.
     */
    private fun fetch(at: Travel.Point): String? {
        val url = "https://api.open-meteo.com/v1/forecast".toHttpUrl().newBuilder()
            .addQueryParameter("latitude", "%.3f".format(java.util.Locale.ROOT, at.lat))
            .addQueryParameter("longitude", "%.3f".format(java.util.Locale.ROOT, at.lon))
            .addQueryParameter("hourly", "weather_code,temperature_2m,precipitation_probability")
            .addQueryParameter("timezone", "GMT")
            // UTC days: one more, so the third local day is all there west of Greenwich too.
            .addQueryParameter("forecast_days", "4").build()
        return runCatching {
            client.newCall(Request.Builder().url(url).build()).execute().use { r -> if (r.isSuccessful) r.body.string() else null }
        }.getOrNull()
    }

    /** From a forecast [fetch] got, the hour [start] falls in, as kept: weather code, °C, chance of rain. */
    internal fun hourAt(text: String, start: Instant): String? = runCatching {
        val hourly = (Json.parseToJsonElement(text) as? JsonObject)?.get("hourly") as? JsonObject ?: return null
        val times = (hourly["time"] as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull } ?: return null
        val want = LocalDateTime.ofInstant(start, ZoneOffset.UTC).truncatedTo(ChronoUnit.HOURS).toString().take(16)
        val idx = times.indexOfFirst { it == want }.takeIf { it >= 0 } ?: return null
        fun num(k: String) = ((hourly[k] as? JsonArray)?.getOrNull(idx) as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }
        val code = num("weather_code")?.roundToInt() ?: return null
        val temp = num("temperature_2m") ?: return null
        val rain = num("precipitation_probability")?.roundToInt()
        "$code|$temp|${rain ?: ""}"
    }.getOrNull()
}

class AheadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // A failure would fail the look queued after this one (APPEND) with it.
        runCatching { Ahead.run(applicationContext) }.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
        return Result.success()
    }
}
