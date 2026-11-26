package com.wasimaster.wmcalendar.sync

import com.wasimaster.wmsuite.time.ZonedDateTime
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/**
 * The few java.time formats the sources read and write, as java.time reads and writes them:
 * ISO_LOCAL_DATE_TIME and ISO_OFFSET_DATE_TIME (Google and Microsoft), and RFC_1123_DATE_TIME
 * (an HTTP Retry-After or Date header).
 */
internal object Iso {
    /** "2026-11-27T09:30", seconds and a fraction optional, as LocalDateTime.parse reads it; null when it does not. */
    fun localDateTime(s: String): LocalDateTime? = Reader(s).run { localDateTime()?.takeIf { atEnd } }

    /** "2026-11-27", as LocalDate.parse reads it; null when it does not. */
    fun localDate(s: String): LocalDate? = Reader(s).run { date()?.takeIf { atEnd } }

    /** An ISO date-time with its offset ("…Z", "…+05:30"), as OffsetDateTime.parse reads it: the wall time and the offset. */
    fun offsetDateTime(s: String): Pair<LocalDateTime, UtcOffset>? = Reader(s).run {
        val local = localDateTime() ?: return null
        val offset = offset() ?: return null
        if (!atEnd) return null
        local to offset
    }

    /** The instant of an ISO date-time with its offset; null when it is not one. */
    fun instant(s: String): Instant? = offsetDateTime(s)?.let { (local, offset) -> local.toInstant(offset) }

    /** As ISO_OFFSET_DATE_TIME writes it: seconds always, a fraction only when there is one, "Z" for UTC. */
    fun format(local: LocalDateTime, offsetSeconds: Int): String = buildString {
        date(local.date)
        append('T')
        two(local.hour); append(':'); two(local.minute); append(':'); two(local.second)
        if (local.nanosecond != 0) append('.').append(local.nanosecond.toString().padStart(9, '0').trimEnd('0'))
        if (offsetSeconds == 0) append('Z') else {
            val total = if (offsetSeconds < 0) -offsetSeconds else offsetSeconds
            append(if (offsetSeconds < 0) '-' else '+')
            two(total / 3600); append(':'); two(total / 60 % 60)
            if (total % 60 != 0) { append(':'); two(total % 60) }
        }
    }

    fun format(t: ZonedDateTime): String = format(t.toLocalDateTime(), t.offsetSeconds)

    /** [t] in UTC, as `t.atOffset(ZoneOffset.UTC)` would be written. */
    fun format(t: Instant): String = format(t.toLocalDateTime(TimeZone.UTC), 0)

    /** "20261127" (BASIC_ISO_DATE). */
    fun basicDate(d: LocalDate): String = buildString { four(d.year); two(d.month.ordinal + 1); two(d.day) }

    /** "20261127T093000" (yyyyMMdd'T'HHmmss). */
    fun basicLocal(t: LocalDateTime): String = buildString {
        four(t.year); two(t.month.ordinal + 1); two(t.day)
        append('T')
        two(t.hour); two(t.minute); two(t.second)
    }

    private fun StringBuilder.two(n: Int) { if (n < 10) append('0'); append(n) }
    private fun StringBuilder.four(n: Int) { append(n.toString().padStart(4, '0')) }

    private fun StringBuilder.date(d: LocalDate) {
        val y = d.year
        when {
            y > 9999 -> append('+').append(y)
            y < 0 -> append('-').append((-y).toString().padStart(4, '0'))
            else -> four(y)
        }
        append('-'); two(d.month.ordinal + 1); append('-'); two(d.day)
    }

    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val DAYS = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")

