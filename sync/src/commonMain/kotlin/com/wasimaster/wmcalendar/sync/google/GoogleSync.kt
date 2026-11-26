package com.wasimaster.wmcalendar.sync.google

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.Account
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.Status
import com.wasimaster.wmcalendar.engine.Tasks
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.ics.ImportResult
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import com.wasimaster.wmcalendar.sync.Plain
import com.wasimaster.wmcalendar.sync.SyncProblem
import com.wasimaster.wmcalendar.sync.oauth.RestJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import com.wasimaster.wmcalendar.sync.Iso
import com.wasimaster.wmcalendar.sync.formEncode
import com.wasimaster.wmsuite.time.atStartOfDay
import com.wasimaster.wmsuite.time.atZone
import com.wasimaster.wmsuite.time.now
import com.wasimaster.wmsuite.time.toEpochMilli
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

/** A calendar or task list on the Google account, as listed when connecting. */
data class GoogleCalendar(val id: String, val name: String, val color: Int?, val writable: Boolean, val primary: Boolean, val zone: String?, val tasks: Boolean = false)

/** Google Calendar's and Google Tasks' REST APIs, as much as sync needs. */
class GoogleApi(private val rest: RestJson) {
    private fun enc(s: String) = formEncode(s)
    private val cal = "https://www.googleapis.com/calendar/v3"
    private val tasks = "https://tasks.googleapis.com/tasks/v1"

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    /** One page of a list. An error, even one with a JSON body, is never read as an empty page: that would empty the calendar. */
    private fun body(r: RestJson.Reply): JsonObject {
        if (r.code !in 200..299) throw SyncProblem("Google answered ${r.code}", SyncProblem.Kind.SERVER)
        return r.body ?: throw SyncProblem("Google answered ${r.code}", SyncProblem.Kind.SERVER)
    }

    /** The next page token, refusing one already followed, which would page for ever. */
    private fun next(b: JsonObject, seen: MutableSet<String>): String? = b.str("nextPageToken")?.also {
        if (!seen.add(it)) throw SyncProblem("Google kept sending the same page", SyncProblem.Kind.SERVER)
    }

    suspend fun calendars(): List<GoogleCalendar> {
        val out = ArrayList<GoogleCalendar>()
        val seen = HashSet<String>()
        var page: String? = null
        do {
            val r = body(rest.get("$cal/users/me/calendarList?maxResults=250" + (page?.let { "&pageToken=" + enc(it) } ?: "")))
            r["items"]?.jsonArray?.forEach { e ->
                val o = e.jsonObject
                if (o["deleted"]?.jsonPrimitive?.contentOrNull == "true") return@forEach
                out += GoogleCalendar(
                    o.str("id") ?: return@forEach, o.str("summaryOverride") ?: o.str("summary").orEmpty(), o.str("backgroundColor")?.let { runCatching { com.wasimaster.wmcalendar.engine.ics.IcsCodec.parseColor(it) }.getOrNull() },
                    o.str("accessRole") in setOf("owner", "writer"), o.str("primary") == "true", o.str("timeZone"),
                )
            }
            page = next(r, seen)
        } while (page != null)
        return out
    }

    /** The calendar's own reminders, used by events that keep the default. */
    suspend fun defaultReminders(calendarId: String): List<Int> =
        rest.get("$cal/users/me/calendarList/${enc(calendarId)}").body?.get("defaultReminders")?.jsonArray
            ?.mapNotNull { it.jsonObject.takeIf { o -> o.str("method") == "popup" }?.get("minutes")?.jsonPrimitive?.intOrNull }.orEmpty()

    data class Page(val events: List<JsonObject>, val syncToken: String?)

    /** Every event (with a sync token) or what changed since [syncToken]. Null when Google forgot the token. */
    suspend fun events(calendarId: String, syncToken: String?): Page? {
        val out = ArrayList<JsonObject>()
        val seen = HashSet<String>()
        var page: String? = null
        var token: String? = null
        do {
            val url = "$cal/calendars/${enc(calendarId)}/events?maxResults=2500" + (if (syncToken != null) "&syncToken=" + enc(syncToken) else "") + (page?.let { "&pageToken=" + enc(it) } ?: "")
            val r = rest.get(url)
            if (r.code == 410) return null
            if (r.code == 404) throw SyncProblem("This calendar is no longer on the Google account", SyncProblem.Kind.NOT_FOUND)
            val b = body(r)
            (b["items"] as? JsonArray)?.forEach { (it as? JsonObject)?.takeIf { o -> o["id"] is JsonPrimitive }?.let(out::add) }
            page = next(b, seen)
            token = b.str("nextSyncToken") ?: token
        } while (page != null)
        // An event listed twice (it changed while the pages were read): the later copy is the newer one.
        return Page(out.associateBy { it.str("id") }.values.toList(), token)
    }

