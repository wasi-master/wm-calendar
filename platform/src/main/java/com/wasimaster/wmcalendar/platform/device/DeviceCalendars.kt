package com.wasimaster.wmcalendar.platform.device

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Reminders
import androidx.core.content.ContextCompat
import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.AlertLevel
import com.wasimaster.wmcalendar.engine.Attendee
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.Privacy
import com.wasimaster.wmcalendar.engine.Status
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toKotlinLocalDate
import kotlinx.datetime.toKotlinLocalDateTime
import kotlin.time.Duration
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import java.time.format.DateTimeFormatter

/** A calendar in Android's calendar provider. */
data class DeviceCalendar(
    val id: Long,
    val accountName: String,
    val accountType: String,
    val name: String,
    val color: Int,
    val accessLevel: Int,
    val visible: Boolean,
    val syncEvents: Boolean,
    val ownerAccount: String?,
    val syncId: String?,
    val calSync1: String?,
    val calName: String?,
) {
    val writable: Boolean get() = accessLevel >= Calendars.CAL_ACCESS_CONTRIBUTOR
    val readable: Boolean get() = accessLevel >= Calendars.CAL_ACCESS_READ
}

/**
 * Android's calendar provider: what Google's sync, DAVx5, Samsung and the rest keep on the
 * phone. Read whole into series, and written back one event at a time in single batches,
 * so a half-written event never reaches the provider.
 */
object DeviceCalendars {
    /** Where an item mirrored from the provider keeps the provider's event id. */
    const val EXTRA_ID = "device:id"

    fun canRead(context: Context) = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
    fun canWrite(context: Context) = ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /** Null when the provider could not be asked, which must not read as "every calendar is gone". */
    fun calendars(cr: ContentResolver): List<DeviceCalendar>? {
        val cols = arrayOf(
            Calendars._ID, Calendars.ACCOUNT_NAME, Calendars.ACCOUNT_TYPE, Calendars.CALENDAR_DISPLAY_NAME, Calendars.CALENDAR_COLOR,
            Calendars.CALENDAR_ACCESS_LEVEL, Calendars.VISIBLE, Calendars.SYNC_EVENTS, Calendars.OWNER_ACCOUNT, Calendars._SYNC_ID,
            Calendars.CAL_SYNC1, Calendars.NAME,
        )
        return cr.query(Calendars.CONTENT_URI, cols, null, null, Calendars._ID)?.use { c ->
            buildList {
                while (c.moveToNext()) add(
                    DeviceCalendar(
                        c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getString(3) ?: c.getString(11) ?: "", c.getInt(4),
                        c.getInt(5), c.getInt(6) != 0, c.getInt(7) != 0, c.getString(8), c.getString(9), c.getString(10), c.getString(11),
                    ),
                )
            }
        }
    }

    private val EVENT_COLS = arrayOf(
        Events._ID, Events.TITLE, Events.DESCRIPTION, Events.EVENT_LOCATION, Events.DTSTART, Events.DTEND, Events.DURATION,
        Events.EVENT_TIMEZONE, Events.EVENT_END_TIMEZONE, Events.ALL_DAY, Events.RRULE, Events.RDATE, Events.EXDATE,
        Events.ORIGINAL_ID, Events.ORIGINAL_INSTANCE_TIME, Events.STATUS, Events.AVAILABILITY, Events.ACCESS_LEVEL,
        Events.EVENT_COLOR, Events.UID_2445, Events.ORGANIZER, Events.HAS_ALARM, Events.ORIGINAL_SYNC_ID, Events._SYNC_ID,
    )

    private class Row(
        val id: Long, val item: Item, val originalId: Long?, val originalSyncId: String?, val originalTime: Long?, val cancelled: Boolean, val syncId: String?,
    )

