package com.wasimaster.wmcalendar.shared.weather

import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.AppGraph
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmsuite.platform.localeTag
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Clock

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

/** A place picked by name, never the machine's location. Kept as the phone keeps it, so a settings file carries it. */
data class Place(val name: String, val detail: String, val lat: Double, val lon: Double) {
    // A "|" in a name would split it into more than four parts, and decode would lose the place.
    fun encode() = "${name.replace('|', '/')}|${detail.replace('|', '/')}|$lat|$lon"

    companion object {
        fun decode(s: String): Place? = s.split('|').takeIf { it.size == 4 }?.let { Place(it[0], it[1], it[2].toDoubleOrNull() ?: return null, it[3].toDoubleOrNull() ?: return null) }
    }
}

/**
 * Sixteen days of forecast from Open-Meteo (free, no account, no key), for the one place the
 * person chose. Kept in the calendar's database and fetched again after three hours; nothing
 * is sent but that place's coordinates. Open-Meteo answers browsers directly, so no proxy is
 * involved.
 */
object Weather {
    private val client by lazy { HttpClient() }
    private val _days = MutableStateFlow<Map<LocalDate, DayWeather>>(emptyMap())

    /** The forecast by day, for the grids to draw; empty when weather is off or not yet fetched. */
    val days: StateFlow<Map<LocalDate, DayWeather>> = _days.asStateFlow()

    private const val STALE_MS = 3 * 3600_000L
    private const val TIMEOUT_MS = 20_000L

    // The forecast's cache, in the store's meta table.
    private const val META_JSON = "weather_json"
    private const val META_AT = "weather_at"
    private const val META_PLACE = "weather_place"

    fun enabled(graph: AppGraph): Boolean = graph.prefs[S.weather] && Place.decode(graph.prefs[S.weatherPlace]) != null

    /** Loads what is kept, so cells show weather before any network. */
    fun load(graph: AppGraph) {
        runCatching {
            val store = graph.store
            val text = store.meta(META_JSON) ?: return
            // Another place's forecast, kept from before the place was changed, is not this one's.
            if (store.meta(META_PLACE) != Place.decode(graph.prefs[S.weatherPlace])?.encode()) return
            _days.value = parse(text)
        }
    }

    suspend fun refreshIfStale(graph: AppGraph, force: Boolean = false) {
        if (!enabled(graph)) {
            _days.value = emptyMap()
            return
        }
        val place = Place.decode(graph.prefs[S.weatherPlace]) ?: return
        val store = graph.store
        val (at, keptPlace) = withContext(IoDispatcher) { runCatching { store.meta(META_AT)?.toLongOrNull() to store.meta(META_PLACE) }.getOrDefault(null to null) }
        val now = Clock.System.now().toEpochMilliseconds()
        val fresh = now - (at ?: 0L) < STALE_MS && keptPlace == place.encode()
        if (fresh && !force) {
            if (_days.value.isEmpty()) withContext(IoDispatcher) { load(graph) }
            return
        }
        val url = "https://api.open-meteo.com/v1/forecast?latitude=${fixed3(place.lat)}&longitude=${fixed3(place.lon)}" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=auto&forecast_days=16"
        // The kept forecast was for another place: it is not shown while this one's is fetched.
        if (keptPlace != place.encode()) _days.value = emptyMap()
        runCatching {
            val text = withTimeout(TIMEOUT_MS) {
                val r = client.get(url)
                if (r.status.isSuccess()) r.bodyAsText() else null
            } ?: return@runCatching
            val parsed = parse(text)
            // An answer with no days in it is not kept over a forecast that has some.
            if (parsed.isEmpty()) return@runCatching
            _days.value = parsed
            withContext(IoDispatcher) {
                store.setMeta(META_JSON, text)
                store.setMeta(META_AT, Clock.System.now().toEpochMilliseconds().toString())
                store.setMeta(META_PLACE, place.encode())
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

    /** Places by name, for the place picker. Throws when the service could not be asked. */
    suspend fun search(name: String): List<Place> {
        val url = "https://geocoding-api.open-meteo.com/v1/search?name=" + name.trim().encodeURLParameter() +
            "&count=10&language=" + localeTag().substringBefore('-').ifEmpty { "en" }.encodeURLParameter()
        val text = withTimeout(TIMEOUT_MS) {
            val r = client.get(url)
            // An error page is a failure, not "no place by that name", so a caller can try again later.
            if (!r.status.isSuccess()) throw IllegalStateException("HTTP ${r.status.value}")
            r.bodyAsText()
        }
        return places(text)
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

    /** [d] with three decimals and a point whatever the language ("%.3f" in the root locale). */
    internal fun fixed3(d: Double): String {
        val thousandths = (d * 1000).roundToLong()
        val sign = if (thousandths < 0) "-" else ""
        val a = abs(thousandths)
        return sign + (a / 1000) + "." + (a % 1000).toString().padStart(3, '0')
    }
}
