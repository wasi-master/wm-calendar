package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmcalendar.engine.platform.ReentrantLock
import com.wasimaster.wmcalendar.engine.platform.withLock
import com.wasimaster.wmsuite.calendar.RecurrenceExpander
import com.wasimaster.wmsuite.calendar.RecurrenceRule
import com.wasimaster.wmsuite.calendar.RecurrenceSet
import com.wasimaster.wmsuite.calendar.Until
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlin.time.Duration
import kotlin.time.Instant

/** Turns items into the occurrences a window of days shows. */
object Expansion {

    /** The zone a series repeats in: its start's, or none for floating and whole-day series. */
    fun seriesZone(item: Item): TimeZone? = (item.start as? TimeSpec.Zoned)?.zone

    /**
     * [spec] as a wall time in the series' own clock, which is what RRULEs, EXDATEs and
     * RECURRENCE-IDs compare in. A whole-day series' occurrences are days, so a time written
     * for one (as some servers do) names its day.
     */
    fun wallInSeries(master: Item, spec: TimeSpec): LocalDateTime {
        val zone = seriesZone(master)
        return when {
            spec is TimeSpec.AllDay && !master.isAllDay -> spec.date.atTime(master.start.local.toLocalTime())
            spec !is TimeSpec.AllDay && master.isAllDay -> spec.date.atStartOfDay()
            spec is TimeSpec.Zoned && zone != null && spec.zone != zone -> ZonedDateTime.of(spec.local, spec.zone).withZoneSameInstant(zone).toLocalDateTime()
            else -> spec.local
        }
    }

    fun recurrenceSet(master: Item): RecurrenceSet = RecurrenceSet(
        start = master.start.local,
        zone = seriesZone(master),
        rules = master.rules.map { counted(it, master.start.local, seriesZone(master)) },
        rdates = master.rdates.map { wallInSeries(master, it) },
        exdates = master.exdates.map { wallInSeries(master, it) }.toSet(),
    )

    /** The last occurrence of each COUNT rule seen, by rule, start and zone; the least recently used goes past 1024. */
    private val lastOfCount = LinkedHashMap<Triple<RecurrenceRule, LocalDateTime, TimeZone?>, LocalDateTime>()
    private val lastOfCountLock = ReentrantLock()

    /**
     * [rule] with its COUNT written as the last occurrence it reaches: the same occurrences, but
     * a window can be found without counting up to it from DTSTART, which a 30-year-old daily
     * series with a COUNT did on every redraw. Counted once per rule.
     */
    private fun counted(rule: RecurrenceRule, start: LocalDateTime, zone: TimeZone?): RecurrenceRule {
        val count = rule.count ?: return rule
        if (count < 64) return rule
        val last = countEnd(rule, start, zone) ?: return rule
        return rule.copy(count = null, until = Until.Floating(last))
    }

    /** The last occurrence of COUNT rule [rule]. */
    private fun countEnd(rule: RecurrenceRule, start: LocalDateTime, zone: TimeZone?): LocalDateTime? {
        if (rule.count!! < 64) return RecurrenceExpander.expand(rule, start, zone).lastOrNull()
        val key = Triple(rule, start, zone)
        lastOfCountLock.withLock {
            // Taken out and put back, so the entry is the most recently used.
            lastOfCount.remove(key)?.let { lastOfCount[key] = it; return it }
        }
        return RecurrenceExpander.expand(rule, start, zone).lastOrNull()?.also {
            lastOfCountLock.withLock {
                lastOfCount.remove(key)
                lastOfCount[key] = it
                while (lastOfCount.size > 1024) lastOfCount.remove(lastOfCount.keys.first())
            }
        }
    }

    /**
     * When [master]'s last occurrence starts at the latest, in its own wall time; null when it
     * never ends. A bound rather than the exact last one where an UNTIL says when.
     */
    fun lastStart(master: Item): LocalDateTime? {
        if (!master.isRecurring) return master.start.local
        val zone = seriesZone(master)
        var last = master.start.local
        for (r in master.rules) {
            val end = when (val u = r.until) {
                is Until.OnDate -> u.date.plusDays(1).atStartOfDay()
                is Until.Floating -> u.dateTime
                is Until.AtInstant -> runCatching { LocalDateTime.ofInstant(u.instant, zone ?: TimeZone.UTC) }.getOrNull() ?: return null
                null -> if (r.count != null) countEnd(r, master.start.local, zone) ?: return null else return null
            }
            last = maxOf(last, end)
        }
        for (d in master.rdates) last = maxOf(last, wallInSeries(master, d))
        return last
    }