    /**
     * An HTTP date ("Wed, 21 Oct 2026 07:28:00 GMT") as RFC_1123_DATE_TIME reads it: the day name
     * optional (and checked when there), one or two digits for the day, seconds optional, "GMT" or
     * an offset such as "+0200". Null when it does not read.
     */
    fun rfc1123(s: String): Instant? = runCatching {
        val r = Reader(s)
        var dow: DayOfWeek? = null
        val letters = r.peekLetters()
        if (letters != null && r.peekAfterLetters(letters) == ',') {
            val i = DAYS.indexOf(letters.lowercase())
            if (i < 0) return null
            dow = DayOfWeek.entries[i]
            r.skip(letters.length + 1)
            if (!r.char(' ')) return null
        }
        val day = r.digits(1, 2) ?: return null
        if (!r.char(' ')) return null
        val monthName = r.peekLetters()?.takeIf { it.length == 3 } ?: return null
        val month = MONTHS.indexOf(monthName.lowercase()) + 1
        if (month == 0) return null
        r.skip(3)
        if (!r.char(' ')) return null
        val year = r.digits(4, 4) ?: return null
        if (!r.char(' ')) return null
        val hour = r.digits(2, 2) ?: return null
        if (!r.char(':')) return null
        val minute = r.digits(2, 2) ?: return null
        val second = if (r.char(':')) r.digits(2, 2) ?: return null else 0
        if (!r.char(' ')) return null
        val offset = if (r.word("GMT")) 0 else {
            val sign = when {
                r.char('+') -> 1
                r.char('-') -> -1
                else -> return null
            }
            val hh = r.digits(2, 2) ?: return null
            val mm = r.digits(2, 2) ?: return null
            if (hh > 18 || mm > 59) return null
            sign * (hh * 3600 + mm * 60)
        }
        if (!r.atEnd) return null
        // java.time's SMART resolving: 24:00:00 is the next day's midnight.
        val endOfDay = hour == 24 && minute == 0 && second == 0
        if ((hour > 23 && !endOfDay) || minute > 59 || second > 59 || day !in 1..31) return null
        // And a day past the month's end is its last day.
        val date = LocalDate(year, month, minOf(day, com.wasimaster.wmsuite.time.monthLength(year, month)))
        if (dow != null && date.dayOfWeek != dow) return null
        val at = LocalDateTime(date, LocalTime(if (endOfDay) 0 else hour, minute, second)).toInstant(UtcOffset(seconds = offset))
        if (endOfDay) at + 1.days else at
    }.getOrNull()

    private class Reader(val s: String) {
        var p = 0
        val atEnd get() = p == s.length

        fun char(c: Char, ignoreCase: Boolean = false): Boolean {
            if (p < s.length && s[p].equals(c, ignoreCase)) { p++; return true }
            return false
        }

        fun word(w: String): Boolean {
            if (s.regionMatches(p, w, 0, w.length, ignoreCase = true)) { p += w.length; return true }
            return false
        }

        fun skip(n: Int) { p += n }

        fun peekLetters(): String? {
            var q = p
            while (q < s.length && s[q].isAsciiLetter()) q++
            return if (q > p) s.substring(p, q) else null
        }

        fun peekAfterLetters(letters: String): Char? = s.getOrNull(p + letters.length)

        fun digits(min: Int, max: Int): Int? {
            var q = p
            while (q < s.length && q - p < max && s[q] in '0'..'9') q++
            if (q - p < min) return null
            return s.substring(p, q).toInt().also { p = q }
        }

        fun localDateTime(): LocalDateTime? {
            val date = date() ?: return null
            if (!char('T', ignoreCase = true)) return null
            val hour = digits(2, 2) ?: return null
            if (!char(':')) return null
            val minute = digits(2, 2) ?: return null
            var second = 0
            var nano = 0
            if (char(':')) {
                second = digits(2, 2) ?: return null
                if (char('.')) {
                    val start = p
                    while (p < s.length && p - start < 9 && s[p] in '0'..'9') p++
                    if (p == start) return null
                    nano = s.substring(start, p).padEnd(9, '0').toInt()
                }
            }
            return runCatching { LocalDateTime(date, LocalTime(hour, minute, second, nano)) }.getOrNull()
        }

        fun date(): LocalDate? {
            val neg = char('-')
            val plus = !neg && char('+')
            val y = run {
                val start = p
                while (p < s.length && p - start < 10 && s[p] in '0'..'9') p++
                val n = p - start
                // Four digits, or more with a sign, as ISO_LOCAL_DATE reads a year.
                if (n < 4 || (n > 4 && !neg && !plus)) return null
                s.substring(start, p).toInt()
            }
            if (!char('-')) return null
            val m = digits(2, 2) ?: return null
            if (!char('-')) return null
            val d = digits(2, 2) ?: return null
            return runCatching { LocalDate(if (neg) -y else y, m, d) }.getOrNull()
        }

        fun offset(): UtcOffset? {
            if (char('Z', ignoreCase = true)) return UtcOffset(seconds = 0)
            val sign = when {
                char('+') -> 1
                char('-') -> -1
                else -> return null
            }
            val h = digits(2, 2) ?: return null
            if (!char(':')) return null
            val m = digits(2, 2) ?: return null
            val sec = if (char(':')) digits(2, 2) ?: return null else 0
            return runCatching { UtcOffset(seconds = sign * (h * 3600 + m * 60 + sec)) }.getOrNull()
        }
    }
}