    sealed interface Write {
        data class Ok(val id: String, val etag: String?) : Write
        data object Conflict : Write
        data object Gone : Write
    }

    private fun write(r: RestJson.Reply): Write = when (r.code) {
        in 200..299 -> Write.Ok(r.body?.str("id") ?: "", r.etag)
        409, 412 -> Write.Conflict
        404, 410 -> Write.Gone
        else -> throw SyncProblem("Google refused the change (${r.code})", SyncProblem.Kind.SERVER)
    }

    suspend fun insert(calendarId: String, body: JsonObject) = write(rest.call("POST", "$cal/calendars/${enc(calendarId)}/events", body))
    suspend fun patch(calendarId: String, id: String, body: JsonObject, etag: String?) =
        write(rest.call("PATCH", "$cal/calendars/${enc(calendarId)}/events/${enc(id)}", body, etag?.let { mapOf("If-Match" to it) } ?: emptyMap()))
    suspend fun delete(calendarId: String, id: String) = rest.call("DELETE", "$cal/calendars/${enc(calendarId)}/events/${enc(id)}").code.let { it in 200..299 || it == 404 || it == 410 }
    suspend fun event(calendarId: String, id: String) = rest.get("$cal/calendars/${enc(calendarId)}/events/${enc(id)}").body

    /** The ids of the events (not deleted) with iCalUID [uid] in calendar [calendarId]. */
    suspend fun byUid(calendarId: String, uid: String): List<String> =
        rest.get("$cal/calendars/${enc(calendarId)}/events?iCalUID=" + enc(uid)).takeIf { it.code in 200..299 }?.body?.get("items")?.jsonArray
            ?.mapNotNull { (it as? JsonObject)?.takeIf { o -> o.str("status") != "cancelled" }?.str("id") }.orEmpty()
    /** The instance of a series at [original], so one changed occurrence can be written. */
    suspend fun instanceId(calendarId: String, seriesId: String, original: String): String? =
        rest.get("$cal/calendars/${enc(calendarId)}/events/${enc(seriesId)}/instances?originalStart=" + enc(original) + "&showDeleted=true").body
            ?.get("items")?.jsonArray?.firstOrNull()?.jsonObject?.str("id")

    // Google Tasks

    suspend fun taskLists(): List<GoogleCalendar> = rest.get("$tasks/users/@me/lists?maxResults=100").body?.get("items")?.jsonArray?.map {
        val o = it.jsonObject
        GoogleCalendar(o.str("id")!!, o.str("title").orEmpty(), null, true, false, null, tasks = true)
    }.orEmpty()

    suspend fun tasks(listId: String): List<JsonObject> {
        val out = ArrayList<JsonObject>()
        val seen = HashSet<String>()
        var page: String? = null
        do {
            val r = rest.get("$tasks/lists/${enc(listId)}/tasks?maxResults=100&showCompleted=true&showHidden=true" + (page?.let { "&pageToken=" + enc(it) } ?: ""))
            if (r.code == 404) throw SyncProblem("This task list is no longer on the Google account", SyncProblem.Kind.NOT_FOUND)
            val b = body(r)
            (b["items"] as? JsonArray)?.forEach { (it as? JsonObject)?.takeIf { o -> o["id"] is JsonPrimitive }?.let(out::add) }
            page = next(b, seen)
        } while (page != null)
        return out
    }

    suspend fun insertTask(listId: String, body: JsonObject, parent: String?) = write(rest.call("POST", "$tasks/lists/${enc(listId)}/tasks" + (parent?.let { "?parent=" + enc(it) } ?: ""), body))
    suspend fun patchTask(listId: String, id: String, body: JsonObject) = write(rest.call("PATCH", "$tasks/lists/${enc(listId)}/tasks/${enc(id)}", body))
    suspend fun deleteTask(listId: String, id: String) = rest.call("DELETE", "$tasks/lists/${enc(listId)}/tasks/${enc(id)}").code.let { it in 200..299 || it == 404 }
}