    /**
     * Every event of [calendarId] as series, plus a fingerprint of what was read, so a run that
     * finds nothing new can stop there.
     */
    fun read(cr: ContentResolver, calendarId: Long, ownerAccount: String?, defaultZone: TimeZone): Pair<List<IcsSeries>, String> {
        val rows = ArrayList<Row>()
        val digest = java.security.MessageDigest.getInstance("SHA-1")
        // A null cursor is a provider that could not be reached, not an empty calendar to clear here.
        (cr.query(Events.CONTENT_URI, EVENT_COLS, "${Events.CALENDAR_ID} = ? AND ${Events.DELETED} = 0", arrayOf(calendarId.toString()), Events._ID)
            ?: error("Calendar provider unavailable")).use { c ->
            while (c.moveToNext()) {
                for (i in EVENT_COLS.indices) digest.update((c.getString(i) ?: "").toByteArray()).also { digest.update(0) }
                rowOf(c, defaultZone)?.let { rows += it }
            }
        }
        if (rows.isEmpty()) return emptyList<IcsSeries>() to "empty"
        val ids = rows.map { it.id }
        val reminders = children(cr, Reminders.CONTENT_URI, arrayOf(Reminders.EVENT_ID, Reminders.MINUTES, Reminders.METHOD), Reminders.EVENT_ID, ids) { c ->
            val minutes = c.getInt(1)
            if (minutes < 0) null else Alarm(minutesBefore = minutes, level = if (c.getInt(2) == Reminders.METHOD_ALARM) AlertLevel.ALARM else null)
        }
        val attendees = children(
            cr, Attendees.CONTENT_URI,
            arrayOf(Attendees.EVENT_ID, Attendees.ATTENDEE_EMAIL, Attendees.ATTENDEE_NAME, Attendees.ATTENDEE_STATUS, Attendees.ATTENDEE_TYPE, Attendees.ATTENDEE_RELATIONSHIP),
            Attendees.EVENT_ID, ids,
        ) { c ->
            val email = c.getString(1)?.takeIf { it.isNotBlank() } ?: return@children null
            Attendee(
                email = email, name = c.getString(2) ?: "",
                partstat = when (c.getInt(3)) {
                    Attendees.ATTENDEE_STATUS_ACCEPTED -> Partstat.ACCEPTED; Attendees.ATTENDEE_STATUS_DECLINED -> Partstat.DECLINED
                    Attendees.ATTENDEE_STATUS_TENTATIVE -> Partstat.TENTATIVE; else -> Partstat.NEEDS_ACTION
                },
                optional = c.getInt(4) == Attendees.TYPE_OPTIONAL,
                isOrganizer = c.getInt(5) == Attendees.RELATIONSHIP_ORGANIZER,
                isSelf = ownerAccount != null && email.equals(ownerAccount, ignoreCase = true),
            )
        }
        for (r in rows) for (v in listOf(reminders[r.id], attendees[r.id])) v?.let { digest.update(it.toString().toByteArray()) }
        val fingerprint = digest.digest().joinToString("") { "%02x".format(it) }

        val withChildren = rows.associate { r -> r.id to r.item.copy(alarms = reminders[r.id].orEmpty().distinct(), attendees = attendees[r.id].orEmpty()) }
        val masters = rows.filter { it.originalId == null && it.originalSyncId == null }
        val bySync = masters.filter { it.syncId != null }.associateBy { it.syncId }
        val byId = masters.associateBy { it.id }
        val overrides = HashMap<Long, MutableList<Item>>()
        val cancelled = HashMap<Long, MutableList<TimeSpec>>()
        for (r in rows) {
            if (r.originalId == null && r.originalSyncId == null) continue
            val master = (r.originalId?.let { byId[it] } ?: r.originalSyncId?.let { bySync[it] }) ?: continue
            val m = withChildren[master.id]!!
            val rid = r.originalTime?.let { t -> instanceSpec(m.start, t, defaultZone) } ?: continue
            if (r.cancelled) cancelled.getOrPut(master.id) { ArrayList() } += rid
            else overrides.getOrPut(master.id) { ArrayList() } += withChildren[r.id]!!.copy(uid = m.uid, recurrenceId = rid)
        }
        val series = masters.map { r ->
            val m = withChildren[r.id]!!.let { m -> cancelled[r.id]?.let { m.copy(exdates = (m.exdates + it).distinct()) } ?: m }
            IcsSeries(m, if (m.isRecurring) overrides[r.id].orEmpty() else emptyList())
        }
        return series to fingerprint
    }

    /** The wall time, in the series' own kind of time, of the occurrence at provider instant [millis]. */
    private fun instanceSpec(start: TimeSpec, millis: Long, defaultZone: TimeZone): TimeSpec = when (start) {
        is TimeSpec.AllDay -> TimeSpec.AllDay(Instant.ofEpochMilli(millis).atZone(TimeZone.UTC).toLocalDate())
        is TimeSpec.Zoned -> TimeSpec.Zoned(Instant.ofEpochMilli(millis).atZone(start.zone).toLocalDateTime(), start.zone)
        is TimeSpec.Floating -> TimeSpec.Floating(Instant.ofEpochMilli(millis).atZone(defaultZone).toLocalDateTime())
    }

