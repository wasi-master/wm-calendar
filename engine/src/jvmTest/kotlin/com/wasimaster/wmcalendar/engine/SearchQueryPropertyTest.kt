package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class SearchQueryPropertyTest {
    private val vocabulary = listOf(
        "next", "last", "past", "previous", "coming", "this", "in", "on", "since", "for", "with", "during", "from",
        "week", "weeks", "month", "months", "year", "years", "day", "days", "weekend", "today", "tomorrow", "yesterday",
        "may", "mar", "March", "dec", "sept", "2025", "1990", "2100", "2101", "0", "-3", "+5", "99999", "2147483647",
        "-2147483648", "999999999", "two", "twelve", "\"", "\"\"", "'", "(", ")", "...", ",", "!?", "dentist", "Sam",
        "ÄÖÜ", "İstanbul", "日本", "\u0000", "😀", "\t", "\n", " ", "", "-", ":", "due:", "in:", "@",
    )

    @Test fun anyTextReadsWithoutThrowing() {
        val r = Random(1234)
        repeat(30_000) { n ->
            val text = buildString {
                repeat(r.nextInt(7)) {
                    if (r.nextInt(5) == 0) {
                        repeat(1 + r.nextInt(6)) { append((r.nextInt(0x3000)).toChar()) }
                    } else {
                        append(vocabulary[r.nextInt(vocabulary.size)])
                    }
                    append(if (r.nextInt(6) == 0) "" else " ")
                }
            }
            val today = LocalDate.of(1990 + r.nextInt(120), 1, 1).plusDays(r.nextInt(366).toLong())
            val ws = dayOfWeekOf(1 + r.nextInt(7))
            val read = try {
                SearchQuery.read(text, today, ws)
            } catch (e: Exception) {
                throw AssertionError("case $n: \"$text\" on $today threw $e", e)
            }
            read.span?.let { assertTrue("case $n: span ${read.span} of \"$text\"", it.first >= 0 && it.last < text.length && it.first <= it.last) }
            read.range?.let { assertTrue(!it.last.isBefore(it.first)) }
        }
    }

    @Test fun negativeAndHugeCountsAreNotDates() {
        val today = LocalDate.of(2026, 11, 25)
        assertEquals(null, SearchQuery.read("next -3 days", today).range)
        assertEquals(null, SearchQuery.read("last 0 weeks", today).range)
        // Too far to mean anything, and past what a date can hold.
        SearchQuery.read("next 999999999 years", today)
        SearchQuery.read("last 2147483647 years", today)
        assertEquals(DayRange(today, today.plusDays(21)), SearchQuery.read("next 3 weeks", today).range)
    }

    @Test fun weekendsOnASunday() {
        val sunday = LocalDate.of(2026, 11, 29)
        val saturday = sunday.minusDays(1)
        assertEquals(DayRange(saturday, sunday), SearchQuery.read("this weekend", sunday).range)
        assertEquals(DayRange(saturday.minusWeeks(1), sunday.minusWeeks(1)), SearchQuery.read("last weekend", sunday).range)
        assertEquals(DayRange(saturday.plusWeeks(1), sunday.plusWeeks(1)), SearchQuery.read("next weekend", sunday).range)
        // On a Saturday the same words mean the same weekend.
        assertEquals(DayRange(saturday, sunday), SearchQuery.read("this weekend", saturday).range)
        assertEquals(DayRange(saturday.minusWeeks(1), sunday.minusWeeks(1)), SearchQuery.read("last weekend", saturday).range)
        // And on a Wednesday, "this weekend" is the coming one.
        assertEquals(DayRange(saturday, sunday), SearchQuery.read("this weekend", sunday.minusDays(4)).range)
    }
}
