package com.wasimaster.wmcalendar.sync.google

import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.Attendee
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.ItemType
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.Privacy
import com.wasimaster.wmcalendar.engine.Status
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.ics.ContentLines
import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import com.wasimaster.wmcalendar.sync.Digests
import com.wasimaster.wmcalendar.sync.Iso
import com.wasimaster.wmcalendar.sync.hex
import com.wasimaster.wmsuite.time.ZonedDateTime
import com.wasimaster.wmsuite.time.atZone
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** Google Calendar's event JSON to and from the model, through the ICS codec for repeats. */
object GoogleCodec {
    const val ID = "google:id"
    const val ETAG = "google:etag"

    /** Google's event colours by colorId. */
    val COLORS = mapOf(
        "1" to 0xFF7986CB, "2" to 0xFF33B679, "3" to 0xFF8E24AA, "4" to 0xFFE67C73, "5" to 0xFFF6BF26, "6" to 0xFFF4511E,
        "7" to 0xFF039BE5, "8" to 0xFF616161, "9" to 0xFF3F51B5, "10" to 0xFF0B8043, "11" to 0xFFD50000,
    ).mapValues { it.value.toInt() }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.obj(k: String) = this[k] as? JsonObject
    private fun JsonObject.arr(k: String) = this[k] as? JsonArray
    private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull

    /**
     * RFC 3339 as java.time's ISO_OFFSET_DATE_TIME writes it: with the seconds, which a plain
     * toString leaves out when they are zero, and "Z" for UTC.
     */
    object RFC3339 {
        fun format(t: ZonedDateTime): String = Iso.format(t)

        /** [t] at UTC. */
        fun format(t: Instant): String = Iso.format(t)
    }

    /** An id Google accepts as a client-chosen one (base32hex), the same for the same UID every time. */
    fun idFor(uid: String): String = Digests.sha1(uid.encodeToByteArray()).hex()

    fun time(o: JsonObject?, fallbackZone: TimeZone): TimeSpec? {
        o ?: return null
        o.str("date")?.let { d -> return runCatching { TimeSpec.AllDay(LocalDate.parse(d)) }.getOrNull() }
        val dt = o.str("dateTime") ?: return null
        val zone = o.str("timeZone")?.let { runCatching { TimeZone.of(it) }.getOrNull() } ?: fallbackZone
        // The offset may be left out when the zone is given: the wall time is then read in that zone.
        val local = Iso.offsetDateTime(dt)?.let { (wall, offset) -> wall.toInstant(offset).toLocalDateTime(zone) }
            ?: Iso.localDateTime(dt) ?: return null
        return TimeSpec.Zoned(local, zone)
    }

    private fun dtstartLine(s: TimeSpec): String = when (s) {
        is TimeSpec.AllDay -> "DTSTART;VALUE=DATE:" + Iso.basicDate(s.date)
        is TimeSpec.Zoned -> "DTSTART;TZID=${s.zone.id}:" + Iso.basicLocal(s.local)
        is TimeSpec.Floating -> "DTSTART:" + Iso.basicLocal(s.local)
    }

    /** Google's recurrence lines read the way an .ics file would be. */
    private fun recurrence(start: TimeSpec, lines: List<String>, zone: TimeZone): Item? {
        if (lines.isEmpty()) return null
        val text = (listOf("BEGIN:VCALENDAR", "VERSION:2.0", "BEGIN:VEVENT", "UID:r", dtstartLine(start)) + lines + listOf("END:VEVENT", "END:VCALENDAR")).joinToString("\r\n")
        return runCatching { IcsCodec.decode(text, zone).series.firstOrNull()?.master }.getOrNull()
    }

    fun recurrenceLines(i: Item): List<String> {
        if (!i.isRecurring && i.exdates.isEmpty()) return emptyList()
        val text = IcsCodec.encode(listOf(IcsSeries(i.copy(alarms = emptyList(), attendees = emptyList()))))
        // The event's own lines only: the file also has a VTIMEZONE, whose RRULEs and RDATEs are the zone's clock changes.
        val lines = ContentLines.unfold(text)
        val from = lines.indexOfFirst { it.equals("BEGIN:VEVENT", true) }
        val to = lines.indexOfLast { it.equals("END:VEVENT", true) }
        if (from < 0 || to < from) return emptyList()
        return lines.subList(from + 1, to).filter { l -> listOf("RRULE", "EXRULE", "RDATE", "EXDATE").any { l.startsWith("$it:") || l.startsWith("$it;") } }
    }

