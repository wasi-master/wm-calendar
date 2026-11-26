package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDateTime
import kotlin.time.Instant

/** One reminder that should ring: for one occurrence, from one of its alarms. */
data class DueAlarm(
    /** The same for the same meeting in two calendars, so it rings once. */
    val key: String,
    val itemId: Long,
    val masterId: Long,
    val occurrence: LocalDateTime,
    val title: String,
    val location: String,
    val start: Instant,
    val end: Instant,
    val allDay: Boolean,
    val fireAt: Instant,
    val level: AlertLevel,
    val collectionId: Long,
    val color: Int,
    val minutesBefore: Int,
)

/** Where one reminder has got to. */
enum class ReminderState { PENDING, ARMED, FIRED, SNOOZED, DISMISSED, MISSED }

data class ReminderRecord(
    val key: String,
    val itemId: Long,
    val fireAt: Instant,
    val state: ReminderState,
    val armedAt: Instant?,
    val firedAt: Instant?,
    val snoozeUntil: Instant?,
    val latencyMs: Long?,
    val title: String,
)

/** Pure arithmetic of which alarms of which occurrences ring, and when. */
object ReminderPlanner {
    /** How far ahead reminders are planned; the alarm queue holds the next few of these. */
    const val HORIZON_DAYS = 8L

    /** How many alarms are set with the system at once; the rest wait their turn. */
    const val ARM_AT_ONCE = 8

    fun key(uid: String, occurrence: LocalDateTime, alarm: Alarm): String =
        "$uid|$occurrence|${alarm.at?.toEpochMilli() ?: alarm.minutesBefore}|${if (alarm.fromEnd) "e" else "s"}"

    /**
     * The alarms of [instances] that ring in [from, to). Duplicates by key (the same meeting in
     * two calendars) collapse to one. [owned] says whether WM Calendar raises a calendar's reminders.
     */
    fun due(
        instances: List<Instance>,
        items: (Long) -> Item?,
        uidOf: (Long) -> String?,
        owned: (Long) -> Boolean,
        defaultLevel: (Long) -> AlertLevel,
        from: Instant,
        to: Instant,
    ): List<DueAlarm> {
        val out = LinkedHashMap<String, DueAlarm>()
        // An alarm at a fixed moment is one moment for the whole series, not one per occurrence:
        // it rings once, for the first occurrence, instead of once for every one in the window.
        val fixed = HashSet<String>()
        for (i in instances.sortedBy { it.start }) {
            if (!owned(i.collectionId) || i.status == Status.CANCELLED || i.selfPartstat == Partstat.DECLINED) continue
            val item = items(i.itemId) ?: continue
            val uid = uidOf(i.masterId) ?: item.uid
            for (a in item.alarms) {
                val fire = a.fireAt(i.start, i.end)
                if (fire < from || fire >= to) continue
                val key = key(uid, i.key.occurrence, a)
                if (a.at != null && key !in out && !fixed.add("$uid|${a.at.toEpochMilli()}")) continue
                out.getOrPut(key) {
                    DueAlarm(
                        key, i.itemId, i.masterId, i.key.occurrence, i.title, i.location, i.start, i.end, i.allDay, fire,
                        a.level ?: defaultLevel(i.collectionId), i.collectionId, i.color, a.minutesBefore,
                    )
                }
            }
        }
        return out.values.sortedBy { it.fireAt }
    }
}
