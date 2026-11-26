package com.wasimaster.wmcalendar.weather

import com.wasimaster.wmsuite.time.of
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Open-Meteo answers, good and bad, read the way the calendar shows them. */
class WeatherParseTest {
    private fun daily(time: String, code: String = "[1,2,3]", max: String = "[10.5,11.5,12.5]", min: String = "[1.0,2.0,3.0]", rain: String = "[10,20,30]") =
        """{"daily":{"time":$time,"weather_code":$code,"temperature_2m_max":$max,"temperature_2m_min":$min,"precipitation_probability_max":$rain}}"""

    @Test fun readsEveryDay() {
        val m = Weather.parse(daily("""["2026-11-25","2026-11-26","2026-11-27"]"""))
        assertEquals(3, m.size)
        assertEquals(DayWeather(LocalDate.of(2026, 11, 26), 2, 11.5, 2.0, 20), m[LocalDate.of(2026, 11, 26)])
    }

    @Test fun aBadDateDoesNotShiftTheDaysAfterIt() {
        // Before, the unreadable date was dropped first and the next day took its numbers.
        val m = Weather.parse(daily("""["2026-11-25",null,"2026-11-27"]"""))
        assertEquals(2, m.size)
        assertEquals(3, m[LocalDate.of(2026, 11, 27)]!!.code)
        assertEquals(12.5, m[LocalDate.of(2026, 11, 27)]!!.max, 0.0)
    }

    @Test fun aMalformedDateIsSkippedNotFatal() {
        val m = Weather.parse(daily("""["2026-11-25","2026-13-40","2026-11-27"]"""))
        assertEquals(setOf(LocalDate.of(2026, 11, 25), LocalDate.of(2026, 11, 27)), m.keys)
    }

    @Test fun aDayWithoutTemperaturesIsLeftOutNotZero() {
        val m = Weather.parse(daily("""["2026-11-25","2026-11-26","2026-11-27"]""", max = "[10.5,null,12.5]"))
        assertNull(m[LocalDate.of(2026, 11, 26)])
        assertEquals(2, m.size)
    }

    @Test fun aMissingRainChanceIsUnknown() {
        val m = Weather.parse(daily("""["2026-11-25","2026-11-26","2026-11-27"]""", rain = "[null,20.0]"))
        assertNull(m[LocalDate.of(2026, 11, 25)]!!.rain)
        assertEquals(20, m[LocalDate.of(2026, 11, 26)]!!.rain)
        assertNull(m[LocalDate.of(2026, 11, 27)]!!.rain)
    }

    @Test fun errorsAndOtherShapesGiveNothing() {
        assertTrue(Weather.parse("""{"error":true,"reason":"Latitude must be in range"}""").isEmpty())
        assertTrue(Weather.parse("[]").isEmpty())
        assertTrue(Weather.parse("""{"daily":[1,2]}""").isEmpty())
        assertTrue(Weather.parse("""{"daily":{"time":"2026-11-25"}}""").isEmpty())
    }

    @Test fun fuzzedAnswersNeverThrowPastTheParser() {
        val r = Random(7)
        val parts = listOf("null", "1", "-3.5", "\"x\"", "\"2026-11-25\"", "[]", "{}", "true", "1e400")
        repeat(500) {
            fun arr() = (0 until r.nextInt(5)).joinToString(",", "[", "]") { parts.random(r) }
            val text = daily(arr(), arr(), arr(), arr(), arr())
            // Anything that is JSON is read into some days or none, never an exception.
            val m = runCatching { Weather.parse(text) }.getOrElse { throw AssertionError(text, it) }
            m.values.forEach { assertTrue(it.max.isFinite() && it.min.isFinite()) }
        }
    }

    @Test fun placesKeepTheirPartsThroughEncoding() {
        val p = Place("Foo|Bar", "Region | Land", 23.81, 90.41)
        val back = Place.decode(p.encode())!!
        assertEquals(23.81, back.lat, 0.0)
        assertEquals(90.41, back.lon, 0.0)
        assertEquals("Foo/Bar", back.name)
    }

    @Test fun searchResultsWithoutCoordinatesOrOutOfRangeAreDropped() {
        val text = """{"results":[{"name":"A","latitude":1.5,"longitude":2.5,"country":"X"},{"name":"B","latitude":95,"longitude":0},{"name":"C"},5]}"""
        val list = Weather.places(text)
        assertEquals(listOf("A"), list.map { it.name })
        assertEquals("X", list[0].detail)
        assertTrue(Weather.places("""{"generationtime_ms":0.5}""").isEmpty())
        assertTrue(Weather.places("[]").isEmpty())
    }
}
