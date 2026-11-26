package com.wasimaster.wmcalendar.sync.graph

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.Account
import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.Attendee
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.Privacy
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.Status
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import com.wasimaster.wmcalendar.engine.ics.IcsZones
import com.wasimaster.wmcalendar.engine.ics.ImportResult
import com.wasimaster.wmcalendar.sync.Carry
import com.wasimaster.wmcalendar.sync.Plain
import com.wasimaster.wmcalendar.sync.SyncEngine
import com.wasimaster.wmcalendar.sync.SyncProblem
import com.wasimaster.wmcalendar.sync.oauth.RestJson
import com.wasimaster.wmsuite.calendar.Freq
import com.wasimaster.wmsuite.calendar.RecurrenceRule
import com.wasimaster.wmsuite.calendar.Until
import com.wasimaster.wmsuite.calendar.WeekdayNum
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import com.wasimaster.wmcalendar.sync.Digests
import com.wasimaster.wmcalendar.sync.Iso
import com.wasimaster.wmcalendar.sync.formEncode
import com.wasimaster.wmcalendar.sync.hex
import com.wasimaster.wmsuite.time.MIDNIGHT
import com.wasimaster.wmsuite.time.atStartOfDay
import com.wasimaster.wmsuite.time.isAfter
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.minusYears
import com.wasimaster.wmsuite.time.monthValue
import com.wasimaster.wmsuite.time.now
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.plusYears
import com.wasimaster.wmsuite.time.toLocalDate
import com.wasimaster.wmsuite.time.toLocalTime
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.hours

/** Outlook's recurrence patterns to RRULEs and back; null when a rule has no pattern form. */
object GraphRecurrence {
    private val days = DayOfWeek.entries.associateBy { it.name.lowercase() }
    private val index = listOf("first" to 1, "second" to 2, "third" to 3, "fourth" to 4, "last" to -1).toMap()

    fun rule(r: JsonObject): RecurrenceRule? {
        val p = r["pattern"] as? JsonObject ?: return null
        val range = r["range"] as? JsonObject
        fun s(o: JsonObject?, k: String) = (o?.get(k) as? JsonPrimitive)?.contentOrNull
        fun i(o: JsonObject?, k: String) = (o?.get(k) as? JsonPrimitive)?.intOrNull
        val interval = i(p, "interval")?.coerceAtLeast(1) ?: 1
        val dow = (p["daysOfWeek"] as? JsonArray)?.mapNotNull { d -> (d as? JsonPrimitive)?.contentOrNull?.let { days[it.lowercase()] } }.orEmpty()
        val idx = index[s(p, "index") ?: "first"] ?: 1
        val until = when (s(range, "type")) { "endDate" -> s(range, "endDate")?.let { runCatching { Until.OnDate(LocalDate.parse(it)) }.getOrNull() } else -> null }
        val count = if (s(range, "type") == "numbered") i(range, "numberOfOccurrences")?.takeIf { it > 0 } else null
        val month = i(p, "month")?.takeIf { it in 1..12 }
        val dom = i(p, "dayOfMonth")?.takeIf { it in 1..31 }
        return when (s(p, "type")) {
            "daily" -> RecurrenceRule(Freq.DAILY, interval, count, until)
            "weekly" -> RecurrenceRule(Freq.WEEKLY, interval, count, until, byDay = dow.map { WeekdayNum(0, it) },
                wkst = s(p, "firstDayOfWeek")?.let { days[it.lowercase()] })
            "absoluteMonthly" -> RecurrenceRule(Freq.MONTHLY, interval, count, until, byMonthDay = listOfNotNull(dom))
            "relativeMonthly" -> RecurrenceRule(Freq.MONTHLY, interval, count, until, byDay = dow.map { WeekdayNum(idx, it) })
            "absoluteYearly" -> RecurrenceRule(Freq.YEARLY, interval, count, until, byMonth = listOfNotNull(month), byMonthDay = listOfNotNull(dom))
            "relativeYearly" -> RecurrenceRule(Freq.YEARLY, interval, count, until, byMonth = listOfNotNull(month), byDay = dow.map { WeekdayNum(idx, it) })
            else -> null
        }
    }