    private fun partstat(s: String?) = when (s) {
        "accepted" -> Partstat.ACCEPTED; "declined" -> Partstat.DECLINED; "tentative" -> Partstat.TENTATIVE; else -> Partstat.NEEDS_ACTION
    }

    private fun partstatOut(p: Partstat) = when (p) {
        Partstat.ACCEPTED -> "accepted"; Partstat.DECLINED -> "declined"; Partstat.TENTATIVE -> "tentative"; else -> "needsAction"
    }

    /** One event of the list. [defaults] are the calendar's own reminders, used when the event says so. */
    fun item(e: JsonObject, collectionId: Long, zone: TimeZone, defaults: List<Int>): Item? {
        val start = time(e.obj("start"), zone) ?: return null
        val end = time(e.obj("end"), zone) ?: start.plus(if (start.isAllDay) 1.days else 1.hours)
        val rec = recurrence(start, e.arr("recurrence")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(), zone)
        val rem = e.obj("reminders")
        val alarms = if (rem?.bool("useDefault") != false) defaults.map { Alarm(minutesBefore = it) }
        else rem?.arr("overrides")?.mapNotNull { o -> (o as? JsonObject)?.takeIf { it.str("method") == "popup" }?.int("minutes")?.let { Alarm(minutesBefore = it) } }.orEmpty()
        val id = e.str("id") ?: return null
        return Item(
            collectionId = collectionId, uid = e.str("iCalUID") ?: "$id@google.com", type = ItemType.EVENT,
            title = e.str("summary").orEmpty(), description = e.str("description").orEmpty(), location = e.str("location").orEmpty(),
            url = e.str("hangoutLink").orEmpty(), color = e.str("colorId")?.let { COLORS[it] },
            start = start, end = end,
            rules = rec?.rules.orEmpty(), rdates = rec?.rdates.orEmpty(), exdates = rec?.exdates.orEmpty(),
            recurrenceId = e.obj("originalStartTime")?.let { time(it, zone) },
            status = when (e.str("status")) { "tentative" -> Status.TENTATIVE; "cancelled" -> Status.CANCELLED; else -> Status.CONFIRMED },
            busy = e.str("transparency") != "transparent",
            privacy = when (e.str("visibility")) { "private" -> Privacy.PRIVATE; "confidential" -> Privacy.CONFIDENTIAL; else -> Privacy.PUBLIC },
            alarms = alarms,
            attendees = e.arr("attendees")?.mapNotNull { a ->
                val o = a as? JsonObject ?: return@mapNotNull null
                Attendee(o.str("email").orEmpty(), o.str("displayName").orEmpty(), partstat(o.str("responseStatus")), o.bool("optional") == true, o.bool("self") == true, o.bool("organizer") == true)
            }.orEmpty(),
            organizer = e.obj("organizer")?.str("email"),
            sequence = e.int("sequence") ?: 0,
            extra = buildMap { put(ID, id); e.str("etag")?.let { put(ETAG, it) } },
        )
    }

    private fun timeOut(s: TimeSpec, zone: TimeZone) = buildJsonObject {
        when (s) {
            is TimeSpec.AllDay -> put("date", s.date.toString())
            is TimeSpec.Zoned -> { put("dateTime", RFC3339.format(s.local.atZone(s.zone))); put("timeZone", s.zone.id) }
            is TimeSpec.Floating -> { put("dateTime", RFC3339.format(s.local.atZone(zone))); put("timeZone", zone.id) }
        }
    }

    /**
     * The JSON an invited guest writes: their own answer (Google tells the organiser) and their
     * own reminders. With attendeesOmitted the rest of the guest list is left as it is.
     */
    fun answer(i: Item, zone: TimeZone): JsonObject {
        val full = json(i, zone)
        return buildJsonObject {
            full["reminders"]?.let { put("reminders", it) }
            i.attendees.firstOrNull { it.isSelf }?.let { me ->
                put("attendeesOmitted", true)
                put("attendees", buildJsonArray { add(buildJsonObject { put("email", me.email); put("responseStatus", partstatOut(me.partstat)) }) })
            }
        }
    }

