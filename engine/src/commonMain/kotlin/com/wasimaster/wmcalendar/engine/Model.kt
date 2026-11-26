package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.calendar.RecurrenceRule
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlin.time.Duration
import kotlin.time.Instant

/** Where a calendar's events come from. */
enum class SourceKind { LOCAL, DEVICE, CALDAV, GOOGLE, MSGRAPH, ICS_URL, ICS_FOLDER, CONTACTS, TASKS_PROVIDER, GOOGLE_TASKS, HOLIDAYS }

/** Which copy of a calendar the app uses, when the same one is reachable more than one way. */
enum class Route { ACTIVE, SHADOW, PENDING }

/** Who raises the reminders for a calendar. */
enum class AlertOwner { WM, SYSTEM, NONE }

/** What a calendar may hold. */
enum class CollectionType { EVENTS, TASKS, BOTH }

/** A calendar or task list, from one account. */
data class Collection(
    val id: Long = 0,
    val accountId: Long,
    val source: SourceKind,
    val name: String,
    /** The person's own name for it, over [name]. */
    val nameOverride: String? = null,
    val color: Int,
    val colorOverride: Int? = null,
    val type: CollectionType = CollectionType.EVENTS,
    val readOnly: Boolean = false,
    val visible: Boolean = true,
    val syncEnabled: Boolean = true,
    val route: Route = Route.ACTIVE,
    val key: String? = null,
    val remoteId: String? = null,
    val alertOwner: AlertOwner = AlertOwner.WM,
    /** Reminders a new event here starts with, in minutes before; all-day ones separately. */
    val defaultAlarms: List<Int> = listOf(10),
    val defaultAllDayAlarms: List<Int> = listOf(-9 * 60),
    val order: Int = 0,
    val isHolidays: Boolean = false,
    val zone: String? = null,
) {
    val title: String get() = nameOverride?.takeIf { it.isNotBlank() } ?: name
    val shownColor: Int get() = colorOverride ?: color
    val holdsEvents: Boolean get() = type != CollectionType.TASKS
    val holdsTasks: Boolean get() = type != CollectionType.EVENTS
}

/** An account a calendar belongs to; local calendars sit under one of kind LOCAL. */
data class Account(
    val id: Long = 0,
    val kind: SourceKind,
    val label: String,
    val user: String = "",
    val baseUrl: String = "",
    val state: AccountState = AccountState.OK,
    val lastSuccess: Instant? = null,
    val lastError: String? = null,
)

enum class AccountState { SETUP, OK, NEEDS_AUTH, DISABLED }

enum class ItemType { EVENT, TASK }

enum class Status { NONE, CONFIRMED, TENTATIVE, CANCELLED, NEEDS_ACTION, IN_PROCESS, COMPLETED }

enum class Privacy { PUBLIC, PRIVATE, CONFIDENTIAL }

/** How loud a reminder is. */
enum class AlertLevel { SILENT, NOTIFY, ALARM, FULLSCREEN }

/** A reminder: before or after the start or end, or at a fixed moment. */
data class Alarm(
    /** Minutes before the anchor; negative is after. */
    val minutesBefore: Int = 10,
    val fromEnd: Boolean = false,
    val at: Instant? = null,
    val level: AlertLevel? = null,
    val id: Long = 0,
) {
    fun fireAt(start: Instant, end: Instant): Instant = at ?: (if (fromEnd) end else start).minus(Duration.ofMinutes(minutesBefore.toLong()))
}

enum class Partstat { NEEDS_ACTION, ACCEPTED, DECLINED, TENTATIVE, DELEGATED }

data class Attendee(
    val email: String,
    val name: String = "",
    val partstat: Partstat = Partstat.NEEDS_ACTION,
    val optional: Boolean = false,
    val isSelf: Boolean = false,
    val isOrganizer: Boolean = false,
) {
    val label: String get() = name.ifBlank { email }
}

/**
 * An event or a task: a whole series' master, a one-off, or one changed occurrence of a series
 * ([recurrenceId] set, [masterId] pointing at its series).
 *
 * [end] is exclusive: a whole-day event on the 5th ends on the 6th.
 */