    /** [startTime]: the series' time of day, so an UNTIL instant earlier that day ends the pattern the day before. */
    fun json(rule: RecurrenceRule, start: LocalDate, zone: String, startTime: LocalTime? = null): JsonObject? {
        if (rule.byHour.isNotEmpty() || rule.byMinute.isNotEmpty() || rule.bySecond.isNotEmpty() || rule.bySetPos.isNotEmpty() || rule.byYearDay.isNotEmpty() || rule.byWeekNo.isNotEmpty() || rule.usesRscale) return null
        // A pattern holds one day of the month, counted from the start, and one month; anything more would be cut down to another rule.
        if (rule.byMonthDay.size > 1 || rule.byMonthDay.any { it < 1 } || rule.byMonth.size > 1) return null
        if (rule.byDay.isNotEmpty() && rule.byMonthDay.isNotEmpty()) return null
        if (rule.freq != Freq.YEARLY && rule.byMonth.isNotEmpty()) return null
        if ((rule.freq == Freq.DAILY || rule.freq == Freq.WEEKLY) && rule.byMonthDay.isNotEmpty()) return null
        // "Every weekday" (DAILY;BYDAY=MO,..,FR) is a weekly pattern; with an interval it has none.
        if (rule.freq == Freq.DAILY && rule.byDay.isNotEmpty() && rule.interval != 1) return null
        val ords = rule.byDay.map { it.ordinal }.distinct()
        if (ords.size > 1) return null
        val ord = ords.firstOrNull() ?: 0
        val dayNames = rule.byDay.map { it.day.name.lowercase() }
        val pattern = buildJsonObject {
            put("interval", rule.interval)
            when (rule.freq) {
                Freq.DAILY -> if (dayNames.isEmpty()) put("type", "daily") else {
                    put("type", "weekly")
                    put("daysOfWeek", buildJsonArray { dayNames.forEach { add(JsonPrimitive(it)) } })
                    put("firstDayOfWeek", (rule.wkst ?: DayOfWeek.MONDAY).name.lowercase())
                }
                Freq.WEEKLY -> {
                    put("type", "weekly")
                    put("daysOfWeek", buildJsonArray { (dayNames.ifEmpty { listOf(start.dayOfWeek.name.lowercase()) }).forEach { add(JsonPrimitive(it)) } })
                    put("firstDayOfWeek", (rule.wkst ?: DayOfWeek.MONDAY).name.lowercase())
                }
                Freq.MONTHLY, Freq.YEARLY -> {
                    val yearly = rule.freq == Freq.YEARLY
                    if (yearly) put("month", rule.byMonth.singleOrNull() ?: start.monthValue)
                    if (dayNames.isEmpty()) {
                        put("type", if (yearly) "absoluteYearly" else "absoluteMonthly")
                        put("dayOfMonth", rule.byMonthDay.singleOrNull() ?: start.day)
                    } else {
                        put("type", if (yearly) "relativeYearly" else "relativeMonthly")
                        put("daysOfWeek", buildJsonArray { dayNames.forEach { add(JsonPrimitive(it)) } })
                        put("index", index.entries.firstOrNull { it.value == ord }?.key ?: return null)
                    }
                }
                else -> return null
            }
        }
        val range = buildJsonObject {
            put("startDate", start.toString())
            put("recurrenceTimeZone", zone)
            when {
                rule.count != null -> { put("type", "numbered"); put("numberOfOccurrences", rule.count!!) }
                rule.until != null -> {
                    put("type", "endDate")
                    // Outlook's end date counts in the series' own zone and takes in that whole day: an UNTIL read in UTC,
                    // or one before that day's time, would add an occurrence the rule does not have.
                    val until = when (val u = rule.until!!) {
                        is Until.OnDate -> null
                        is Until.Floating -> u.dateTime
                        is Until.AtInstant -> u.instant.toLocalDateTime(runCatching { TimeZone.of(zone) }.getOrDefault(TimeZone.UTC))
                    }
                    val end = (rule.until as? Until.OnDate)?.date ?: until!!.toLocalDate().let { d -> if (startTime != null && until.toLocalTime() < startTime) d.minusDays(1) else d }
                    put("endDate", end.toString())
                }
                else -> put("type", "noEnd")
            }
        }
        return buildJsonObject { put("pattern", pattern); put("range", range) }
    }
}

data class GraphCalendar(val id: String, val name: String, val color: Int?, val writable: Boolean, val primary: Boolean)

/** Outlook.com and Microsoft 365 calendars over Microsoft Graph. */
class GraphApi(private val rest: RestJson) {
    private val base = "https://graph.microsoft.com/v1.0"
    private fun enc(s: String) = formEncode(s)
    private val utc = mapOf("Prefer" to "outlook.timezone=\"UTC\"")
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    private suspend fun pages(first: String): List<JsonObject> {
        val out = ArrayList<JsonObject>()
        val seen = HashSet<String>()
        var url: String? = first
        while (url != null) {
            val r = rest.call("GET", url, headers = utc)
            if (r.code == 404) throw SyncProblem("This calendar is no longer on the Microsoft account", SyncProblem.Kind.NOT_FOUND)
            // An error, even with a JSON body, is not an empty page: read as one, it would empty the calendar.
            if (r.code !in 200..299) throw SyncProblem("Microsoft answered ${r.code}", SyncProblem.Kind.SERVER)
            val b = r.body ?: throw SyncProblem("Microsoft answered ${r.code}", SyncProblem.Kind.SERVER)
            (b["value"] as? JsonArray)?.forEach { (it as? JsonObject)?.let(out::add) }
            url = b.str("@odata.nextLink")
            // The token goes to Graph and nowhere else, and a link that comes round again would page for ever.
            if (url != null && (!url.startsWith("$base/") || !seen.add(url))) throw SyncProblem("Microsoft sent a page link that cannot be followed", SyncProblem.Kind.SERVER)
        }
        // One sent on two pages is kept once (the later copy): twice, a changed occurrence was stored twice and the two copies drifted apart.
        return out.associateBy { it.str("id") ?: it.toString() }.values.toList()
    }

