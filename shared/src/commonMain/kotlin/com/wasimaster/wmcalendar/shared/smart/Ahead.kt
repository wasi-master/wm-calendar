package com.wasimaster.wmcalendar.shared.smart

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Travel
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.KeyValueStore
import com.wasimaster.wmcalendar.shared.Prefs
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.weather.Place
import com.wasimaster.wmcalendar.shared.weather.Weather
import com.wasimaster.wmsuite.time.plusDays
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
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
import kotlin.time.Instant

/** A GET of [url] that returns the body, or null (or a throw) for a failure: no network, an error page. */
typealias Fetch = suspend (url: String) -> String?

private val client by lazy { HttpClient() }

/** A [Fetch] over Ktor, with whatever engine the platform brings. Open-Meteo answers browsers directly. */
val ktorFetch: Fetch = { url ->
    withTimeout(20_000L) {
        val r = client.get(url)
        if (r.status.isSuccess()) r.bodyAsText() else null
    }
}

/** [s] percent-encoded for a URL's query or a mailto: field: everything but letters, digits and -._~ as UTF-8 bytes. */
fun urlEncode(s: String): String {
    val hex = "0123456789ABCDEF"
    val out = StringBuilder(s.length + 8)
    for (b in s.encodeToByteArray()) {
        val c = b.toInt() and 0xFF
        val ch = c.toChar()
        if (c < 0x80 && (ch.isLetterOrDigit() || ch == '-' || ch == '.' || ch == '_' || ch == '~')) out.append(ch)
        else out.append('%').append(hex[c shr 4]).append(hex[c and 0xF])
    }
    return out.toString()
}

/** [x] with exactly [digits] decimals and a point, whatever the language: 0.0005 as "0.00050", never "5.0E-4". */
internal fun fixed(x: Double, digits: Int): String {
    var f = 1L
    repeat(digits) { f *= 10 }
    val n = (abs(x) * f).roundToLong()
    val sign = if (x < 0 && n != 0L) "-" else ""
    return if (digits == 0) "$sign$n" else "$sign${n / f}.${(n % f).toString().padStart(digits, '0')}"
}

/** What the weather will be at an event's place in the hour it starts. */
data class Forecast(val code: Int, val celsius: Double, val rain: Int?) {
    /** The phone's picture for the weather code. */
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

    /** "28°" in the chosen unit. */
    fun temp(fahrenheit: Boolean): String = if (fahrenheit) "${(celsius * 9 / 5 + 32).roundToInt()}°" else "${celsius.roundToInt()}°"
}

/**
 * Where events are, worked out ahead of their reminders: the places written in the next two
 * days' events, found on the map, and the forecast for the hour each starts. Reminders are
 * planned without the network, so whatever they show is looked up here first and kept in the
 * host's key-value store under "cache.geo." and "cache.wx.", which a settings file should leave out.
 *
 * The phone runs [run] from WorkManager after changes; off the phone the services run it after
 * a sync or a change, and on a timer, then plan the reminders again so they pick it up.
 */
object Ahead {
    const val GEO = "cache.geo."
    const val WX = "cache.wx."

    /** A place's coordinates: written in it, or found earlier by a lookup. Never looks anything up. */
    fun point(kv: KeyValueStore, location: String): Travel.Point? {
        val text = location.trim()
        if (text.isEmpty()) return null
        Travel.parse(text)?.let { return it }
        val kept = kv.get(GEO + key(text)) ?: return null
        return Travel.parse(kept)
    }

    /** Where the day starts, when the person set it. */
    fun home(prefs: Prefs): Travel.Point? = Place.decode(prefs[S.homePlace])?.let { Travel.Point(it.lat, it.lon) }

    private fun key(text: String) = text.lowercase().replace(Regex("\\s+"), " ")

    /** Whether anything here is wanted at all. */
    fun wanted(prefs: Prefs): Boolean = prefs[S.venueWeather] || (prefs[S.leaveBy] && prefs[S.placeLookup])

    /** The next two days' timed events that have a place. Reads the store on the calling thread. */
    fun upcoming(store: CalendarStore, zone: TimeZone, now: Instant = Clock.System.now()): List<Instance> {
        val today = now.toLocalDateTime(zone).date
        return store.queryInstances(DayRange(today, today.plusDays(2)), zone)
            .filter { !it.allDay && !it.isTask && it.location.isNotBlank() && it.end > now }
    }

