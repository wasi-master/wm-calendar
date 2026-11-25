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
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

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

    fun json(rule: RecurrenceRule, start: LocalDate, zone: String): JsonObject? {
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
                        put("dayOfMonth", rule.byMonthDay.singleOrNull() ?: start.dayOfMonth)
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
                    put("endDate", when (val u = rule.until!!) { is Until.OnDate -> u.date; is Until.Floating -> u.dateTime.toLocalDate(); is Until.AtInstant -> u.instant.atZone(ZoneOffset.UTC).toLocalDate() }.toString())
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
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private val utc = mapOf("Prefer" to "outlook.timezone=\"UTC\"")
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    private fun pages(first: String): List<JsonObject> {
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

    fun calendars(): List<GraphCalendar> = pages("$base/me/calendars?\$top=100").mapNotNull {
        GraphCalendar(it.str("id") ?: return@mapNotNull null, it.str("name").orEmpty(), it.str("hexColor")?.takeIf { c -> c.length >= 7 }?.let { c -> runCatching { IcsCodec.parseColor(c) }.getOrNull() }, it["canEdit"]?.jsonPrimitive?.booleanOrNull != false, it["isDefaultCalendar"]?.jsonPrimitive?.booleanOrNull == true)
    }

    fun events(calendarId: String): List<JsonObject> = pages("$base/me/calendars/${enc(calendarId)}/events?\$top=200")

    fun instances(eventId: String, from: LocalDate, to: LocalDate): List<JsonObject> =
        pages("$base/me/events/${enc(eventId)}/instances?startDateTime=${from}T00:00:00Z&endDateTime=${to}T00:00:00Z&\$top=500")

    /** The events with [uid] as their iCalUId, in any calendar: where one moved to on Outlook. */
    fun byUid(uid: String): List<JsonObject> = pages("$base/me/events?\$filter=" + enc("iCalUId eq '" + uid.replace("'", "''") + "'"))

    fun insert(calendarId: String, body: JsonObject) = rest.call("POST", "$base/me/calendars/${enc(calendarId)}/events", body)
    fun patch(id: String, body: JsonObject) = rest.call("PATCH", "$base/me/events/${enc(id)}", body)
    fun delete(id: String) = rest.call("DELETE", "$base/me/events/${enc(id)}").code.let { it in 200..299 || it == 404 }

    /** Answers an invitation; Outlook tells the organiser. [verb] is accept, decline or tentativelyAccept. */
    fun respond(id: String, verb: String) = rest.call("POST", "$base/me/events/${enc(id)}/$verb", kotlinx.serialization.json.buildJsonObject { put("sendResponse", kotlinx.serialization.json.JsonPrimitive(true)) })
}

/** Two-way sync of a Microsoft account's calendars. */
class GraphSync(private val store: CalendarStore, private val api: GraphApi, private val zone: ZoneId) {
    data class Outcome(val pushed: Int, val added: Int, val updated: Int, val removed: Int)

    companion object {
        const val ID = "graph:id"
        const val CHANGE = "graph:change"
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.obj(k: String) = this[k] as? JsonObject

    private fun zoneOf(name: String?): ZoneId = name?.let { IcsZones.resolve(it) } ?: zone

    private fun time(o: JsonObject?, allDay: Boolean, z: ZoneId): TimeSpec? {
        val dt = o?.str("dateTime") ?: return null
        val utc = runCatching { LocalDateTime.parse(dt.take(19)) }.getOrNull() ?: return null
        if (!allDay) return TimeSpec.Zoned(utc.atZone(ZoneOffset.UTC).withZoneSameInstant(z).toLocalDateTime(), z)
        // A whole day is midnight to midnight; if it came moved into UTC, it is midnight again in the event's own zone.
        return TimeSpec.AllDay(if (utc.toLocalTime() == LocalTime.MIDNIGHT) utc.toLocalDate() else utc.atZone(ZoneOffset.UTC).withZoneSameInstant(z).toLocalDate())
    }

    private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull

    fun item(e: JsonObject, collectionId: Long): Item? {
        val id = e.str("id") ?: return null
        val allDay = e.bool("isAllDay") == true
        val z = zoneOf(e.str("originalStartTimeZone"))
        val start = time(e.obj("start"), allDay, z) ?: return null
        val end = time(e.obj("end"), allDay, zoneOf(e.str("originalEndTimeZone")).takeIf { !allDay } ?: z) ?: start.plus(Duration.ofHours(1))
        val body = e.obj("body")
        val text = body?.str("content").orEmpty().let { if (body?.str("contentType") == "html") it.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim() else it }
        return Item(
            collectionId = collectionId, uid = e.str("iCalUId") ?: id, title = e.str("subject").orEmpty(), description = text,
            location = e.obj("location")?.str("displayName").orEmpty(), start = start, end = end,
            rules = e.obj("recurrence")?.let { GraphRecurrence.rule(it) }?.let { listOf(it) }.orEmpty(),
            recurrenceId = e.str("originalStart")?.let { s -> runCatching { LocalDateTime.parse(s.take(19)) }.getOrNull() }?.let { u -> if (allDay) TimeSpec.AllDay(u.toLocalDate()) else TimeSpec.Zoned(u.atZone(ZoneOffset.UTC).withZoneSameInstant(z).toLocalDateTime(), z) },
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
            extra = buildMap { put(ID, id); e.str("changeKey")?.let { put(CHANGE, it) } },
        )
    }

    private fun timeOut(s: TimeSpec) = buildJsonObject {
        when (s) {
            is TimeSpec.AllDay -> { put("dateTime", s.date.atStartOfDay().toString()); put("timeZone", "UTC") }
            is TimeSpec.Zoned -> { put("dateTime", s.local.toString()); put("timeZone", s.zone.id) }
            is TimeSpec.Floating -> { put("dateTime", s.local.toString()); put("timeZone", zone.id) }
        }
    }

    fun json(i: Item, withRecurrence: Boolean): JsonObject? = buildJsonObject {
        put("subject", i.title)
        put("body", buildJsonObject { put("contentType", "text"); put("content", i.description) })
        put("location", buildJsonObject { put("displayName", i.location) })
        put("isAllDay", i.isAllDay)
        put("start", timeOut(i.start))
        put("end", timeOut(i.end))
        put("showAs", if (!i.busy) "free" else if (i.status == Status.TENTATIVE) "tentative" else "busy")
        put("sensitivity", when (i.privacy) { Privacy.PRIVATE -> "private"; Privacy.CONFIDENTIAL -> "confidential"; else -> "normal" })
        val a = i.alarms.firstOrNull { it.at == null && it.minutesBefore >= 0 }
        put("isReminderOn", a != null)
        a?.let { put("reminderMinutesBeforeStart", it.minutesBefore) }
        if (withRecurrence && i.rules.isNotEmpty()) {
            val z = (i.start as? TimeSpec.Zoned)?.zone?.id ?: zone.id
            put("recurrence", GraphRecurrence.json(i.rules.first(), i.start.date, z) ?: return null)
        }
    }

    suspend fun sync(account: Account): Outcome {
        val colls = store.collections.value.filter { it.accountId == account.id && it.source == SourceKind.MSGRAPH }
        // Where this sync began: what is changed here after it, while the pull runs, is left for the next push rather than written over.
        val mark = store.lastJournalId()
        val pushed = push(account, colls)
        var a = 0; var u = 0; var r = 0
        for (c in colls.filter { it.syncEnabled }) pull(account.id, c, mark).let { a += it.added; u += it.updated; r += it.removed }
        return Outcome(pushed, a, u, r)
    }

    private suspend fun pull(accountId: Long, c: Collection, mark: Long): ImportResult {
        val list = api.events(c.remoteId ?: return ImportResult())
        val fp = MessageDigest.getInstance("SHA-256").digest(list.joinToString("|") { it.str("id") + ":" + it.str("changeKey") }.toByteArray()).joinToString("") { "%02x".format(it) }
        val key = "fp:${c.id}"
        if (store.accountStore.extra(accountId)[key] == fp) return ImportResult()
        val today = LocalDate.now(zone)
        val window = DayRange(today.minusYears(1), today.plusYears(2))
        val series = list.mapNotNull { e ->
            val m = item(e, c.id) ?: return@mapNotNull null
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
            val seen = inst.mapNotNull { it.str("originalStart")?.let { s -> runCatching { LocalDateTime.parse(s.take(19)) }.getOrNull() } }.toSet()
            val expected = Expansion.occurrences(m.copy(id = 1), emptyList(), window, ZoneOffset.UTC, c).map { it.start.atZone(ZoneOffset.UTC).toLocalDateTime() }
            // None listed at all is every day deleted, now that a failure is no longer read as none.
            val missing = expected.filter { it !in seen }.map { t ->
                if (m.isAllDay) TimeSpec.AllDay(t.toLocalDate()) else m.start.withLocal(t.atZone(ZoneOffset.UTC).withZoneSameInstant((m.start as? TimeSpec.Zoned)?.zone ?: zone).toLocalDateTime())
            }
            IcsSeries(m.copy(exdates = m.exdates + missing), overrides)
        }
        val r = store.replaceContents(c.id, series, "Outlook calendar “${c.title}”", actor = "sync", localSince = mark)
        store.accountStore.setExtra(accountId, mapOf(key to fp))
        return r
    }

    /** The id of series [seriesId]'s instance that starts (or started, before it was moved) at [at]. */
    private fun instanceAt(seriesId: String, at: TimeSpec): String? {
        val utc = at.instant(zone).atZone(ZoneOffset.UTC).toLocalDateTime()
        // A series deleted on Outlook meanwhile has no instances to write to; the next read takes it away here too.
        val list = try {
            api.instances(seriesId, utc.toLocalDate().minusDays(1), utc.toLocalDate().plusDays(2))
        } catch (e: SyncProblem) {
            if (e.kind == SyncProblem.Kind.NOT_FOUND) return null else throw e
        }
        return list.firstOrNull { it.str("originalStart")?.let { s -> runCatching { LocalDateTime.parse(s.take(19)) }.getOrNull() } == utc }?.str("id")
    }

    /** Deletes series [seriesId]'s instances on the days [exdates] take out; returns how many went. */
    private fun skip(seriesId: String, exdates: List<TimeSpec>): Int {
        val utc = exdates.map { it.instant(zone).atZone(ZoneOffset.UTC).toLocalDateTime() }.toSet()
        val list = try {
            api.instances(seriesId, utc.min().toLocalDate().minusDays(1), utc.max().toLocalDate().plusDays(2))
        } catch (e: SyncProblem) {
            if (e.kind == SyncProblem.Kind.NOT_FOUND) return 0 else throw e
        }
        return list.filter { it.str("originalStart")?.let { s -> runCatching { LocalDateTime.parse(s.take(19)) }.getOrNull() } in utc }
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
                val now = store.itemNow(j.itemId)
                if (before != null && before.collectionId in byId && (now == null || now.collectionId != before.collectionId)) {
                    // An occurrence changed here first holds its series' id, copied with its fields: deleting by it would delete the series.
                    val seriesId = before.masterId?.let { store.itemNow(it) }?.extra?.get(ID)
                    before.extra[ID]?.takeIf { before.masterId == null || it != seriesId }?.let { if (api.delete(it)) n++ }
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
                val body = json(now, withRecurrence = now.masterId == null) ?: continue
                if (now.masterId != null && id == null) {
                    // An occurrence changed here: written to that instance of the series.
                    val rid = now.recurrenceId ?: continue
                    id = instanceAt(seriesId ?: continue, rid) ?: continue
                }
                // The UID as transactionId: a create sent again after its answer was lost makes no second event.
                val r = if (id == null) api.insert(c.remoteId!!, JsonObject(body + ("transactionId" to JsonPrimitive(now.uid))))
                else api.patch(id, body).let { r404 ->
                    if (r404.code != 404 || now.masterId != null) return@let r404
                    // Gone from where it was: moved to another calendar on Outlook (with a new id there), the change follows it; deleted, it is written again.
                    val moved = api.byUid(now.uid).firstOrNull()?.str("id")
                    if (moved != null) api.patch(moved, body) else api.insert(c.remoteId!!, JsonObject(body + ("transactionId" to JsonPrimitive(now.uid))))
                }
                if (r.code in 200..299) {
                    val gid = r.body?.str("id") ?: id
                    store.annotate(now.id, mapOf(ID to gid, CHANGE to r.body?.str("changeKey"), "graph:fp" to null))
                    byId[now.collectionId]?.let { store.accountStore.setExtra(account.id, mapOf("fp:${it.id}" to null)) }
                    n++
                    // Days taken out of the series here: their instances go, checked against Outlook, so a push cut short is finished by the next.
                    if (now.masterId == null && gid != null && now.exdates.isNotEmpty()) n += skip(gid, now.exdates)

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