    private fun <T> children(cr: ContentResolver, uri: android.net.Uri, cols: Array<String>, key: String, ids: List<Long>, map: (Cursor) -> T?): Map<Long, List<T>> {
        val out = HashMap<Long, MutableList<T>>()
        for (chunk in ids.chunked(400)) {
            cr.query(uri, cols, "$key IN (${chunk.joinToString(",")})", null, null)?.use { c ->
                while (c.moveToNext()) map(c)?.let { out.getOrPut(c.getLong(0)) { ArrayList() } += it }
            }
        }
        return out
    }

    private fun rowOf(c: Cursor, defaultZone: TimeZone): Row? {
        val id = c.getLong(0)
        if (c.isNull(4)) return null
        val dtstart = c.getLong(4)
        val allDay = c.getInt(9) != 0
        val zone = c.getString(7)?.let { runCatching { TimeZone.of(it) }.getOrNull() } ?: defaultZone
        val endZone = c.getString(8)?.let { runCatching { TimeZone.of(it) }.getOrNull() } ?: zone
        val start: TimeSpec = if (allDay) TimeSpec.AllDay(Instant.ofEpochMilli(dtstart).atZone(TimeZone.UTC).toLocalDate())
        else TimeSpec.Zoned(Instant.ofEpochMilli(dtstart).atZone(zone).toLocalDateTime(), zone)
        val rrule = c.getString(10)?.takeIf { it.isNotBlank() }
        val rules = rrule?.split('\n')?.mapNotNull { RRuleCodec.parseOrNull(it.trim()) }.orEmpty()
        val end: TimeSpec = when {
            !c.isNull(5) && (rules.isEmpty() || c.isNull(6)) -> {
                val e = c.getLong(5)
                if (allDay) TimeSpec.AllDay(Instant.ofEpochMilli(e).atZone(TimeZone.UTC).toLocalDate())
                else TimeSpec.Zoned(Instant.ofEpochMilli(e).atZone(endZone).toLocalDateTime(), endZone)
            }
            else -> c.getString(6)?.let { providerDuration(it) }?.let { start.plus(it) } ?: start.plus(if (allDay) Duration.ofDays(1) else Duration.ofHours(1))
        }.let { e -> if (start.isAllDay && e.date <= start.date) start.plus(Duration.ofDays(1)) else if (e < start) start else e }
        val status = when (c.getInt(15)) {
            Events.STATUS_TENTATIVE -> Status.TENTATIVE
            Events.STATUS_CONFIRMED -> Status.CONFIRMED
            Events.STATUS_CANCELED -> Status.CANCELLED
            else -> Status.NONE
        }
        val uid = c.getString(19)?.takeIf { it.isNotBlank() } ?: "device:$id"
        val item = Item(
            collectionId = 0, uid = uid, title = c.getString(1) ?: "", description = c.getString(2) ?: "", location = c.getString(3) ?: "",
            start = start, end = end, rules = rules,
            rdates = dates(c.getString(11), start), exdates = dates(c.getString(12), start),
            status = status, busy = c.getInt(16) != Events.AVAILABILITY_FREE,
            privacy = when (c.getInt(17)) { Events.ACCESS_PRIVATE -> Privacy.PRIVATE; Events.ACCESS_CONFIDENTIAL -> Privacy.CONFIDENTIAL; else -> Privacy.PUBLIC },
            color = if (c.isNull(18)) null else c.getInt(18),
            organizer = c.getString(20)?.takeIf { '@' in it },
            extra = mapOf(EXTRA_ID to id.toString()),
        )
        return Row(id, item, if (c.isNull(13)) null else c.getLong(13), c.getString(22), if (c.isNull(14)) null else c.getLong(14), status == Status.CANCELLED, c.getString(23))
    }

    /**
     * The provider's DURATION: RFC 5545 ("PT1H30M"), or the form Google's sync adapter and older
     * versions of this app write, seconds with no T ("P3600S"), which RFC parsing rejects and
     * which read as an hour for every repeating event.
     */
    private fun providerDuration(v: String): Duration? = IcsCodec.parseDuration(v)
        ?: Regex("""([+-])?P(\d+)([WDHMS])""").matchEntire(v.trim().uppercase())?.let { m ->
            val n = m.groupValues[2].toLong()
            val d = when (m.groupValues[3]) {
                "W" -> Duration.ofDays(n * 7)
                "D" -> Duration.ofDays(n)
                "H" -> Duration.ofHours(n)
                "M" -> Duration.ofMinutes(n)
                else -> Duration.ofSeconds(n)
            }
            if (m.groupValues[1] == "-") -d else d
        }

