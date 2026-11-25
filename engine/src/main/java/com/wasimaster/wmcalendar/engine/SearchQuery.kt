package com.wasimaster.wmcalendar.engine

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.temporal.TemporalAdjusters

/**
 * A search read for when as well as what: "dentist last year", "meetings with Sam in March",
 * "gym this week". The days found narrow the search; the other words are looked for as usual.
 * English words only here; the app adds a reading of exact dates in the person's language.
 */
object SearchQuery {
    data class Read(val words: String, val range: DayRange?, val span: IntRange? = null)

    private val MONTHS = mapOf(
        "january" to 1, "jan" to 1, "february" to 2, "feb" to 2, "march" to 3, "mar" to 3, "april" to 4, "apr" to 4,
        "may" to 5, "june" to 6, "jun" to 6, "july" to 7, "jul" to 7, "august" to 8, "aug" to 8,
        "september" to 9, "sep" to 9, "sept" to 9, "october" to 10, "oct" to 10, "november" to 11, "nov" to 11, "december" to 12, "dec" to 12,
    )
    private val UNITS = mapOf("day" to 1, "days" to 1, "week" to 7, "weeks" to 7, "month" to 30, "months" to 30, "year" to 365, "years" to 365)
    private val LEAD = setOf("in", "on", "during", "from", "since", "for")
    private val FILLER = setOf("with")

    fun read(text: String, today: LocalDate, weekStart: DayOfWeek = DayOfWeek.MONDAY): Read {
        val tokens = Regex("""\S+""").findAll(text).map { it.range to it.value.lowercase().trim(',', '.', '?', '!') }.toList()
        if (tokens.isEmpty()) return Read("", null)
        val words = tokens.map { it.second }
        var found: Triple<Int, Int, DayRange>? = null
        // Longest phrase first at each position, first match wins.
        outer@ for (i in words.indices) {
            for (len in 3 downTo 1) {
                if (i + len > words.size) continue
                val r = phrase(words.subList(i, i + len), today, weekStart, i > 0 && words[i - 1] in LEAD) ?: continue
                found = Triple(i, i + len, r)
                break@outer
            }
        }
        val (a, b, range) = found ?: return Read(keep(words, -1, -1), null)
        // "in March", "since last week": the little word before goes with the date.
        val from = if (a > 0 && words[a - 1] in LEAD) a - 1 else a
        val span = tokens[from].first.first..tokens[b - 1].first.last
        return Read(keep(words, from, b), range, span)
    }

    private fun keep(words: List<String>, from: Int, to: Int): String =
        words.filterIndexed { i, w -> (i < from || i >= to) && w !in FILLER && w.isNotEmpty() }.joinToString(" ")

    private fun phrase(w: List<String>, today: LocalDate, weekStart: DayOfWeek, afterLead: Boolean): DayRange? {
        val first = w.first()
        if (w.size == 1) {
            when (first) {
                "today" -> return DayRange.of(today)
                "tomorrow" -> return DayRange.of(today.plusDays(1))
                "yesterday" -> return DayRange.of(today.minusDays(1))
                "upcoming", "soon" -> return DayRange(today, today.plusDays(30))
            }
            // "may" and "mar" are words too: read as months only after "in", "during" and the like.
            MONTHS[first]?.let { m -> if (afterLead || (first != "may" && first != "mar")) return month(today.year, m) }
            first.toIntOrNull()?.takeIf { it in 1990..2100 && first.length == 4 }?.let { return DayRange(LocalDate.of(it, 1, 1), LocalDate.of(it, 12, 31)) }
            return null
        }
        val second = w[1]
        if (w.size == 2) {
            // "March 2025", "may 2026"
            MONTHS[first]?.let { m -> second.toIntOrNull()?.takeIf { it in 1990..2100 }?.let { y -> return month(y, m) } }
            val rel = when (first) { "this" -> 0; "next" -> 1; "last", "past", "previous" -> -1; else -> null }
            if (rel != null) {
                when (second) {
                    "week" -> {
                        val s = today.with(TemporalAdjusters.previousOrSame(weekStart)).plusWeeks(rel.toLong())
                        return DayRange(s, s.plusDays(6))
                    }
                    "month" -> {
                        val m = today.withDayOfMonth(1).plusMonths(rel.toLong())
                        return month(m.year, m.monthValue)
                    }
                    "year" -> {
                        val y = today.year + rel
                        return DayRange(LocalDate.of(y, 1, 1), LocalDate.of(y, 12, 31))
                    }
                    "weekend" -> {
                        // On a Sunday, this weekend is the one under way.
                        val thisSat = if (today.dayOfWeek == DayOfWeek.SUNDAY) today.minusDays(1) else today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
                        val sat = thisSat.plusWeeks(rel.toLong())
                        return DayRange(sat, sat.plusDays(1))
                    }
                }
                MONTHS[second]?.let { m ->
                    val thisYear = LocalDate.of(today.year, m, 1)
                    val start = when (rel) {
                        -1 -> if (thisYear.isBefore(today.withDayOfMonth(1))) thisYear else thisYear.minusYears(1)
                        1 -> if (thisYear.isAfter(today)) thisYear else thisYear.plusYears(1)
                        else -> thisYear
                    }
                    return month(start.year, start.monthValue)
                }
            }
            return null
        }
        // "last 3 weeks", "next 10 days", "past two months"
        val rel = when (first) { "next", "coming" -> 1; "last", "past", "previous" -> -1; else -> return null }
        val n = (second.toIntOrNull() ?: NUMBERS[second])?.takeIf { it > 0 } ?: return null
        val unit = UNITS[w[2]] ?: return null
        // Long, and kept to a few centuries: "next 999999999 years" is no date at all.
        val days = (n.toLong() * unit).coerceAtMost(MAX_DAYS)
        return if (rel > 0) DayRange(today, today.plusDays(days)) else DayRange(today.minusDays(days), today)
    }

    private const val MAX_DAYS = 100_000L

    private val NUMBERS = mapOf("two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10, "twelve" to 12)

    private fun month(year: Int, m: Int): DayRange {
        val s = LocalDate.of(year, Month.of(m), 1)
        return DayRange(s, s.with(TemporalAdjusters.lastDayOfMonth()))
    }
}
