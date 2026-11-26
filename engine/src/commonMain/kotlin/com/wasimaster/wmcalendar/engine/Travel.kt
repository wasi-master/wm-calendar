package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.time.*
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * When to set off for an event, worked out on the phone: the straight-line distance from where
 * the person will be, stretched for roads, at the speed of how they travel. No location is
 * read and no routing service is asked.
 */
object Travel {
    data class Point(val lat: Double, val lon: Double)

    enum class Mode(val kmh: Double, val stretch: Double) {
        WALK(4.8, 1.25), BIKE(15.0, 1.3), TRANSIT(20.0, 1.4), CAR(30.0, 1.35)
    }

    private val PAIR = Regex("""(-?\d{1,2}(?:\.\d+)?)\s*,\s*(-?\d{1,3}(?:\.\d+)?)""")

    /**
     * Coordinates written in a location: "23.8103, 90.4125", "geo:23.81,90.41", or a map link
     * holding "@23.81,90.41" or "q=23.81,90.41". Null for an address, which needs a lookup.
     */
    fun parse(text: String): Point? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val candidates = listOfNotNull(
            Regex("""geo:([^?\s]+)""").find(t)?.groupValues?.get(1),
            Regex("""@(-?\d[\d.]*,-?\d[\d.]*)""").find(t)?.groupValues?.get(1),
            Regex("""[?&](?:q|ll|query|destination)=(-?\d[\d.]*(?:%2C|,)-?\d[\d.]*)""").find(t)?.groupValues?.get(1)?.replace("%2C", ","),
            t.takeIf { PAIR.matchEntire(it) != null },
        )
        for (c in candidates) {
            val m = PAIR.find(c) ?: continue
            val lat = m.groupValues[1].toDoubleOrNull() ?: continue
            val lon = m.groupValues[2].toDoubleOrNull() ?: continue
            if (lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)) return Point(lat, lon)
        }
        return null
    }

    /** Great-circle distance in kilometres. */
    fun km(a: Point, b: Point): Double {
        val r = 6371.0
        val dLat = radians(b.lat - a.lat)
        val dLon = radians(b.lon - a.lon)
        val h = sin(dLat / 2).pow(2) + cos(radians(a.lat)) * cos(radians(b.lat)) * sin(dLon / 2).pow(2)
        // Rounding can take h just past 1 between antipodes, where asin has no answer.
        return 2 * r * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** Math.toRadians: degrees times the same constant, so the result is the same to the last bit. */
    private fun radians(deg: Double): Double = deg * DEGREES_TO_RADIANS

    private const val DEGREES_TO_RADIANS = PI / 180.0

    /** How long the trip takes, rounded up to five minutes; nothing for a trip under 200 m. */
    fun duration(a: Point, b: Point, mode: Mode): Duration {
        val road = km(a, b) * mode.stretch
        if (road < 0.2) return Duration.ZERO
        val minutes = road / mode.kmh * 60.0
        return Duration.ofMinutes(((minutes / 5.0).toLong() + 1) * 5)
    }

    /** The moment to leave so as to arrive [buffer] early. */
    fun leaveAt(start: Instant, trip: Duration, buffer: Duration): Instant = start.minus(trip).minus(buffer)

    /**
     * Where the person will be setting off from for [target]: the place of the last event that
     * day ending at most [within] before it, or [home]. Both the place and the event it came from.
     */
    fun origin(day: List<Instance>, target: Instance, place: (Instance) -> Point?, home: Point?, within: Duration = Duration.ofHours(3)): Pair<Point, Instance?>? {
        val before = day.asSequence()
            .filter { !it.allDay && !it.isTask && it.key != target.key && it.end <= target.start && Duration.between(it.end, target.start) <= within && it.status != Status.CANCELLED }
            .sortedByDescending { it.end }
            .firstNotNullOfOrNull { i -> place(i)?.let { it to i } }
        return before ?: home?.let { it to null }
    }
}