    private val BASIC = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")

    /** The provider's RDATE/EXDATE text: "TZID;v1,v2" or "v1,v2", values UTC ("…Z"), local or dates. */
    private fun dates(text: String?, start: TimeSpec): List<TimeSpec> {
        if (text.isNullOrBlank()) return emptyList()
        val (tz, values) = if (';' in text) text.substringBefore(';') to text.substringAfter(';') else null to text
        val zone = tz?.let { runCatching { TimeZone.of(it) }.getOrNull() }
        return values.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { v ->
            runCatching {
                when {
                    v.length == 8 -> TimeSpec.AllDay(java.time.LocalDate.parse(v, DateTimeFormatter.BASIC_ISO_DATE).toKotlinLocalDate())
                    v.endsWith("Z") -> {
                        val instant = java.time.LocalDateTime.parse(v.dropLast(1).take(15), BASIC).toKotlinLocalDateTime().toInstant(TimeZone.UTC)
                        when (start) {
                            is TimeSpec.AllDay -> TimeSpec.AllDay(instant.atZone(TimeZone.UTC).toLocalDate())
                            is TimeSpec.Zoned -> TimeSpec.Zoned(instant.atZone(start.zone).toLocalDateTime(), start.zone)
                            is TimeSpec.Floating -> TimeSpec.Floating(instant.atZone(TimeZone.currentSystemDefault()).toLocalDateTime())
                        }
                    }
                    else -> {
                        val local = java.time.LocalDateTime.parse(v.take(15), BASIC).toKotlinLocalDateTime()
                        if (start is TimeSpec.AllDay) TimeSpec.AllDay(local.toLocalDate()) else start.withLocal(local).let { s ->
                            if (zone != null && s is TimeSpec.Zoned && s.zone != zone) TimeSpec.Zoned(local.atZone(zone).withZoneSameInstant(s.zone).toLocalDateTime(), s.zone) else s
                        }
                    }
                }
            }.getOrNull()
        }
    }

    // ---- writing ----

    private fun utc(t: TimeSpec, zone: TimeZone): String = when (t) {
        is TimeSpec.AllDay -> t.date.toJavaLocalDate().format(DateTimeFormatter.BASIC_ISO_DATE)
        else -> t.instant(zone).toJavaInstant().atOffset(java.time.ZoneOffset.UTC).format(BASIC) + "Z"
    }

    private fun millis(t: TimeSpec, zone: TimeZone): Long = when (t) {
        is TimeSpec.AllDay -> t.date.atStartOfDay(TimeZone.UTC).toInstant().toEpochMilli()
        else -> t.instant(zone).toEpochMilli()
    }

    private fun values(i: Item, calendarId: Long, zone: TimeZone, master: Pair<Long, Item>?): ContentValues = ContentValues().apply {
        put(Events.CALENDAR_ID, calendarId)
        put(Events.TITLE, i.title)
        put(Events.DESCRIPTION, i.description)
        put(Events.EVENT_LOCATION, i.location)
        put(Events.ALL_DAY, if (i.isAllDay) 1 else 0)
        put(Events.DTSTART, millis(i.start, zone))
        put(Events.EVENT_TIMEZONE, if (i.isAllDay) "UTC" else (i.start.zoneId ?: zone.id))
        if (i.isRecurring && master == null) {
            put(Events.RRULE, i.rules.joinToString("\n") { RRuleCodec.format(it) }.ifEmpty { null })
            put(Events.RDATE, i.rdates.takeIf { it.isNotEmpty() }?.joinToString(",") { utc(it, zone) })
            put(Events.EXDATE, i.exdates.takeIf { it.isNotEmpty() }?.joinToString(",") { utc(it, zone) })
            val d = i.duration
            put(Events.DURATION, if (i.isAllDay) "P${d.toDays().coerceAtLeast(1)}D" else "PT${d.seconds}S")
            putNull(Events.DTEND)
        } else {
            put(Events.DTEND, millis(i.end, zone))
            put(Events.EVENT_END_TIMEZONE, if (i.isAllDay) "UTC" else (i.end.zoneId ?: zone.id))
            putNull(Events.DURATION)
            if (master == null) {
                putNull(Events.RRULE); putNull(Events.RDATE); putNull(Events.EXDATE)
            }
        }
        put(Events.STATUS, when (i.status) { Status.TENTATIVE -> Events.STATUS_TENTATIVE; Status.CANCELLED -> Events.STATUS_CANCELED; else -> Events.STATUS_CONFIRMED })
        put(Events.AVAILABILITY, if (i.busy) Events.AVAILABILITY_BUSY else Events.AVAILABILITY_FREE)
        put(Events.ACCESS_LEVEL, when (i.privacy) { Privacy.PRIVATE -> Events.ACCESS_PRIVATE; Privacy.CONFIDENTIAL -> Events.ACCESS_CONFIDENTIAL; else -> Events.ACCESS_DEFAULT })
        put(Events.HAS_ALARM, if (i.alarms.isNotEmpty()) 1 else 0)
        if (master != null) {
            put(Events.ORIGINAL_ID, master.first)
            put(Events.ORIGINAL_INSTANCE_TIME, millis(i.recurrenceId!!, zone))
            put(Events.ORIGINAL_ALL_DAY, if (master.second.isAllDay) 1 else 0)
        } else if (!i.uid.startsWith("device:")) {
            put(Events.UID_2445, i.uid)
        }
    }