    suspend fun calendars(): List<GraphCalendar> = pages("$base/me/calendars?\$top=100").mapNotNull {
        GraphCalendar(it.str("id") ?: return@mapNotNull null, it.str("name").orEmpty(), it.str("hexColor")?.takeIf { c -> c.length >= 7 }?.let { c -> runCatching { IcsCodec.parseColor(c) }.getOrNull() }, it["canEdit"]?.jsonPrimitive?.booleanOrNull != false, it["isDefaultCalendar"]?.jsonPrimitive?.booleanOrNull == true)
    }

    suspend fun events(calendarId: String): List<JsonObject> = pages("$base/me/calendars/${enc(calendarId)}/events?\$top=200")

    suspend fun instances(eventId: String, from: LocalDate, to: LocalDate): List<JsonObject> =
        pages("$base/me/events/${enc(eventId)}/instances?startDateTime=${from}T00:00:00Z&endDateTime=${to}T00:00:00Z&\$top=500")

    /**
     * How many occurrences, exceptions and one-offs of calendar [calendarId] between [from] and
     * [to] changed since [link] (all of them, without one), and the link for next time; null when
     * Outlook no longer knows [link]. A changed occurrence does not always change its series' own
     * row, so this is how one is noticed without reading every series' instances every time.
     */
    suspend fun delta(calendarId: String, from: LocalDate, to: LocalDate, link: String?): Pair<Int, String>? {
        var url: String = link ?: "$base/me/calendars/${enc(calendarId)}/calendarView/delta?startDateTime=${from}T00:00:00Z&endDateTime=${to}T00:00:00Z"
        val seen = HashSet<String>()
        var n = 0
        while (true) {
            val r = rest.call("GET", url, headers = mapOf("Prefer" to "outlook.timezone=\"UTC\", odata.maxpagesize=200"))
            // A link too old (or one a server change made unreadable): changes are tracked again from the start.
            if (link != null && (r.code == 410 || r.code == 400)) return null
            if (r.code == 404) throw SyncProblem("This calendar is no longer on the Microsoft account", SyncProblem.Kind.NOT_FOUND)
            if (r.code !in 200..299) throw SyncProblem("Microsoft answered ${r.code}", SyncProblem.Kind.SERVER)
            val b = r.body ?: throw SyncProblem("Microsoft answered ${r.code}", SyncProblem.Kind.SERVER)
            n += (b["value"] as? JsonArray)?.size ?: 0
            b.str("@odata.deltaLink")?.let { d ->
                if (!d.startsWith("$base/")) throw SyncProblem("Microsoft sent a page link that cannot be followed", SyncProblem.Kind.SERVER)
                return n to d
            }
            val next = b.str("@odata.nextLink")
            if (next == null || !next.startsWith("$base/") || !seen.add(next)) throw SyncProblem("Microsoft sent a page link that cannot be followed", SyncProblem.Kind.SERVER)
            url = next
        }
    }

    /** The events with [uid] as their iCalUId, in any calendar: where one moved to on Outlook. */
    suspend fun byUid(uid: String): List<JsonObject> = pages("$base/me/events?\$filter=" + enc("iCalUId eq '" + uid.replace("'", "''") + "'"))

    /** The events with [uid] as their iCalUId in calendar [calendarId]. */
    suspend fun byUidIn(calendarId: String, uid: String): List<JsonObject> =
        pages("$base/me/calendars/${enc(calendarId)}/events?\$filter=" + enc("iCalUId eq '" + uid.replace("'", "''") + "'"))

    suspend fun insert(calendarId: String, body: JsonObject) = rest.call("POST", "$base/me/calendars/${enc(calendarId)}/events", body)
    suspend fun patch(id: String, body: JsonObject) = rest.call("PATCH", "$base/me/events/${enc(id)}", body)
    suspend fun delete(id: String) = rest.call("DELETE", "$base/me/events/${enc(id)}").code.let { it in 200..299 || it == 404 }

    /** Answers an invitation; Outlook tells the organiser. [verb] is accept, decline or tentativelyAccept. */
    suspend fun respond(id: String, verb: String) = rest.call("POST", "$base/me/events/${enc(id)}/$verb", kotlinx.serialization.json.buildJsonObject { put("sendResponse", kotlinx.serialization.json.JsonPrimitive(true)) })
}

/** Two-way sync of a Microsoft account's calendars. */
class GraphSync(private val store: CalendarStore, private val api: GraphApi, private val zone: TimeZone) {
    data class Outcome(val pushed: Int, val added: Int, val updated: Int, val removed: Int)

