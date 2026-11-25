package com.wasimaster.wmcalendar.engine

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * When something happens, kept the way it was written: a wall time in a named zone, a wall
 * time with no zone (floating), or a whole day. The instant is derived, never stored as the
 * truth, so a change to a zone's rules moves nothing the person typed.
 */
sealed interface TimeSpec : Comparable<TimeSpec> {
    /** The wall time; midnight for a whole day. */
    val local: LocalDateTime

    /** A wall time in [zone]. UTC is this with [ZoneOffset.UTC]. */
    data class Zoned(override val local: LocalDateTime, val zone: ZoneId) : TimeSpec

    /** A wall time that stays put wherever the phone is: 9:00 is 9:00 in any zone. */
    data class Floating(override val local: LocalDateTime) : TimeSpec

    /** A whole day. Never passes through an instant, so it never slips to the day before. */
    data class AllDay(override val date: LocalDate) : TimeSpec {
        override val local: LocalDateTime get() = date.atStartOfDay()
    }

    val isAllDay: Boolean get() = this is AllDay
    val date: LocalDate get() = local.toLocalDate()

    /** The instant, reading floating and whole-day times in [viewZone]. */
    fun instant(viewZone: ZoneId): Instant = when (this) {
        is Zoned -> ZonedDateTime.of(local, zone).toInstant()
        is Floating -> ZonedDateTime.of(local, viewZone).toInstant()
        is AllDay -> date.atStartOfDay(viewZone).toInstant()
    }

    /**
     * The wall time this falls on in [viewZone]: the wall time of [instant]. A time the clocks
     * skip (02:30 on a spring-forward night) is shown where it happens, 03:30, not at a time that
     * does not exist there; a whole day stays at its midnight.
     */
    fun localIn(viewZone: ZoneId): LocalDateTime = when (this) {
        is Zoned -> ZonedDateTime.of(local, zone).withZoneSameInstant(viewZone).toLocalDateTime()
        is Floating -> ZonedDateTime.of(local, viewZone).toLocalDateTime()
        is AllDay -> local
    }

    /** The same kind of time, at another wall time. */
    fun withLocal(next: LocalDateTime): TimeSpec = when (this) {
        is Zoned -> Zoned(next, zone)
        is Floating -> Floating(next)
        is AllDay -> AllDay(next.toLocalDate())
    }

    fun plus(d: Duration): TimeSpec = withLocal(local.plus(d))

    override fun compareTo(other: TimeSpec): Int = local.compareTo(other.local)

    /** The zone id, or null for floating and whole-day times. */
    val zoneId: String? get() = (this as? Zoned)?.zone?.id

    companion object {
        val UTC: ZoneId = ZoneOffset.UTC

        fun at(local: LocalDateTime, zone: ZoneId?): TimeSpec = if (zone == null) Floating(local) else Zoned(local, zone)
    }
}

/** A run of whole days, both ends included. */
data class DayRange(val first: LocalDate, val last: LocalDate) : Iterable<LocalDate> {
    init {
        require(!last.isBefore(first)) { "A range cannot end before it starts" }
    }

    val days: Int get() = (last.toEpochDay() - first.toEpochDay() + 1).toInt()

    operator fun contains(date: LocalDate): Boolean = !date.isBefore(first) && !date.isAfter(last)

    override fun iterator(): Iterator<LocalDate> = generateSequence(first) { it.plusDays(1) }.takeWhile { !it.isAfter(last) }.iterator()

    /** The start of [first] and the start of the day after [last], in [zone]. */
    fun instants(zone: ZoneId): Pair<Instant, Instant> = first.atStartOfDay(zone).toInstant() to last.plusDays(1).atStartOfDay(zone).toInstant()

    fun overlaps(other: DayRange): Boolean = !other.last.isBefore(first) && !other.first.isAfter(last)

    companion object {
        fun of(date: LocalDate) = DayRange(date, date)
    }
}

/** Epoch milliseconds of a wall time read as UTC: how floating and whole-day bounds are kept. */
fun LocalDateTime.wallMillis(): Long = toEpochSecond(ZoneOffset.UTC) * 1000 + nano / 1_000_000

fun wallOf(millis: Long): LocalDateTime = LocalDateTime.ofEpochSecond(Math.floorDiv(millis, 1000), (Math.floorMod(millis, 1000) * 1_000_000).toInt(), ZoneOffset.UTC)