    /**
     * The occurrences of [master] and its [overrides] that touch [window], in [viewZone].
     * An override that was moved out of the window disappears from it, and one moved in appears.
     */
    fun occurrences(master: Item, overrides: List<Item>, window: DayRange, viewZone: TimeZone, collection: Collection, mine: Set<String> = emptySet()): List<Instance> {
        val duration = master.duration
        val byRid = overrides.associateBy { wallInSeries(master, it.recurrenceId!!) }
        val (winStart, winEnd) = window.instants(viewZone)
        val out = ArrayList<Instance>()
        if (!master.isRecurring) {
            build(master, master, master.start, master.end, master.start.local, collection, viewZone, mine)?.let { if (touches(it, window, winStart, winEnd)) out += it }
            return out
        }
        // The window, in the series' own wall time, widened by one occurrence's length so one
        // that began before the window and runs into it is found, and by a day either side, as
        // wall time and instants part ways around a clock change.
        val zone = seriesZone(master)
        val from: LocalDateTime
        val to: LocalDateTime
        if (zone != null) {
            from = winStart.atZone(zone).toLocalDateTime().minus(duration).minusDays(1)
            to = winEnd.atZone(zone).toLocalDateTime().plusDays(1)
        } else {
            from = window.first.atStartOfDay().minus(duration).minusDays(1)
            to = window.last.plusDays(2).atStartOfDay()
        }
        for (t in recurrenceSet(master).occurrences(from).takeWhile { it < to }) {
            if (t in byRid) continue
            val s = master.start.withLocal(t)
            val e = s.plus(duration)
            build(master, master, s, e, t, collection, viewZone, mine)?.let { if (touches(it, window, winStart, winEnd)) out += it }
        }
        for ((rid, o) in byRid) {
            if (o.status == Status.CANCELLED) continue
            build(master, o, o.start, o.end, rid, collection, viewZone, mine)?.let { if (touches(it, window, winStart, winEnd)) out += it }
        }
        return out
    }

    /**
     * Whether [i] is on a day of [window]: a whole-day one by its dates, which never pass through
     * an instant; a timed one by its instants, where one of no length counts at its start, so one
     * at midnight is on the day it begins.
     */
    private fun touches(i: Instance, window: DayRange, winStart: Instant, winEnd: Instant): Boolean =
        if (i.allDay) i.days.overlaps(window) else i.start < winEnd && (i.end > winStart || (i.end == i.start && i.start >= winStart))

    private fun build(master: Item, item: Item, start: TimeSpec, end: TimeSpec, occurrence: LocalDateTime, collection: Collection, viewZone: TimeZone, mine: Set<String>): Instance? {
        // A task with no date is in the task list only, not on any day.
        if (item.isTask && Tasks.NO_DATE in item.extra) return null
        val s = start.instant(viewZone)
        var e = end.instant(viewZone)
        if (e < s) e = s
        return Instance(
            key = InstanceKey(master.id, occurrence),
            itemId = item.id,
            masterId = master.id,
            collectionId = collection.id,
            title = item.title,
            location = item.location,
            color = item.color ?: collection.shownColor,
            allDay = start.isAllDay,
            start = s,
            end = e,
            startLocal = start.localIn(viewZone),
            endLocal = end.localIn(viewZone),
            recurring = master.isRecurring,
            status = item.status,
            busy = item.busy,
            isTask = item.isTask,
            done = item.isDone,
            icon = item.icon,
            hasAlarms = item.alarms.isNotEmpty(),
            readOnly = collection.readOnly,
            zoneDiffers = start is TimeSpec.Zoned && start.zone.offsetAt(s) != viewZone.offsetAt(s),
            attendeeCount = item.attendees.size,
            selfPartstat = Invites.self(item, mine)?.partstat,
            organizer = (item.organizer ?: master.organizer)?.let(Invites::norm),
        )
    }

    /** How many occurrences a series has from [from] on (all of them with null); null when endless. */
    fun countFrom(master: Item, from: LocalDateTime?, cap: Int = 10_000): Int? {
        if (!master.isRecurring) return 1
        if (master.rules.any { !it.isFinite }) return null
        val n = recurrenceSet(master).occurrences(from).take(cap + 1).count()
        return if (n > cap) null else n
    }

    /** The occurrences of a series before [cut], counted, for a COUNT that must stay right after a split. */
    fun countBefore(master: Item, cut: LocalDateTime, cap: Int = 100_000): Int =
        recurrenceSet(master).occurrences().takeWhile { it < cut }.take(cap).count()

    /** Duration of a whole-day span in days, at least one. */
    fun days(item: Item): Long = Duration.between(item.start.local, item.end.local).toDays().coerceAtLeast(1)
}