/**
 * Two-way sync of a Google account: edits made here go up first (an event whose copy on
 * Google changed meanwhile is written over, the version replaced staying in its history
 * here), then changes come down by sync token, or everything when Google has forgotten it.
 */
class GoogleSync(private val store: CalendarStore, private val api: GoogleApi, private val zone: TimeZone, private val clock: () -> Instant = { Clock.System.now() }) {
    data class Outcome(val pushed: Int, val added: Int, val updated: Int, val removed: Int)

    suspend fun sync(account: Account): Outcome {
        val colls = store.collections.value.filter { it.accountId == account.id && (it.source == SourceKind.GOOGLE || it.source == SourceKind.GOOGLE_TASKS) }
        // Where this sync began: what is changed here after it, while the pull runs, is left for the next push rather than written over.
        val mark = store.lastJournalId()
        val pushed = push(account, colls)
        var a = 0; var u = 0; var r = 0
        for (c in colls.filter { it.syncEnabled }) {
            val res = if (c.source == SourceKind.GOOGLE_TASKS) pullTasks(c, mark) else pullEvents(account.id, c, mark)
            a += res.added; u += res.updated; r += res.removed
        }
        return Outcome(pushed, a, u, r)
    }

    private suspend fun pullEvents(accountId: Long, c: Collection, mark: Long): ImportResult {
        val calId = c.remoteId ?: return ImportResult()
        val key = "tok:${c.id}"
        // Not guessed when Google could not be asked: a guess would be written into every event read now, and stay.
        val defaults = api.defaultReminders(calId)
        val token = store.accountStore.extra(accountId)[key]
        val calZone = c.zone?.let { runCatching { TimeZone.of(it) }.getOrNull() } ?: zone
        if (token != null) {
            val page = api.events(calId, token)
            if (page != null) {
                val r = applyChanges(c, page.events, calZone, defaults, mark)
                if (r != null) {
                    page.syncToken?.let { store.accountStore.setExtra(accountId, mapOf(key to it)) }
                    return r
                }
            }
        }
        val full = api.events(calId, null) ?: throw SyncProblem("Google could not list this calendar", SyncProblem.Kind.SERVER)
        val here = store.exportSeries(listOf(c.id)).associateBy { it.master.uid }
        val series = GoogleCodec.series(full.events, c.id, calZone, defaults).map { GoogleCodec.carry(it, here[it.uid], zone) }
        val r = store.replaceContents(c.id, series, "Google calendar “${c.title}”", actor = "sync", localSince = mark)
        store.accountStore.setExtra(accountId, mapOf(key to full.syncToken))
        return r
    }

    /** What changed since the token, merged into the series here; null when a full read is needed. */
    private suspend fun applyChanges(c: Collection, events: List<JsonObject>, calZone: TimeZone, defaults: List<Int>, mark: Long): ImportResult? {
        if (events.isEmpty()) return ImportResult()
        fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
        // Masters by Google id. Listed by the id alone, an occurrence changed here that still holds its series' id (copied
        // with its fields, its instance not found when it was written) could stand in for the series, and be read as its master.
        val local = store.exportSeries(listOf(c.id)).mapNotNull { s -> s.master.extra[GoogleCodec.ID]?.let { it to s.master.id } }.toMap()
        val deleted = HashSet<String>()
        val affected = LinkedHashSet<String>()
        for (e in events) {
            val parent = e.str("recurringEventId")
            val id = e.str("id") ?: continue
            if (parent == null && e.str("status") == "cancelled") deleted += id else affected += parent ?: id
        }
        val upserts = ArrayList<IcsSeries>()
        for (id in affected - deleted) {
            val changedMaster = events.firstOrNull { it.str("id") == id && it.str("recurringEventId") == null }
            val changedChildren = events.filter { it.str("recurringEventId") == id }
            val existing = local[id]?.let { store.series(it) }
            val master = changedMaster?.let { GoogleCodec.item(it, c.id, calZone, defaults) } ?: existing?.first ?: return null
            var overrides = existing?.second.orEmpty().associateBy { it.recurrenceId?.local }
            // Days cancelled before are events of their own, not part of the master's recurrence, and are not sent again with it.
            var exdates = (master.exdates + existing?.first?.exdates.orEmpty()).distinct()
            for (ch in changedChildren) {
                val rid = GoogleCodec.time(ch["originalStartTime"] as? JsonObject, calZone) ?: continue
                if (ch.str("status") == "cancelled") { overrides = overrides - rid.local; exdates = (exdates + rid).distinct() }
                else GoogleCodec.item(ch, c.id, calZone, defaults)?.let { overrides = overrides + (rid.local to it.copy(uid = master.uid)); exdates = exdates - rid }
            }
            val read = IcsSeries(master.copy(id = 0, exdates = exdates), overrides.values.map { it.copy(id = 0, masterId = null) })
            upserts += GoogleCodec.carry(read, existing?.let { IcsSeries(it.first, it.second) }, zone)
        }
        return store.applyRemote(c.id, upserts, deleted, GoogleCodec.ID, "Google calendar “${c.title}” changed", actor = "sync", localSince = mark)
    }

