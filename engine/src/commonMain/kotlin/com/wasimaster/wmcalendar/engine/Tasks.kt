package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import com.wasimaster.wmsuite.calendar.RecurrenceExpander
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.time.Duration
import kotlin.time.Instant

/** What tasks need beyond events: a due date that may be missing, done and not done, and repeating ones that move on. */
object Tasks {
    const val NO_DATE = IcsCodec.EXTRA_NO_START

    /** Where a task sits in the list. */
    enum class Group { OVERDUE, TODAY, TOMORROW, WEEK, LATER, SOMEDAY, DONE }

    /** The moment a task is for: its due time, else its start, else none. */
    fun whenOf(task: Item): TimeSpec? = task.due ?: if (NO_DATE in task.extra) null else task.start

    fun hasDate(task: Item): Boolean = whenOf(task) != null

    /**
     * The day a task is for, on the person's clock in [zone]: a task due at 09:00 in New York is
     * on the next day in Dhaka. A whole-day or floating one is on its own date anywhere.
     */
    fun dayOf(task: Item, zone: TimeZone): LocalDate? = whenOf(task)?.localIn(zone)?.toLocalDate()

    /** Where [task] sits in the list on [today], the person being in [zone]. */
    fun group(task: Item, today: LocalDate, zone: TimeZone = TimeZone.systemDefault()): Group {
        if (task.isDone) return Group.DONE
        val day = dayOf(task, zone) ?: return Group.SOMEDAY
        return when {
            day.isBefore(today) -> Group.OVERDUE
            day == today -> Group.TODAY
            day == today.plusDays(1) -> Group.TOMORROW
            day.isBefore(today.plusDays(7)) -> Group.WEEK
            else -> Group.LATER
        }
    }

    /** High first (1), then by when, then by title; no priority (0) sorts with the lowest. */
    val order: Comparator<Item> = compareBy<Item> { if (it.priority == 0) 10 else it.priority }
        // On one clock: two tasks due in different zones go by which comes first.
        .thenBy(nullsLast()) { whenOf(it)?.localIn(TimeZone.systemDefault()) }
        .thenBy { it.title.lowercase() }

    /**
     * [task] marked done at [now]. A repeating task moves on to its next date instead, as
     * tasks.org and OpenTasks do, and is done only after its last one.
     */
    fun complete(task: Item, now: Instant): Item {
        if (task.isRecurring) {
            val next = Expansion.recurrenceSet(task).occurrences(task.start.local.plusSeconds(1)).firstOrNull()
            if (next != null) {
                val shift = Duration.between(task.start.local, next)
                // COUNT counts the rule's own dates, skipped ones too, so it goes down by every one passed.
                // An extra date (RDATE) as the new start is not one of them, yet DTSTART always counts: one more.
                val rules = task.rules.map { r ->
                    r.count?.let { c ->
                        val zone = Expansion.seriesZone(task)
                        val passed = RecurrenceExpander.expand(r, task.start.local, zone).takeWhile { it < next }.count()
                        val onRule = RecurrenceExpander.expand(r, task.start.local, zone, next).firstOrNull() == next
                        r.copy(count = ((c - passed).coerceAtLeast(0) + if (onRule) 0 else 1).coerceAtLeast(1))
                    } ?: r
                }
                val last = task.rules.any { it.count == 1 }
                if (!last) return task.copy(
                    start = task.start.withLocal(next), end = task.end.plus(shift), due = task.due?.plus(shift),
                    rules = rules, rdates = task.rdates.filter { Expansion.wallInSeries(task, it) >= next },
                    status = Status.NEEDS_ACTION, percent = 0, completedAt = null,
                    extra = task.extra + ("X-WM-LAST-DONE" to now.toString()),
                )
            }
        }
        return task.copy(status = Status.COMPLETED, completedAt = now, percent = 100)
    }

    fun reopen(task: Item): Item = task.copy(status = Status.NEEDS_ACTION, completedAt = null, percent = 0)

    /** A new task in [collectionId]: on [day] (at [time] if given), or with no date at all. */
    fun new(collectionId: Long, title: String, day: LocalDate?, time: LocalTime? = null, zone: TimeZone? = null, today: LocalDate, priority: Int = 0, parentUid: String? = null): Item {
        val uid = EditPlanner.newUid()
        val spec: TimeSpec = when {
            day == null -> TimeSpec.AllDay(today)
            time == null -> TimeSpec.AllDay(day)
            else -> TimeSpec.at(day.atTime(time), zone)
        }
        return Item(
            collectionId = collectionId, uid = uid, type = ItemType.TASK, title = title, start = spec,
            end = if (spec.isAllDay) spec.plus(Duration.ofDays(1)) else spec.plus(Duration.ofMinutes(30)),
            due = if (day == null) null else spec, status = Status.NEEDS_ACTION, busy = false, priority = priority, parentUid = parentUid,
            extra = if (day == null) mapOf(NO_DATE to "1") else emptyMap(),
        )
    }

    /** [task] given a date (or none). */
    fun withDate(task: Item, day: LocalDate?, time: LocalTime?, zone: TimeZone?, today: LocalDate): Item {
        if (day == null) return task.copy(start = TimeSpec.AllDay(today), end = TimeSpec.AllDay(today.plusDays(1)), due = null, extra = task.extra + (NO_DATE to "1"))
        val spec: TimeSpec = if (time == null) TimeSpec.AllDay(day) else TimeSpec.at(day.atTime(time), zone)
        val length = if (spec.isAllDay) Duration.ofDays(1) else task.duration.takeIf { !task.isAllDay && !it.isZero } ?: Duration.ofMinutes(30)
        return task.copy(start = spec, end = spec.plus(length), due = spec, extra = task.extra - NO_DATE)
    }

    /** [task] put into a slot of the calendar, as time blocked for it. */
    fun schedule(task: Item, start: LocalDateTime, length: Duration, zone: TimeZone?): Item {
        val s = TimeSpec.at(start, zone)
        return task.copy(start = s, end = s.plus(length), due = task.due ?: s.plus(length), extra = task.extra - NO_DATE)
    }

    /** Subtasks of [parent] among [all], in list order. */
    fun children(parent: Item, all: List<Item>): List<Item> = all.filter { it.parentUid == parent.uid }.sortedWith(order)
}
