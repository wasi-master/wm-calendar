package com.wasimaster.wmcalendar.smart

import com.wasimaster.wmcalendar.engine.Travel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class AheadTest {
    @Test fun keptCoordinatesNearZeroStillParse() {
        // Double's own text for these is "5.0E-4" and "-3.0E-4", which Travel.parse cannot read.
        val p = Travel.parse(Ahead.coords(0.0005, -0.0003))!!
        assertEquals(0.0005, p.lat, 1e-9)
        assertEquals(-0.0003, p.lon, 1e-9)
        assertEquals(Travel.Point(51.47788, -0.00147), Travel.parse(Ahead.coords(51.477881, -0.001469)))
    }

    private val hourly = """{"hourly":{"time":["2026-10-25T00:00","2026-10-25T01:00","2026-10-25T02:00"],
        "weather_code":[1,61,3],"temperature_2m":[8.5,7.25,6.0],"precipitation_probability":[0,80,null]}}"""

    @Test fun picksTheUtcHourTheEventStartsIn() {
        // 02:30 in Berlin on the night the clocks go back is 00:30 UTC (still summer time) or
        // 01:30 UTC (winter time): two different hours, which local wall times cannot tell apart.
        val berlin = ZoneId.of("Europe/Berlin")
        val first = ZonedDateTime.ofLocal(java.time.LocalDateTime.of(2026, 10, 25, 2, 30), berlin, java.time.ZoneOffset.ofHours(2)).toInstant()
        val second = ZonedDateTime.ofLocal(java.time.LocalDateTime.of(2026, 10, 25, 2, 30), berlin, java.time.ZoneOffset.ofHours(1)).toInstant()
        assertEquals("1|8.5|0", Ahead.hourAt(hourly, first))
        assertEquals("61|7.25|80", Ahead.hourAt(hourly, second))
        assertEquals("3|6.0|", Ahead.hourAt(hourly, second.plusSeconds(3600)))
    }

    @Test fun anHourNotInTheForecastOrABadAnswerGivesNothing() {
        assertNull(Ahead.hourAt(hourly, Instant.parse("2026-10-26T00:00:00Z")))
        assertNull(Ahead.hourAt("""{"error":true}""", Instant.parse("2026-10-25T00:00:00Z")))
        assertNull(Ahead.hourAt("not json", Instant.parse("2026-10-25T00:00:00Z")))
        assertNull(Ahead.hourAt("""{"hourly":{"time":["2026-10-25T00:00"],"weather_code":[1],"temperature_2m":[null]}}""", Instant.parse("2026-10-25T00:10:00Z")))
    }
}
