package com.wasimaster.wmcalendar.weather

import android.content.Context
import com.wasimaster.wmcalendar.BuildConfig
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.settings.S
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** One day's forecast. Temperatures in °C; shown in the unit the person chose. */
data class DayWeather(val date: LocalDate, val code: Int, val max: Double, val min: Double, val rain: Int?) {
    val icon: String
        get() = when (code) {
            0 -> "☀️"
            1 -> "🌤️"
            2 -> "⛅"
            3 -> "☁️"
            45, 48 -> "🌫️"
            in 51..57 -> "🌦️"
            in 61..67, in 80..82 -> "🌧️"
            in 71..77, 85, 86 -> "🌨️"
            in 95..99 -> "⛈️"
            else -> "🌡️"
        }
}

/** A place picked by name, never the phone's location. */
data class Place(val name: String, val detail: String, val lat: Double, val lon: Double) {
    // A "|" in a name would split it into more than four parts, and decode would lose the place.
    fun encode() = "${name.replace('|', '/')}|${detail.replace('|', '/')}|$lat|$lon"

    companion object {
        fun decode(s: String): Place? = s.split('|').takeIf { it.size == 4 }?.let { Place(it[0], it[1], it[2].toDoubleOrNull() ?: return null, it[3].toDoubleOrNull() ?: return null) }
    }
}

/**
 * Sixteen days of forecast from Open-Meteo (free, no account, no key), for the one place the
 * person chose. Kept on the phone and fetched again after three hours; nothing is sent but
 * that place's coordinates.
 */
object Weather {
    private val client by lazy { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build() }
    private val _days = MutableStateFlow<Map<LocalDate, DayWeather>>(emptyMap())
    val days: StateFlow<Map<LocalDate, DayWeather>> = _days.asStateFlow()
    private const val STALE_MS = 3 * 3600_000L

    private fun cache(context: Context) = context.getSharedPreferences("weather", Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = !BuildConfig.OFFLINE && Wiring.prefs(context)[S.weather] && Place.decode(Wiring.prefs(context)[S.weatherPlace]) != null

    /** Loads what is kept, so cells show weather before any network. */
    fun load(context: Context) {
        val c = cache(context)
        val text = c.getString("json", null) ?: return
        // Another place's forecast, kept from before the place was changed, is not this one's.
        if (c.getString("place", null) != Wiring.prefs(context)[S.weatherPlace].let { Place.decode(it)?.encode() }) return
        runCatching { _days.value = parse(text) }
    }

    suspend fun refreshIfStale(context: Context, force: Boolean = false) = withContext(Dispatchers.IO) {
        if (!enabled(context)) {
            _days.value = emptyMap(); return@withContext
        }
        val place = Place.decode(Wiring.prefs(context)[S.weatherPlace]) ?: return@withContext
        val c = cache(context)
        val fresh = System.currentTimeMillis() - c.getLong("at", 0) < STALE_MS && c.getString("place", null) == place.encode()
        if (fresh && !force) {
            if (_days.value.isEmpty()) load(context); return@withContext
        }
        val url = "https://api.open-meteo.com/v1/forecast".toHttpUrl().newBuilder()
            .addQueryParameter("latitude", "%.3f".format(java.util.Locale.ROOT, place.lat))
            .addQueryParameter("longitude", "%.3f".format(java.util.Locale.ROOT, place.lon))
            .addQueryParameter("daily", "weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max")
            .addQueryParameter("timezone", "auto").addQueryParameter("forecast_days", "16").build()
        // The kept forecast was for another place: it is not shown while this one's is fetched.
        if (c.getString("place", null) != place.encode()) _days.value = emptyMap()
        runCatching {
            client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (!r.isSuccessful) return@runCatching
                val text = r.body.string()
                val parsed = parse(text)
                // An answer with no days in it is not kept over a forecast that has some.
                if (parsed.isEmpty()) return@runCatching
                _days.value = parsed
                c.edit().putString("json", text).putLong("at", System.currentTimeMillis()).putString("place", place.encode()).apply()
            }
        }
    }

    internal fun parse(text: String): Map<LocalDate, DayWeather> {
        val daily = (Json.parseToJsonElement(text) as? JsonObject)?.get("daily") as? JsonObject ?: return emptyMap()
        fun arr(k: String) = daily[k] as? JsonArray ?: JsonArray(emptyList())
        fun num(a: JsonArray, i: Int) = (a.getOrNull(i) as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }
        val codes = arr("weather_code"); val max = arr("temperature_2m_max"); val min = arr("temperature_2m_min"); val rain = arr("precipitation_probability_max")
        // By index into every array alike: a date that cannot be read is skipped without moving
        // the days after it onto their neighbours' numbers.
        return arr("time").mapIndexedNotNull { i, t ->
            val d = (t as? JsonPrimitive)?.contentOrNull?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@mapIndexedNotNull null
            val code = num(codes, i)?.roundToInt() ?: return@mapIndexedNotNull null
            // A day with no temperatures is left out rather than shown as 0°.
            d to DayWeather(d, code, num(max, i) ?: return@mapIndexedNotNull null, num(min, i) ?: return@mapIndexedNotNull null, num(rain, i)?.roundToInt())
        }.toMap()
    }

    /** Places by name, for the place picker. */
    suspend fun search(name: String): List<Place> = withContext(Dispatchers.IO) {
        val url = "https://geocoding-api.open-meteo.com/v1/search".toHttpUrl().newBuilder()
            // The tag's language, as Android's Locale.language still says "in" and "iw" for Indonesian and Hebrew.
            .addQueryParameter("name", name.trim()).addQueryParameter("count", "10").addQueryParameter("language", java.util.Locale.getDefault().toLanguageTag().substringBefore('-')).build()
        client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            // An error page is a failure, not "no place by that name", so a caller can try again later.
            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
            places(r.body.string())
        }
    }

    internal fun places(text: String): List<Place> {
        val root = Json.parseToJsonElement(text) as? JsonObject ?: return emptyList()
        return (root["results"] as? JsonArray ?: JsonArray(emptyList())).mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val n = (o["name"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val detail = listOfNotNull((o["admin1"] as? JsonPrimitive)?.contentOrNull, (o["country"] as? JsonPrimitive)?.contentOrNull).joinToString(", ")
            val lat = (o["latitude"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it in -90.0..90.0 } ?: return@mapNotNull null
            val lon = (o["longitude"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it in -180.0..180.0 } ?: return@mapNotNull null
            Place(n, detail, lat, lon)
        }
    }

    /** "28°" in the chosen unit. */
    fun temp(c: Double, fahrenheit: Boolean): String = if (fahrenheit) "${(c * 9 / 5 + 32).roundToInt()}°" else "${c.roundToInt()}°"
}