    /**
     * Writes [item] into calendar [calendarId]: an update when it has a provider id that still
     * exists, else an insert. [master] is the series' provider id and item for a changed
     * occurrence. Returns the provider id.
     */
    fun write(cr: ContentResolver, item: Item, calendarId: Long, zone: TimeZone, master: Pair<Long, Item>?): Long {
        val existing = item.extra[EXTRA_ID]?.toLongOrNull()?.takeIf { exists(cr, it) }
        val ops = ArrayList<ContentProviderOperation>()
        val v = values(item, calendarId, zone, master)
        val reminderOps = { backRef: Boolean, id: Long ->
            for (a in item.alarms.filter { it.at == null && !it.fromEnd && it.minutesBefore >= 0 }.distinctBy { it.minutesBefore }) {
                val b = ContentProviderOperation.newInsert(Reminders.CONTENT_URI)
                    .withValue(Reminders.MINUTES, a.minutesBefore)
                    .withValue(Reminders.METHOD, if (a.level == AlertLevel.ALARM || a.level == AlertLevel.FULLSCREEN) Reminders.METHOD_ALARM else Reminders.METHOD_ALERT)
                if (backRef) b.withValueBackReference(Reminders.EVENT_ID, 0) else b.withValue(Reminders.EVENT_ID, id)
                ops += b.build()
            }
        }
        if (existing != null) {
            ops += ContentProviderOperation.newUpdate(ContentUris.withAppendedId(Events.CONTENT_URI, existing)).withValues(v).build()
            ops += ContentProviderOperation.newDelete(Reminders.CONTENT_URI).withSelection("${Reminders.EVENT_ID} = ?", arrayOf(existing.toString())).build()
            reminderOps(false, existing)
            // The person's answer to an invitation: the account's sync adapter tells the organiser.
            item.attendees.firstOrNull { it.isSelf }?.let { me ->
                ops += ContentProviderOperation.newUpdate(Attendees.CONTENT_URI)
                    .withSelection("${Attendees.EVENT_ID} = ? AND LOWER(${Attendees.ATTENDEE_EMAIL}) = ?", arrayOf(existing.toString(), me.email.lowercase()))
                    .withValue(Attendees.ATTENDEE_STATUS, when (me.partstat) {
                        Partstat.ACCEPTED -> Attendees.ATTENDEE_STATUS_ACCEPTED
                        Partstat.DECLINED -> Attendees.ATTENDEE_STATUS_DECLINED
                        Partstat.TENTATIVE -> Attendees.ATTENDEE_STATUS_TENTATIVE
                        else -> Attendees.ATTENDEE_STATUS_INVITED
                    }).build()
            }
            cr.applyBatch(Events.CONTENT_URI.authority!!, ops)
            return existing
        }
        ops += ContentProviderOperation.newInsert(Events.CONTENT_URI).withValues(v).build()
        reminderOps(true, 0)
        val res = cr.applyBatch(Events.CONTENT_URI.authority!!, ops)
        return ContentUris.parseId(res[0].uri!!)
    }

    fun delete(cr: ContentResolver, eventId: Long) {
        cr.delete(ContentUris.withAppendedId(Events.CONTENT_URI, eventId), null, null)
    }

    private fun exists(cr: ContentResolver, eventId: Long): Boolean =
        cr.query(ContentUris.withAppendedId(Events.CONTENT_URI, eventId), arrayOf(Events._ID, Events.DELETED), null, null, null)?.use { it.moveToFirst() && it.getInt(1) == 0 } ?: false
}