    companion object {
        const val ID = "graph:id"
        const val CHANGE = "graph:change"
        /** Outlook's own iCalUId for an event made here, whose UID here stays the one it was made with. */
        const val UID = "graph:uid"
        /**
         * The repeat Outlook holds for a series it cannot hold whole (as RRULE text; empty when it
         * holds the event once): while Outlook's is still that one, the repeat here is kept.
         */
        const val HELD = "graph:held"
        /** What Outlook could not take of this event, in words for Sync Health. */
        const val PROBLEM = "graph:problem"
        /** The window of the occurrence-change link and the link, "date|link", by calendar. */
        private const val DELTA = "delta:"

        /**
         * The series in the account's Outlook calendars whose Outlook iCalUId is [uid]: an event made
         * here keeps its own UID here, so an invitation or a reply naming Outlook's finds it this way.
         */
        suspend fun byOutlookUid(store: CalendarStore, accountId: Long, uid: String): Long? =
            store.exportSeries(store.collections.value.filter { it.accountId == accountId && it.source == SourceKind.MSGRAPH }.map { it.id })
                .firstOrNull { it.master.extra[UID] == uid }?.master?.id

        /** The repeat Outlook holds of [i] (read from it), as compared with [HELD]. */
        private fun held(i: Item) = i.rules.joinToString("\n") { com.wasimaster.wmsuite.calendar.RRuleCodec.format(it) }
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.obj(k: String) = this[k] as? JsonObject

    private fun zoneOf(name: String?): TimeZone = name?.let { IcsZones.resolve(it) } ?: zone

    /** A wall time in UTC as the wall time it is in [z]. */
    private fun fromUtc(utc: LocalDateTime, z: TimeZone): LocalDateTime = utc.toInstant(TimeZone.UTC).toLocalDateTime(z)

    private fun time(o: JsonObject?, allDay: Boolean, z: TimeZone): TimeSpec? {
        val dt = o?.str("dateTime") ?: return null
        val utc = Iso.localDateTime(dt.take(19)) ?: return null
        if (!allDay) return TimeSpec.Zoned(fromUtc(utc, z), z)
        // A whole day is midnight to midnight; if it came moved into UTC, it is midnight again in the event's own zone.
        return TimeSpec.AllDay(if (utc.toLocalTime() == LocalTime.MIDNIGHT) utc.toLocalDate() else fromUtc(utc, z).toLocalDate())
    }

    private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull

    fun item(e: JsonObject, collectionId: Long): Item? {
        val id = e.str("id") ?: return null
        val allDay = e.bool("isAllDay") == true
        val z = zoneOf(e.str("originalStartTimeZone"))
        val start = time(e.obj("start"), allDay, z) ?: return null
        val end = time(e.obj("end"), allDay, zoneOf(e.str("originalEndTimeZone")).takeIf { !allDay } ?: z) ?: start.plus(1.hours)
        val body = e.obj("body")
        val text = body?.str("content").orEmpty().let { if (body?.str("contentType") == "html") plain(it) else it }
        return Item(
            collectionId = collectionId, uid = e.str("iCalUId") ?: id, title = e.str("subject").orEmpty(), description = text,
            location = e.obj("location")?.str("displayName").orEmpty(), start = start, end = end,
            rules = e.obj("recurrence")?.let { GraphRecurrence.rule(it) }?.let { listOf(it) }.orEmpty(),
            recurrenceId = e.str("originalStart")?.let { s -> Iso.localDateTime(s.take(19)) }?.let { u -> if (allDay) TimeSpec.AllDay(u.toLocalDate()) else TimeSpec.Zoned(fromUtc(u, z), z) },
            status = if (e.bool("isCancelled") == true) Status.CANCELLED else if (e.str("showAs") == "tentative") Status.TENTATIVE else Status.CONFIRMED,
            busy = e.str("showAs") != "free",
            privacy = when (e.str("sensitivity")) { "private" -> Privacy.PRIVATE; "confidential" -> Privacy.CONFIDENTIAL; else -> Privacy.PUBLIC },
            alarms = if (e.bool("isReminderOn") == true) listOf(Alarm(minutesBefore = (e["reminderMinutesBeforeStart"] as? JsonPrimitive)?.intOrNull ?: 15)) else emptyList(),
            attendees = (e["attendees"] as? JsonArray)?.mapNotNull { a ->
                val o = a as? JsonObject ?: return@mapNotNull null
                val addr = o.obj("emailAddress")
                Attendee(addr?.str("address").orEmpty(), addr?.str("name").orEmpty(), when (o.obj("status")?.str("response")) {
                    "accepted" -> Partstat.ACCEPTED; "declined" -> Partstat.DECLINED; "tentativelyAccepted" -> Partstat.TENTATIVE; else -> Partstat.NEEDS_ACTION
                }, o.str("type") == "optional")
            }.orEmpty(),
            organizer = e.obj("organizer")?.obj("emailAddress")?.str("address"),
            extra = buildMap { put(ID, id); e.str("changeKey")?.let { put(CHANGE, it) }; e.str("iCalUId")?.let { put(UID, it) } },
        )
    }

    /** Outlook's HTML body as text: line breaks kept, markup and the head left out, entities read. */
    private fun plain(html: String): String = html
        .replace(Regex("<(head|style|script)[^>]*>[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE), "")
        // Line ends in the markup are only spacing; the breaks are its tags.
        .replace(Regex("\\s+"), " ")
        .replace(Regex("<br\\s*/?>|</p>|</div>|</li>|</tr>", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")
        .lines().map { it.replace(Regex("[ \\t\\u00a0]+"), " ").trim() }.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()

    /** [remote] with what Outlook does not hold taken from [here]: reminders past its one, colour, guests it was never sent, a floating time. */
    fun carry(remote: IcsSeries, here: IcsSeries?): IcsSeries {
        // A repeat Outlook could not hold whole, and still holds as it was sent: the one here stands, with the days and
        // changed occurrences only it has. Changed there since, Outlook's is taken (and the problem with it goes).
        val keep = here != null && here.master.extra[HELD] == held(remote.master)
        val out = Carry.series(remote, here, zone) { r, h ->
            fun words(s: String) = s.split(Regex("\\s+")).filter { it.isNotEmpty() }
            val c = Carry.common(r, h).copy(
                color = r.color ?: h.color,
                alarms = Carry.alarms(r.alarms, h.alarms, listOfNotNull(h.alarms.firstOrNull(Carry::sendable))),
                // Guests are not sent (Outlook would invite them), so none there is not none here.
                attendees = r.attendees.ifEmpty { h.attendees },
                organizer = r.organizer ?: h.organizer,
                // The same words, as Outlook's HTML gives them back: the text as written here.
                description = if (words(r.description) == words(h.description)) h.description else r.description,
            )
            if (!keep || h.masterId != null || h.recurrenceId != null) c
            else c.copy(rules = h.rules, rdates = h.rdates, exdates = (h.exdates + c.exdates).distinct(), extra = c.extra + h.extra.filterKeys { it == HELD || it == PROBLEM })
        }
        if (!keep) return out
        val lm = here.master
        val r = out.master.copy(rules = remote.master.rules, rdates = emptyList(), exdates = emptyList())
        // Outlook's own days are its to say; the others it never had.
        fun outlooks(o: Item): Boolean {
            val wall = Expansion.wallInSeries(lm, o.recurrenceId!!)
            return r.isRecurring && Expansion.recurrenceSet(r).occurrences(wall).firstOrNull() == wall
        }
        val read = out.overrides.map { Expansion.wallInSeries(lm, it.recurrenceId!!) }.toSet()
        return IcsSeries(out.master, out.overrides + here.overrides.filter { Expansion.wallInSeries(lm, it.recurrenceId!!) !in read && !outlooks(it) })
    }

    private fun timeOut(s: TimeSpec) = buildJsonObject {
        when (s) {
            is TimeSpec.AllDay -> { put("dateTime", s.date.atStartOfDay().toString()); put("timeZone", "UTC") }
            is TimeSpec.Zoned -> { put("dateTime", s.local.toString()); put("timeZone", s.zone.id) }
            is TimeSpec.Floating -> { put("dateTime", s.local.toString()); put("timeZone", zone.id) }
        }
    }

    /** The repeat Outlook can hold of series [i]: its first rule as a pattern; null when it has none Outlook can hold. */
    private fun pattern(i: Item): JsonObject? {
        val rule = i.rules.firstOrNull() ?: return null
        val z = (i.start as? TimeSpec.Zoned)?.zone?.id ?: zone.id
        return GraphRecurrence.json(rule, i.start.date, z, i.start.local.toLocalTime().takeIf { !i.isAllDay })
    }

    /** What of series [i]'s repeat Outlook cannot hold, in words for Sync Health; null when it holds it all. */
    fun lost(i: Item): String? = when {
        i.masterId != null || i.recurrenceId != null || !i.isRecurring -> null
        i.rules.isNotEmpty() && pattern(i) == null -> "Outlook cannot repeat an event this way. It shows the event without this repeat; every occurrence stays here."
        i.rules.size > 1 || i.rdates.isNotEmpty() -> "Outlook holds one repeat rule and no added dates. The other occurrences stay here only."
        else -> null
    }

    /**
     * The JSON written for [i]. A repeat Outlook cannot hold is left out (a new event is then
     * written once, and one already there keeps the repeat it has): see [lost] and [HELD].
     */
    fun json(i: Item, withRecurrence: Boolean): JsonObject = buildJsonObject {
        put("subject", i.title)
        put("body", buildJsonObject { put("contentType", "text"); put("content", i.description) })
        put("location", buildJsonObject { put("displayName", i.location) })
        put("isAllDay", i.isAllDay)
        put("start", timeOut(i.start))
        put("end", timeOut(i.end))
        put("showAs", if (!i.busy) "free" else if (i.status == Status.TENTATIVE) "tentative" else "busy")
        put("sensitivity", when (i.privacy) { Privacy.PRIVATE -> "private"; Privacy.CONFIDENTIAL -> "confidential"; else -> "normal" })
        // Outlook holds one reminder, before the start; the others stay here (see [carry]).
        val a = i.alarms.firstOrNull(Carry::sendable)
        put("isReminderOn", a != null)
        a?.let { put("reminderMinutesBeforeStart", it.minutesBefore) }
        if (withRecurrence) pattern(i)?.let { put("recurrence", it) }
    }

    suspend fun sync(account: Account): Outcome {
        val colls = store.collections.value.filter { it.accountId == account.id && it.source == SourceKind.MSGRAPH }
        // Where this sync began: what is changed here after it, while the pull runs, is left for the next push rather than written over.
        val mark = store.lastJournalId()
        val pushed = push(account, colls)
        var a = 0; var u = 0; var r = 0
        // An event made here keeps its UID here, though Outlook gives it one of its own: read with Outlook's, it would be a
        // second copy for as long as one changed here meanwhile is kept. Matched by Outlook's id, or by its iCalUId when it moved calendar.
        val known = HashMap<String, String>()
        // Masters only, read whole: listed by id, a changed occurrence that still holds its series' id (copied with its
        // fields, and not yet written to an instance of its own) stood in its place, and the series was read as a new one.
        for (s in store.exportSeries(colls.map { it.id })) {
            val i = s.master
            val gid = i.extra[ID] ?: continue
            if ("id:$gid" !in known) known["id:$gid"] = i.uid
            i.extra[UID]?.let { if ("uid:$it" !in known) known["uid:$it"] = i.uid }
        }
        for (c in colls.filter { it.syncEnabled }) pull(account.id, c, known, mark).let { a += it.added; u += it.updated; r += it.removed }
        // What Outlook could not take, one line an event, for Sync Health; none when all went.
        val problems = store.exportSeries(colls.map { it.id }).map { it.master }.filter { it.extra[PROBLEM] != null }
            .map { "“" + it.title.ifBlank { "(no title)" } + "”: " + it.extra[PROBLEM] }.sorted()
        store.accountStore.setExtra(account.id, mapOf(SyncEngine.PROBLEMS to problems.take(50).joinToString("\n").ifEmpty { null }))
        return Outcome(pushed, a, u, r)
    }

    private suspend fun pull(accountId: Long, c: Collection, known: Map<String, String>, mark: Long): ImportResult {
        val calId = c.remoteId ?: return ImportResult()
        val today = LocalDate.now(zone)
        val window = DayRange(today.minusYears(1), today.plusYears(2))
        // The occurrence-change link watches the days people look at, not the whole window: begun, it lists every
        // occurrence in it once, and three years of a daily series is a thousand. A change further out is read at the
        // latest when the link begins again (a week on), which reads everything, and with any other change sooner.
        val watched = DayRange(today.minusDays(30), today.plusYears(1))
        val extra = store.accountStore.extra(accountId)
        // Occurrences changed since last time, asked first so a change made while the rest is read shows next time.
        // The link covers the window it began with; a week on, it begins again with today's.
        val dKey = DELTA + c.id
        val stored = extra[dKey]?.split('|', limit = 2)?.takeIf { it.size == 2 }
        val since = stored?.let { runCatching { LocalDate.parse(it[0]) }.getOrNull() }
        val link = stored?.get(1)?.takeIf { since != null && !since.isAfter(watched.first) && since.isAfter(watched.first.minusDays(7)) }
        val incremental = link?.let { api.delta(calId, watched.first, watched.last.plusDays(1), it) }
        val delta = incremental?.let { since.toString() to it } ?: (watched.first.toString() to (api.delta(calId, watched.first, watched.last.plusDays(1), null) ?: throw SyncProblem("Microsoft could not list this calendar's changes", SyncProblem.Kind.SERVER)))
        val list = api.events(calId)
        val fp = Digests.sha256(list.joinToString("|") { it.str("id") + ":" + it.str("changeKey") }.encodeToByteArray()).hex()
        val key = "fp:${c.id}"
        val saved = mapOf(key to fp, dKey to delta.first + "|" + delta.second.second)
        if (extra[key] == fp && incremental != null && incremental.first == 0) {
            store.accountStore.setExtra(accountId, saved)
            return ImportResult()
        }
        val series = list.mapNotNull { e ->
            val m = item(e, c.id)?.let { m -> m.copy(uid = known["id:" + m.extra[ID]] ?: m.extra[UID]?.let { known["uid:$it"] } ?: m.uid) } ?: return@mapNotNull null
            if (e.str("type") != "seriesMaster") return@mapNotNull IcsSeries(m)
            // Changed and cancelled occurrences, which the series' own row does not carry.
            // A failure here fails the sync: read as no instances, the series would lose its changed and deleted days.
            val inst = try {
                api.instances(e.str("id")!!, window.first, window.last.plusDays(1))
            } catch (x: SyncProblem) {
                if (x.kind != SyncProblem.Kind.NOT_FOUND) throw x
                return@mapNotNull IcsSeries(m)
            }
            val overrides = inst.filter { it.str("type") == "exception" }.mapNotNull { item(it, c.id)?.copy(uid = m.uid) }
            val seen = inst.mapNotNull { it.str("originalStart")?.let { s -> Iso.localDateTime(s.take(19)) } }.toSet()
            val expected = Expansion.occurrences(m.copy(id = 1), emptyList(), window, TimeZone.UTC, c).map { it.start.toLocalDateTime(TimeZone.UTC) }
            // None listed at all is every day deleted, now that a failure is no longer read as none.
            val missing = expected.filter { it !in seen }.map { t ->
                if (m.isAllDay) TimeSpec.AllDay(t.toLocalDate()) else m.start.withLocal(fromUtc(t, (m.start as? TimeSpec.Zoned)?.zone ?: zone))
            }
            IcsSeries(m.copy(exdates = m.exdates + missing), overrides)
        }
        val here = store.exportSeries(listOf(c.id)).associateBy { it.master.uid }
        val r = store.replaceContents(c.id, series.map { carry(it, here[it.uid]) }, "Outlook calendar “${c.title}”", actor = "sync", localSince = mark)
        store.accountStore.setExtra(accountId, saved)
        return r
    }

    /** The id of series [seriesId]'s instance that starts (or started, before it was moved) at [at]. */
    private suspend fun instanceAt(seriesId: String, at: TimeSpec): String? {
        val utc = at.instant(zone).toLocalDateTime(TimeZone.UTC)
        // A series deleted on Outlook meanwhile has no instances to write to; the next read takes it away here too.
        val list = try {
            api.instances(seriesId, utc.toLocalDate().minusDays(1), utc.toLocalDate().plusDays(2))
        } catch (e: SyncProblem) {
            if (e.kind == SyncProblem.Kind.NOT_FOUND) return null else throw e
        }
        return list.firstOrNull { it.str("originalStart")?.let { s -> Iso.localDateTime(s.take(19)) } == utc }?.str("id")
    }

    /** Deletes series [seriesId]'s instances on the days [exdates] take out; returns how many went. */
    private suspend fun skip(seriesId: String, exdates: List<TimeSpec>): Int {
        val utc = exdates.map { it.instant(zone).toLocalDateTime(TimeZone.UTC) }.toSet()
        val list = try {
            api.instances(seriesId, utc.min().toLocalDate().minusDays(1), utc.max().toLocalDate().plusDays(2))
        } catch (e: SyncProblem) {
            if (e.kind == SyncProblem.Kind.NOT_FOUND) return 0 else throw e
        }
        return list.filter { it.str("originalStart")?.let { s -> Iso.localDateTime(s.take(19)) } in utc }
            .count { api.delete(it.str("id") ?: return@count false) }
    }

    private suspend fun push(account: Account, colls: List<Collection>): Int {
        val key = "push_wm"
        val since = store.accountStore.extra(account.id)[key]?.toLongOrNull() ?: store.lastJournalId().also { store.accountStore.setExtra(account.id, mapOf(key to it.toString())) }
        val rows = store.journalSince(since)
        if (rows.isEmpty()) return 0
        val byId = colls.associateBy { it.id }
        var n = 0
        val done = HashSet<Long>()
        // How far the push got: a failure part way keeps what went up, so it is not sent again over a change made there since.
        var mark = since
        var at = since
        try {
            for (j in rows.filter { it.actor != "sync" }) {
                mark = at
                at = j.id
                val before = j.before
                val now = com.wasimaster.wmcalendar.sync.Moves.backHome(store, before, store.itemNow(j.itemId), ID, "graph:")
                if (before != null && before.collectionId in byId && (now == null || now.collectionId != before.collectionId)) {
                    // An occurrence changed here first holds its series' id, copied with its fields: deleting by it would delete the series.
                    val master = before.masterId?.let { store.itemNow(it) }
                    val seriesId = master?.extra?.get(ID)
                    // A changed occurrence taken away (its change undone) while the series still has that day: Outlook has no
                    // way to reset an instance, so it is written back to the series' own fields rather than deleted.
                    val plain = if (now == null && master != null && master.collectionId == before.collectionId) store.series(master.id)?.let { Plain.occurrence(master, before, it.second) } else null
                    val iid = before.extra[ID]?.takeIf { before.masterId == null || it != seriesId }
                    if (plain != null) {
                        // One that never reached Outlook as an instance of its own has nothing there to put back.
                        if (iid != null) {
                            val body = json(plain, withRecurrence = false)
                            val r = api.patch(iid, body).let { r -> if (r.code != 404 || seriesId == null) r else instanceAt(seriesId, before.recurrenceId!!)?.let { api.patch(it, body) } ?: r }
                            if (r.code in 200..299) n++
                        }
                    } else iid?.let { if (api.delete(it)) n++ }
                }
                now ?: continue
                val c = byId[now.collectionId] ?: continue
                if (c.readOnly || !done.add(now.id)) continue
                val seriesId = now.masterId?.let { store.itemNow(it)?.extra?.get(ID) }
                var id = now.extra[ID]?.takeIf { now.masterId == null || it != seriesId }
                // An answer to someone else's invitation goes through its own call; the event itself is theirs to change.
                val mine = setOf(com.wasimaster.wmcalendar.engine.Invites.norm(account.user))
                val answer = com.wasimaster.wmcalendar.engine.Invites.self(now, mine)?.partstat
                if (id != null && com.wasimaster.wmcalendar.engine.Invites.isInvite(now, mine)) {
                    if (before != null && answer != com.wasimaster.wmcalendar.engine.Invites.self(before, mine)?.partstat) {
                        val verb = when (answer) { Partstat.ACCEPTED -> "accept"; Partstat.DECLINED -> "decline"; Partstat.TENTATIVE -> "tentativelyAccept"; else -> null }
                        if (verb != null && api.respond(id, verb).code in 200..299) n++
                    }
                    continue
                }
                val body = json(now, withRecurrence = now.masterId == null)
                if (now.masterId != null && id == null) {
                    // An occurrence changed here: written to that instance of the series. One whose series Outlook holds
                    // without a repeat has no instances there (and asking for them is refused); it stays here.
                    val rid = now.recurrenceId ?: continue
                    if (now.masterId?.let { store.itemNow(it) }?.extra?.get(HELD) == "") continue
                    id = instanceAt(seriesId ?: continue, rid) ?: continue
                }
                // Moved here from another of the account's calendars, and moved there on Outlook too: the copy already there takes the change.
                if (id == null && now.masterId == null && before?.extra?.get(ID) != null && before.collectionId != now.collectionId && before.collectionId in byId) {
                    id = api.byUidIn(c.remoteId!!, before.extra[UID] ?: now.uid).firstOrNull()?.str("id")
                }
                // The UID as transactionId: a create sent again after its answer was lost makes no second event.
                val r = if (id == null) api.insert(c.remoteId!!, JsonObject(body + ("transactionId" to JsonPrimitive(now.uid))))
                else api.patch(id, body).let { r404 ->
                    if (r404.code != 404 || now.masterId != null) return@let r404
                    // Gone from where it was: moved to another calendar on Outlook (with a new id there), the change follows it; deleted,
                    // it is written again if it was changed here, and let go (the next read takes it away here too) if it was only moved.
                    val moved = api.byUid(now.extra[UID] ?: now.uid).firstOrNull()?.str("id")
                    if (moved != null) api.patch(moved, body)
                    else if (com.wasimaster.wmcalendar.sync.Moves.untouched(store, rows, now)) r404
                    else api.insert(c.remoteId!!, JsonObject(body + ("transactionId" to JsonPrimitive(now.uid))))
                }
                if (r.code in 200..299) {
                    val gid = r.body?.str("id") ?: id
                    // What of its repeat Outlook could not take is kept here and shown in Sync Health, with the repeat Outlook
                    // holds instead, so the next read keeps the one here rather than taking Outlook's.
                    val lost = lost(now)
                    val holds = r.body?.obj("recurrence")?.let { GraphRecurrence.rule(it) }
                    val kept = if (lost == null) mapOf(HELD to null, PROBLEM to null)
                    else mapOf(HELD to (holds?.let { com.wasimaster.wmsuite.calendar.RRuleCodec.format(it) } ?: ""), PROBLEM to lost)
                    // Outlook's iCalUId too, for following the event if it moves calendar there.
                    store.annotate(now.id, mapOf(ID to gid, CHANGE to r.body?.str("changeKey"), "graph:fp" to null) + (r.body?.str("iCalUId")?.let { mapOf(UID to it) } ?: emptyMap()) +
                        (if (now.masterId == null) kept else emptyMap()))
                    byId[now.collectionId]?.let { store.accountStore.setExtra(account.id, mapOf("fp:${it.id}" to null)) }
                    n++
                    // Outlook's own series only: one it holds once has no instances to skip or change.
                    val series = now.masterId == null && gid != null && (lost == null || holds != null)
                    // Days taken out of the series here: their instances go, checked against Outlook, so a push cut short is finished by the next.
                    if (series && now.exdates.isNotEmpty()) n += skip(gid, now.exdates)
                    // A series new on Outlook (made, moved here from another calendar, or written again): its changed occurrences go
                    // to their instances now, since their own changes were skipped while it had no id there, or wrote to the old one.
                    if (series && gid != now.extra[ID] && now.isRecurring) {
                        for (o in store.series(now.id)?.second.orEmpty()) {
                            done += o.id
                            val iid = instanceAt(gid, o.recurrenceId ?: continue) ?: continue
                            val w = api.patch(iid, json(o, withRecurrence = false))
                            if (w.code in 200..299) { store.annotate(o.id, mapOf(ID to iid, CHANGE to w.body?.str("changeKey"))); n++ }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            if (mark > since) store.accountStore.setExtra(account.id, mapOf(key to mark.toString()))
            throw e
        }
        store.accountStore.setExtra(account.id, mapOf(key to rows.last().id.toString()))
        return n
    }
}