    private suspend fun pullTasks(c: Collection, mark: Long): ImportResult {
        val listId = c.remoteId ?: return ImportResult()
        val rows = api.tasks(listId).filter { (it["deleted"] as? JsonPrimitive)?.contentOrNull != "true" }
        val uidById = rows.associate { r -> r.jsonObject["id"]!!.jsonPrimitive.content to taskUid(r) }
        val series = rows.map { o -> IcsSeries(taskItem(o, c.id, uidById)) }
        return store.replaceContents(c.id, series, "Google Tasks list “${c.title}”", actor = "sync", localSince = mark)
    }

    private fun taskUid(o: JsonObject) = "gtask:" + o["id"]!!.jsonPrimitive.content

    private fun taskItem(o: JsonObject, collectionId: Long, uidById: Map<String, String>): Item {
        fun str(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
        // Google Tasks keeps only the date of "due", at midnight UTC.
        val due = str("due")?.let { Iso.instant(it)?.toLocalDateTime(TimeZone.UTC)?.date }
        val today = LocalDate.now(zone)
        return Tasks.new(collectionId, str("title").orEmpty(), due, today = today).copy(
            uid = taskUid(o), description = str("notes").orEmpty(),
            status = if (str("status") == "completed") Status.COMPLETED else Status.NEEDS_ACTION,
            completedAt = str("completed")?.let { Iso.instant(it) }, percent = if (str("status") == "completed") 100 else 0,
            parentUid = str("parent")?.let { uidById[it] },
            extra = (if (due == null) mapOf(Tasks.NO_DATE to "1") else emptyMap()) + (GoogleCodec.ID to str("id")!!),
        )
    }

    private fun taskJson(t: Item) = buildJsonObject {
        put("title", t.title)
        put("notes", t.description)
        put("status", if (t.isDone) "completed" else "needsAction")
        Tasks.whenOf(t)?.let { put("due", GoogleCodec.RFC3339.format(it.date.atStartOfDay().toInstant(TimeZone.UTC))) } ?: put("due", kotlinx.serialization.json.JsonNull)
        if (t.isDone) put("completed", GoogleCodec.RFC3339.format(t.completedAt ?: clock())) else put("completed", kotlinx.serialization.json.JsonNull)
    }

    private suspend fun push(account: Account, colls: List<Collection>): Int {
        val key = "push_wm"
        val since = store.accountStore.extra(account.id)[key]?.toLongOrNull() ?: store.lastJournalId().also { store.accountStore.setExtra(account.id, mapOf(key to it.toString())) }
        val rows = store.journalSince(since)
        if (rows.isEmpty()) return 0
        val byId = colls.associateBy { it.id }
        var pushed = 0
        val done = HashSet<Long>()
        // Each task's Google id by UID, for writing a subtask under its parent: read once a round, not once a task.
        val taskIds by lazy { HashMap(store.tasks(all = true).mapNotNull { t -> t.extra[GoogleCodec.ID]?.let { t.uid to it } }.toMap()) }
        // What was changed here: only those parts of a series are written, so a change made on Google to the rest stays.
        val changed = rows.filter { it.actor != "sync" }.map { it.itemId }.toSet()
        // How far the push got: a failure part way keeps what went up, so it is not sent again over a change made there since.
        var mark = since
        var at = since
        try {
            for (j in rows.filter { it.actor != "sync" }) {
                mark = at
                at = j.id
                val before = j.before
                val now = com.wasimaster.wmcalendar.sync.Moves.backHome(store, before, store.itemNow(j.itemId), GoogleCodec.ID, "google:")
                // Left one of this account's calendars (deleted or moved away).
                if (before != null && before.collectionId in byId && (now == null || now.collectionId != before.collectionId)) {
                    val c = byId.getValue(before.collectionId)
                    val gid = before.extra[GoogleCodec.ID]
                    if (gid != null && !c.readOnly) {
                        if (c.source == SourceKind.GOOGLE_TASKS) api.deleteTask(c.remoteId!!, gid)
                        else if (before.masterId == null) api.delete(c.remoteId!!, gid)
                        else store.itemNow(before.masterId!!)?.let { m ->
                            // One occurrence taken away: the series is written again with it skipped.
                            if (m.collectionId == before.collectionId) {
                                if (done.add(m.id)) pushed += putSeries(c, m.id, changed, byId.values, rows)
                                pushed += restore(c, m, before)
                            }
                        }
                        pushed++
                    }
                }
                now ?: continue
                val c = byId[now.collectionId] ?: continue
                if (c.readOnly) continue
                val masterId = now.masterId ?: now.id
                if (!done.add(masterId)) continue
                pushed += if (c.source == SourceKind.GOOGLE_TASKS) putTask(c, masterId, taskIds) else putSeries(c, masterId, changed, byId.values, rows)
            }
        } catch (e: Exception) {
            if (mark > since) store.accountStore.setExtra(account.id, mapOf(key to mark.toString()))
            throw e
        }
        store.accountStore.setExtra(account.id, mapOf(key to rows.last().id.toString()))
        return pushed
    }

    /**
     * A changed occurrence taken away here (its change undone) while the series still has that
     * day: Google keeps the instance as it was changed, so it is written back to the series' own fields.
     */
    private suspend fun restore(c: Collection, m: Item, gone: Item): Int {
        val seriesId = m.extra[GoogleCodec.ID] ?: return 0
        // One that never reached Google as an instance of its own has nothing there to put back.
        val iid = gone.extra[GoogleCodec.ID]?.takeIf { it != seriesId } ?: return 0
        val plain = Plain.occurrence(m, gone, store.series(m.id)?.second.orEmpty()) ?: return 0
        val w = api.patch(c.remoteId!!, iid, GoogleCodec.json(plain, zone, recurringEventId = seriesId), null)
        return if (w is GoogleApi.Write.Ok) 1 else 0
    }

    private suspend fun putTask(c: Collection, id: Long, taskIds: MutableMap<String, String>): Int {
        val t = store.itemNow(id) ?: return 0
        val gid = t.extra[GoogleCodec.ID]
        val parent = t.parentUid?.let { taskIds[it] }
        val w = if (gid == null) api.insertTask(c.remoteId!!, taskJson(t), parent) else api.patchTask(c.remoteId!!, gid, taskJson(t))
        if (w is GoogleApi.Write.Ok && w.id.isNotEmpty() && w.id != gid) {
            store.annotate(t.id, mapOf(GoogleCodec.ID to w.id))
            // A subtask written later this round goes under it.
            taskIds[t.uid] = w.id
        }
        return if (w is GoogleApi.Write.Ok) 1 else 0
    }

    private suspend fun putSeries(c: Collection, masterId: Long, changed: Set<Long>, colls: kotlin.collections.Collection<Collection>, rows: List<CalendarStore.JournalRow>): Int {
        val (m, overrides) = store.series(masterId) ?: return 0
        val calId = c.remoteId!!
        var gid = m.extra[GoogleCodec.ID]
        var n = 0
        // Whether the copy at [id] was deleted on Google. Written over, it would come back with every occurrence deleted
        // with it still deleted; a new event is written instead.
        suspend fun dead(id: String) = (api.event(calId, id)?.get("status") as? JsonPrimitive)?.contentOrNull == "cancelled"
        // Refused as the calendar already has an event with this UID (under an id not known here): that one takes the change.
        suspend fun adopt(): GoogleApi.Write = api.byUid(calId, m.uid).firstOrNull()?.let { api.patch(calId, it, GoogleCodec.json(m, zone), null) } ?: GoogleApi.Write.Conflict
        // A new id for each calendar and each copy it replaces, the same when sent again after a lost answer (then
        // found there alive and written over); one taken by another copy deleted there is passed over for the next.
        suspend fun anew(): GoogleApi.Write {
            for (k in 0 until 4) {
                val id = GoogleCodec.idFor("${m.uid}/$calId/${m.extra[GoogleCodec.ID]}/${clock().toEpochMilli()}/$k")
                val w = api.insert(calId, GoogleCodec.json(m, zone, newId = id))
                if (w != GoogleApi.Write.Conflict) return w
                if (!dead(id)) return api.patch(calId, id, GoogleCodec.json(m, zone), null).let { if (it == GoogleApi.Write.Gone) adopt() else it }
            }
            return adopt()
        }
        val res = if (gid == null) {
            gid = GoogleCodec.idFor(m.uid)
            // Already there: this same create, its answer lost, is written over; an old copy deleted there is not.
            api.insert(calId, GoogleCodec.json(m, zone, newId = gid)).let {
                if (it != GoogleApi.Write.Conflict) it else if (dead(gid)) anew() else api.patch(calId, gid, GoogleCodec.json(m, zone), null).let { w -> if (w == GoogleApi.Write.Gone) adopt() else w }
            }
        } else if (m.id !in changed) {
            // Only an occurrence changed: the series as Google has it is left alone.
            GoogleApi.Write.Ok(gid, m.extra[GoogleCodec.ETAG])
        } else if (com.wasimaster.wmcalendar.engine.Invites.isInvite(m, emptySet())) {
            // Someone else's event: only the answer and the person's own reminders are theirs to change.
            api.patch(calId, gid, GoogleCodec.answer(m, zone), null)
        } else when (val w = api.patch(calId, gid, GoogleCodec.json(m, zone), m.extra[GoogleCodec.ETAG])) {
            // Changed on Google too: the edit made here is written over it.
            GoogleApi.Write.Conflict -> if (!dead(gid)) api.patch(calId, gid, GoogleCodec.json(m, zone), null) else {
                // Deleted here on Google, or moved to another of the account's calendars: then the change follows it there
                // (the next read moves it here too), as written back here it would be in both.
                val moved = colls.filter { it.id != c.id && it.source == SourceKind.GOOGLE && !it.readOnly }
                    .firstNotNullOfOrNull { o -> api.byUid(o.remoteId ?: return@firstNotNullOfOrNull null, m.uid).firstOrNull()?.let { o.remoteId!! to it } }
                if (moved != null) return if (api.patch(moved.first, moved.second, GoogleCodec.json(m, zone), null) is GoogleApi.Write.Ok) 1 else 0
                // Only moved here (away and back) while deleted there: the delete stands, and the next read takes it away here.
                if (com.wasimaster.wmcalendar.sync.Moves.untouched(store, rows, m)) return 0
                anew()
            }
            // Gone from Google meanwhile: written again if changed here.
            GoogleApi.Write.Gone -> if (com.wasimaster.wmcalendar.sync.Moves.untouched(store, rows, m)) return 0 else anew()
            else -> w
        }
        if (res is GoogleApi.Write.Ok) {
            val seriesId = res.id.ifEmpty { gid }
            // Written anew: every occurrence goes again, and the ids they had belong to the old event.
            val fresh = seriesId != m.extra[GoogleCodec.ID]
            // A series written anew keeps its old id here until its occurrences have gone too: cut short, the next push
            // finds it new again (by the same id) and sends them, where with the new id kept it would think them sent.
            if (fresh || m.id in changed) n++
            if (!fresh && m.id in changed) store.annotate(m.id, mapOf(GoogleCodec.ID to seriesId, GoogleCodec.ETAG to res.etag))
            for (o in overrides) {
                if (!fresh && o.id !in changed) continue
                val rid = o.recurrenceId ?: continue
                val original = when (rid) {
                    is TimeSpec.AllDay -> rid.date.toString()
                    is TimeSpec.Zoned -> GoogleCodec.RFC3339.format(rid.local.atZone(rid.zone))
                    is TimeSpec.Floating -> GoogleCodec.RFC3339.format(rid.local.atZone(zone))
                }
                // An occurrence changed here for the first time carries the series' own id, copied with its other fields: not the instance's.
                val iid = o.extra[GoogleCodec.ID]?.takeIf { !fresh && it != seriesId && it != gid } ?: api.instanceId(calId, seriesId, original) ?: continue
                val w = api.patch(calId, iid, if (com.wasimaster.wmcalendar.engine.Invites.isInvite(o, emptySet())) GoogleCodec.answer(o, zone) else GoogleCodec.json(o, zone, recurringEventId = seriesId), null)
                if (w is GoogleApi.Write.Ok) { store.annotate(o.id, mapOf(GoogleCodec.ID to iid, GoogleCodec.ETAG to w.etag)); n++ }
            }
            if (fresh) store.annotate(m.id, mapOf(GoogleCodec.ID to seriesId, GoogleCodec.ETAG to res.etag))
        }
        return n
    }
}
