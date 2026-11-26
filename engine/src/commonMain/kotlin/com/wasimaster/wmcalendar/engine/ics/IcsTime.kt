package com.wasimaster.wmcalendar.engine.ics

import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/**
 * The date and time forms calendar files use, written and read the way java.time's formatters
 * did for this codec, so a file reads and writes as it did on the phone:
 *
 * - "yyyyMMdd" (BASIC_ISO_DATE), read strictly: 20260230 is no date.
 * - "yyyyMMdd'T'HHmmss" and "yyyyMMdd'T'HHmm", read as java.time's pattern formatters read
 *   them: a day past the end of its month is the month's last (20260231 is 28 February), and
 *   24:00 is the next day's midnight.
 */
internal object IcsTime {
    /** "20260101". */
    fun formatDate(d: LocalDate): String = digits(d.year, 4) + digits(d.monthValue, 2) + digits(d.day, 2)

    /** "20260101T100000". Years before 1 are written as java.time wrote them, by the year of their era. */
    fun formatLocal(t: LocalDateTime): String {
        val yearOfEra = if (t.year >= 1) t.year else 1 - t.year
        val year = if (yearOfEra > 9999) "+$yearOfEra" else digits(yearOfEra, 4)
        return year + digits(t.monthValue, 2) + digits(t.dayOfMonthValue, 2) + "T" + digits(t.hour, 2) + digits(t.minute, 2) + digits(t.second, 2)
    }

    /** "yyyyMMdd", every field checked: null for anything else. */
    fun parseDate(s: String): LocalDate? {
        if (s.length != 8 || !s.all { it in '0'..'9' }) return null
        val year = number(s, 0, 4)
        val month = number(s, 4, 6)
        val day = number(s, 6, 8)
        if (month !in 1..12 || day < 1 || day > monthLength(year, month)) return null
        return runCatching { LocalDate(year, month, day) }.getOrNull()
    }

    /** "yyyyMMdd'T'HHmmss", or "yyyyMMdd'T'HHmm" without [seconds]; null for anything else. */
    fun parseLocal(s: String, seconds: Boolean = true): LocalDateTime? {
        val length = if (seconds) 15 else 13
        if (s.length != length || s[8] != 'T') return null
        for (i in 0 until length) if (i != 8 && s[i] !in '0'..'9') return null
        val year = number(s, 0, 4)
        val month = number(s, 4, 6)
        val day = number(s, 6, 8)
        val hour = number(s, 9, 11)
        val minute = number(s, 11, 13)
        val second = if (seconds) number(s, 13, 15) else 0
        if (year < 1 || month !in 1..12 || day !in 1..31 || minute > 59 || second > 59) return null
        return runCatching {
            val date = LocalDate(year, month, minOf(day, monthLength(year, month)))
            when {
                hour == 24 && minute == 0 && second == 0 -> LocalDateTime(date.plusDays(1), LocalTime(0, 0))
                hour > 23 -> null
                else -> LocalDateTime(date, LocalTime(hour, minute, second))
            }
        }.getOrNull()
    }

    /** [n] in decimal, zero-padded to [width]. */
    fun digits(n: Int, width: Int): String {
        val s = kotlin.math.abs(n).toString().padStart(width, '0')
        return if (n < 0) "-$s" else s
    }

    private fun number(s: String, from: Int, to: Int): Int {
        var n = 0
        for (i in from until to) n = n * 10 + (s[i] - '0')
        return n
    }

    /** Math.addExact and Math.multiplyExact: null where the answer does not fit a Long. */
    fun addExact(a: Long, b: Long): Long? {
        val r = a + b
        return if (((a xor r) and (b xor r)) < 0) null else r
    }

    fun multiplyExact(a: Long, b: Long): Long? {
        val r = a * b
        val ax = kotlin.math.abs(a)
        val ay = kotlin.math.abs(b)
        if ((ax or ay) ushr 31 != 0L) {
            if ((b != 0L && r / b != a) || (a == Long.MIN_VALUE && b == -1L)) return null
        }
        return r
    }
}
