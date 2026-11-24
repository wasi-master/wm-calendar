package com.wasimaster.wmcalendar.smart

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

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

    /** Asks for a look ahead soon; repeated asks while one waits are folded into it. */
    fun soon(context: Context) {
        if (!wanted(context)) return
        val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "ahead", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<AheadWorker>().setInitialDelay(20, TimeUnit.SECONDS).setConstraints(net).build(),
        )
    }

    /** The next two days' timed events that have a place. */
    fun upcoming(context: Context, zone: ZoneId = ZoneId.systemDefault()): List<Instance> {
        val today = LocalDateTime.now().toLocalDate()
        return Wiring.store(context).queryInstances(DayRange(today, today.plusDays(2)), zone)
            .filter { !it.allDay && !it.isTask && it.location.isNotBlank() && it.end.isAfter(java.time.Instant.now()) }
    }

    suspend fun run(context: Context) = withContext(Dispatchers.IO) {
        val p = Wiring.prefs(context)
        val events = upcoming(context)
        val g = geo(context)
        if (p[S.placeLookup] && (p[S.leaveBy] || p[S.venueWeather])) {
            for (text in events.map { it.location.trim() }.distinct()) {
                if (Travel.parse(text) != null || g.contains(key(text))) continue
                // The first place the search finds; "none" so a place it cannot find is not asked again.
                val hit = runCatching { Weather.search(text).firstOrNull() }.getOrNull()
                g.edit().putString(key(text), hit?.let { "${it.lat},${it.lon}" } ?: "none").apply()
            }
        }
        if (p[S.venueWeather]) {
            val fallback = Place.decode(p[S.weatherPlace])?.let { Travel.Point(it.lat, it.lon) }
            val w = wx(context).edit().clear()
            for (i in events) {
                val at = point(context, i.location) ?: fallback ?: continue
                hour(at, i.startLocal)?.let { w.putString(lineKey(i), it) }
            }
            w.apply()
        }
        Reminders.rearm(context, "ahead")
    }

    private fun lineKey(i: Instance) = "${i.masterId}|${i.key.occurrence}"

    /** The kept forecast for [i]'s hour: weather code, °C, chance of rain. */
    fun forecast(context: Context, i: Instance): Triple<Int, Double, Int?>? =
        wx(context).getString(lineKey(i), null)?.split('|')?.takeIf { it.size == 3 }?.let { Triple(it[0].toIntOrNull() ?: return null, it[1].toDoubleOrNull() ?: return null, it[2].toIntOrNull()) }

    private fun hour(at: Travel.Point, local: LocalDateTime): String? {
        val url = "https://api.open-meteo.com/v1/forecast".toHttpUrl().newBuilder()
            .addQueryParameter("latitude", "%.3f".format(java.util.Locale.ROOT, at.lat))
            .addQueryParameter("longitude", "%.3f".format(java.util.Locale.ROOT, at.lon))
            .addQueryParameter("hourly", "weather_code,temperature_2m,precipitation_probability")
            .addQueryParameter("timezone", ZoneId.systemDefault().id)
            .addQueryParameter("forecast_days", "3").build()
        return runCatching {
            client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) return null
                val hourly = Json.parseToJsonElement(r.body.string()).jsonObject["hourly"]?.jsonObject ?: return null
                val times = (hourly["time"] as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull } ?: return null
                val want = local.truncatedTo(ChronoUnit.HOURS).toString().take(16)
                val idx = times.indexOfFirst { it == want }.takeIf { it >= 0 } ?: return null
                val code = ((hourly["weather_code"] as? JsonArray)?.getOrNull(idx) as? JsonPrimitive)?.intOrNull ?: return null
                val temp = ((hourly["temperature_2m"] as? JsonArray)?.getOrNull(idx) as? JsonPrimitive)?.doubleOrNull ?: return null
                val rain = ((hourly["precipitation_probability"] as? JsonArray)?.getOrNull(idx) as? JsonPrimitive)?.intOrNull
                "$code|$temp|${rain ?: ""}"
            }
        }.getOrNull()
    }
}

class AheadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        Ahead.run(applicationContext)
        return Result.success()
    }
}