    /** Looks up the places and forecasts the next two days need. Safe to run often; a failed lookup is tried again next time. */
    suspend fun run(store: CalendarStore, prefs: Prefs, kv: KeyValueStore, zone: TimeZone, fetch: Fetch = ktorFetch) {
        if (!wanted(prefs)) return
        val events = withContext(IoDispatcher) { upcoming(store, zone) }
        if (prefs[S.placeLookup] && (prefs[S.leaveBy] || prefs[S.venueWeather])) {
            for (text in events.map { it.location.trim() }.distinct()) {
                if (Travel.parse(text) != null || kv.get(GEO + key(text)) != null) continue
                // The first place the search finds; "none" so a place it cannot find is not asked again.
                // A search that failed (no network, a server error) found nothing either way, and
                // is asked again next time rather than written off for good.
                val found = search(text) ?: continue
                kv.put(GEO + key(text), found.firstOrNull()?.let { coords(it.lat, it.lon) } ?: "none")
            }
        }
        if (prefs[S.venueWeather]) {
            val fallback = Place.decode(prefs[S.weatherPlace])?.let { Travel.Point(it.lat, it.lon) }
            val before = kv.keys().filter { it.startsWith(WX) }.associateWith { kv.get(it) }
            val next = HashMap<String, String>()
            // One forecast per place, however many events are there.
            val fetched = HashMap<Travel.Point, String?>()
            for (i in events) {
                val at = point(kv, i.location) ?: fallback ?: continue
                val text = fetched.getOrPut(at) { fetchForecast(at, fetch) }
                // A forecast that could not be fetched now keeps the one fetched before.
                (text?.let { hourAt(it, i.start) } ?: before[WX + lineKey(i)])?.let { next[WX + lineKey(i)] = it }
            }
            for (k in before.keys) if (k !in next) kv.put(k, null)
            for ((k, v) in next) kv.put(k, v)
        }
    }

    private fun lineKey(i: Instance) = "${i.masterId}|${i.key.occurrence}"

    /** The kept forecast for [i]'s hour. */
    fun forecast(kv: KeyValueStore, i: Instance): Forecast? =
        kv.get(WX + lineKey(i))?.split('|')?.takeIf { it.size == 3 }
            ?.let { Forecast(it[0].toIntOrNull() ?: return null, it[1].toDoubleOrNull()?.takeIf { t -> t.isFinite() } ?: return null, it[2].toIntOrNull()) }

    /** Places by name, from the weather's geocoder; null when the search itself failed. */
    suspend fun search(name: String): List<Place>? = try {
        Weather.search(name)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Coordinates as Travel.parse reads them, with a point and five decimals. */
    internal fun coords(lat: Double, lon: Double) = fixed(lat, 5) + "," + fixed(lon, 5)

    /**
     * Three days of hourly forecast at [at], with times in UTC: the machine's zone id is not always
     * one the service knows, and UTC hours are each there once, whatever the clocks do.
     */
    private suspend fun fetchForecast(at: Travel.Point, fetch: Fetch): String? {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=" + fixed(at.lat, 3) + "&longitude=" + fixed(at.lon, 3) +
            "&hourly=weather_code,temperature_2m,precipitation_probability&timezone=GMT" +
            // UTC days: one more, so the third local day is all there west of Greenwich too.
            "&forecast_days=4"
        return try { fetch(url) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
    }

    /** From a forecast, the hour [start] falls in, as kept: weather code, °C, chance of rain. */
    internal fun hourAt(text: String, start: Instant): String? = runCatching {
        val hourly = (Json.parseToJsonElement(text) as? JsonObject)?.get("hourly") as? JsonObject ?: return null
        val times = (hourly["time"] as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull } ?: return null
        val utc = start.toLocalDateTime(TimeZone.UTC)
        val want = LocalDateTime(utc.date, LocalTime(utc.hour, 0)).toString().take(16)
        val idx = times.indexOfFirst { it == want }.takeIf { it >= 0 } ?: return null
        fun num(k: String) = ((hourly[k] as? JsonArray)?.getOrNull(idx) as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }
        val code = num("weather_code")?.roundToInt() ?: return null
        val temp = num("temperature_2m") ?: return null
        val rain = num("precipitation_probability")?.roundToInt()
        "$code|$temp|${rain ?: ""}"
    }.getOrNull()
}