data class Item(
    val id: Long = 0,
    val collectionId: Long,
    val uid: String,
    val type: ItemType = ItemType.EVENT,
    val title: String = "",
    val description: String = "",
    val location: String = "",
    val url: String = "",
    val color: Int? = null,
    val start: TimeSpec,
    val end: TimeSpec = start.plus(if (start.isAllDay) Duration.ofDays(1) else Duration.ofHours(1)),
    val rules: List<RecurrenceRule> = emptyList(),
    val rdates: List<TimeSpec> = emptyList(),
    val exdates: List<TimeSpec> = emptyList(),
    val recurrenceId: TimeSpec? = null,
    val masterId: Long? = null,
    val status: Status = Status.NONE,
    /** False marks the time free ("transparent"). */
    val busy: Boolean = true,
    val privacy: Privacy = Privacy.PUBLIC,
    val alarms: List<Alarm> = emptyList(),
    val attendees: List<Attendee> = emptyList(),
    val organizer: String? = null,
    val categories: List<String> = emptyList(),
    /** An emoji or sticker id drawn on the event. */
    val icon: String? = null,
    val due: TimeSpec? = null,
    val completedAt: Instant? = null,
    val priority: Int = 0,
    val percent: Int = 0,
    val parentUid: String? = null,
    val sequence: Int = 0,
    /** Properties this model does not hold, as written, so a round trip keeps them. */
    val extra: Map<String, String> = emptyMap(),
    val created: Instant? = null,
    val modified: Instant? = null,
) {
    val isRecurring: Boolean get() = rules.isNotEmpty() || rdates.isNotEmpty()
    val isOverride: Boolean get() = recurrenceId != null
    val isAllDay: Boolean get() = start.isAllDay
    /** Wall time between start and end; real time when they are in different zones, as a flight's are. */
    val duration: Duration
        get() {
            val s = start
            val e = end
            val d = if (s is TimeSpec.Zoned && e is TimeSpec.Zoned && s.zone != e.zone) Duration.between(s.instant(s.zone), e.instant(e.zone)) else Duration.between(s.local, e.local)
            return if (d.isNegative() || d.isZero) Duration.ofMinutes(if (isAllDay) 1440 else 0) else d
        }
    val isTask: Boolean get() = type == ItemType.TASK
    val isDone: Boolean get() = status == Status.COMPLETED
}

/** Identifies one occurrence: the series' item and the wall time it would have started at. */
data class InstanceKey(val itemId: Long, val occurrence: LocalDateTime)

/**
 * One occurrence on the screen. Times are already in the view's zone; [startDay] and [endDay]
 * are the days it touches there (both included).
 */
data class Instance(
    val key: InstanceKey,
    /** The item holding this occurrence's details: the master, or its override. */
    val itemId: Long,
    val masterId: Long,
    val collectionId: Long,
    val title: String,
    val location: String,
    val color: Int,
    val allDay: Boolean,
    val start: Instant,
    val end: Instant,
    val startLocal: LocalDateTime,
    val endLocal: LocalDateTime,
    val recurring: Boolean,
    val status: Status,
    val busy: Boolean,
    val isTask: Boolean = false,
    val done: Boolean = false,
    val icon: String? = null,
    val hasAlarms: Boolean = false,
    val readOnly: Boolean = false,
    val zoneDiffers: Boolean = false,
    val attendeeCount: Int = 0,
    val selfPartstat: Partstat? = null,
    /** Who sent the invitation, lower case; null for the person's own events. */
    val organizer: String? = null,
) {
    val startDay: LocalDate get() = startLocal.toLocalDate()

    /** The last day touched: an event ending at midnight does not touch the day it ends on. */
    val endDay: LocalDate
        get() {
            val d = endLocal.toLocalDate()
            return if (endLocal.toLocalTime() == LocalTime.MIDNIGHT && endLocal > startLocal) d.minusDays(1) else d
        }

    val days: DayRange get() = DayRange(startDay, maxOf(startDay, endDay))
    val spansDays: Boolean get() = allDay || endDay > startDay
    val durationMinutes: Long get() = Duration.between(start, end).toMinutes()
}

/** What one day holds, without the occurrences themselves: for the year heat map, month dots and widgets. */
data class DayDigest(val date: LocalDate, val count: Int, val busyMinutes: Int, val colors: List<Int>)

/** Which occurrences a change to a series applies to. */
enum class EditScope { THIS, FOLLOWING, ALL }