    /** The JSON written for [i]: the master of a series or a one-off (an override goes as an instance). */
    fun json(i: Item, zone: TimeZone, newId: String? = null, recurringEventId: String? = null) = buildJsonObject {
        newId?.let { put("id", it); put("iCalUID", i.uid) }
        put("summary", i.title)
        put("description", i.description)
        put("location", i.location)
        put("start", timeOut(i.start, zone))
        put("end", timeOut(i.end, zone))
        if (recurringEventId == null) put("recurrence", buildJsonArray { recurrenceLines(i).forEach { add(JsonPrimitive(it)) } })
        i.recurrenceId?.let { put("originalStartTime", timeOut(it, zone)) }
        put("status", when (i.status) { Status.TENTATIVE -> "tentative"; Status.CANCELLED -> "cancelled"; else -> "confirmed" })
        put("transparency", if (i.busy) "opaque" else "transparent")
        put("visibility", when (i.privacy) { Privacy.PRIVATE -> "private"; Privacy.CONFIDENTIAL -> "confidential"; else -> "default" })
        i.color?.let { c -> COLORS.entries.firstOrNull { it.value == c }?.key?.let { put("colorId", it) } }
        put("reminders", buildJsonObject {
            put("useDefault", false)
            put("overrides", buildJsonArray {
                // One before the end is not one before the start: it stays here, with the others Google cannot hold.
                i.alarms.filter(com.wasimaster.wmcalendar.sync.Carry::sendable).take(5).forEach { a -> add(buildJsonObject { put("method", "popup"); put("minutes", a.minutesBefore) }) }
            })
        })
        // Always, an empty list too: a patch without it leaves the guests Google has, and an occurrence changed for the
        // first time takes its series' guests there, though the occurrence here has none.
        put("attendees", buildJsonArray {
            i.attendees.forEach { a -> add(buildJsonObject { put("email", a.email); if (a.name.isNotBlank()) put("displayName", a.name); put("responseStatus", partstatOut(a.partstat)); if (a.optional) put("optional", true) }) }
        })
    }

    /** [remote] with what Google does not hold taken from [here], the copy last read or written. */
    fun carry(remote: IcsSeries, here: IcsSeries?, zone: TimeZone): IcsSeries = com.wasimaster.wmcalendar.sync.Carry.series(remote, here, zone) { r, h ->
        com.wasimaster.wmcalendar.sync.Carry.common(r, h).copy(
            // One of Google's own colours, or none chosen there; another colour here stays.
            color = r.color ?: h.color?.takeIf { it !in COLORS.values },
            alarms = com.wasimaster.wmcalendar.sync.Carry.alarms(r.alarms, h.alarms, h.alarms.filter(com.wasimaster.wmcalendar.sync.Carry::sendable).take(5)),
        )
    }

    /** Events of one list read into series: overrides under their master, cancelled ones as skipped dates. */
    fun series(events: List<JsonObject>, collectionId: Long, zone: TimeZone, defaults: List<Int>): List<IcsSeries> {
        val masters = LinkedHashMap<String, Item>()
        val overrides = HashMap<String, MutableList<Item>>()
        val cancelled = HashMap<String, MutableList<TimeSpec>>()
        for (e in events) {
            val parent = e.str("recurringEventId")
            if (parent != null) {
                val rid = time(e.obj("originalStartTime"), zone) ?: continue
                if (e.str("status") == "cancelled") cancelled.getOrPut(parent) { ArrayList() } += rid
                else item(e, collectionId, zone, defaults)?.let { overrides.getOrPut(parent) { ArrayList() } += it }
            } else if (e.str("status") != "cancelled") item(e, collectionId, zone, defaults)?.let { masters[e.str("id")!!] = it }
        }
        return masters.map { (id, m) ->
            val master = m.copy(exdates = (m.exdates + cancelled[id].orEmpty()).distinct())
            IcsSeries(master, overrides[id].orEmpty().map { it.copy(uid = master.uid) })
        }
    }
}
