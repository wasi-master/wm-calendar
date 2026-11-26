package com.wasimaster.wmcalendar.capi

import com.wasimaster.wmcalendar.engine.AlertOwner
import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.CollectionKeys
import com.wasimaster.wmcalendar.engine.CollectionType
import com.wasimaster.wmcalendar.engine.Countdowns
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.Habits
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.ItemType
import com.wasimaster.wmcalendar.engine.Route
import com.wasimaster.wmcalendar.engine.SearchQuery
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.Tasks
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.UndoToken
import com.wasimaster.wmcalendar.engine.ics.ContentLines
import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import com.wasimaster.wmcalendar.engine.ics.ImportMode
import com.wasimaster.wmcalendar.sync.IcsSubscriptions
import com.wasimaster.wmcalendar.sync.KtorHttp
import com.wasimaster.wmcalendar.sync.dav.CalDavDiscovery
import com.wasimaster.wmcalendar.sync.dav.Dav
import com.wasimaster.wmcalendar.sync.dav.KtorDavHttp
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.plusMinutes
import com.wasimaster.wmsuite.whenparse.When
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/**
 * The methods of wmcal_call, each documented in native/API.md. They read and write only
 * through the store, so every change is journalled, shows in history and can be undone, as on
 * the phone. Changes are made as "you": the person at the terminal.
 */
internal object Api {
    /** Most days one instances call returns: a year and a day, for the agenda and scripts. */
    private const val MAX_DAYS = 366

    /** Most days of digests at once: a year view with a week each side. */
    private const val MAX_DIGEST_DAYS = 400

    /** Calendar colours for new calendars, as the phone's picker has them. */
    private val PALETTE = listOf(
        0xFFD50000L, 0xFFE67C73L, 0xFFF4511EL, 0xFFF6BF26L, 0xFF33B679L, 0xFF0B8043L, 0xFF039BE5L, 0xFF3F51B5L,
        0xFF7986CBL, 0xFF8E24AAL, 0xFF616161L, 0xFF795548L, 0xFFAD1457L, 0xFFEF6C00L, 0xFFC0CA33L, 0xFF009688L,
        0xFF1E5BC6L, 0xFF4285F4L, 0xFFB39DDBL, 0xFFD81B60L, 0xFFA79B8EL, 0xFF0B6E79L, 0xFF5B6B2FL, 0xFF263238L,
    ).map { it.toInt() }

    private const val LOCAL_ACCOUNT = "On this computer"

    suspend fun call(s: State, method: String, a: JsonObject): JsonElement? = when (method) {
        "status" -> status(s)
        "calendars" -> calendars(s)
        "instances" -> instances(s, a)
        "parse" -> parse(s, a)
        "save" -> save(s, a)
        "busy" -> busy(s, a)
        "delete" -> delete(s, a, preview = false)
        "preview_delete" -> delete(s, a, preview = true)
        "undo" -> undo(s, a)
        "last_undo" -> Wire.undo(s.store.lastUndoable())
        "tasks" -> tasks(s, a)
        "task_toggle" -> taskToggle(s, a)
        "accounts" -> accounts(s)
        "data_version" -> buildJsonObject { put("version", s.sql.dataVersion()) }
        "reload" -> reload(s)
        "item" -> item(s, a)
        "edit" -> edit(s, a, preview = false)
        "preview_edit" -> edit(s, a, preview = true)
        "duplicate" -> duplicate(s, a)
        "move" -> move(s, a)
        "history" -> history(s, a)
        "search" -> search(s, a)
        "digests" -> digests(s, a)
        "collection_save" -> collectionSave(s, a)
        "set_visible" -> setVisible(s, a)
        "habits" -> habits(s)
        "habit_check" -> habitCheck(s, a)
        "countdowns" -> countdowns(s)
        "import_ics" -> importIcs(s, a)
        "export_ics" -> exportIcs(s, a)
        "settings_get" -> settingsGet(s)
        "settings_set" -> settingsSet(s, a)
        else -> throw ApiError("unknown_method", "No method “$method”")
    }

    /** The calls that wait on the network, run outside the core's lock. */
    suspend fun network(s: State, method: String, a: JsonObject): JsonElement? = when (method) {
        "sync" -> sync(s, a)
        "subscribe" -> subscribe(s, a)
        "caldav_add" -> caldavAdd(s, a)
        else -> throw ApiError("unknown_method", "No method “$method”")
    }

    // ---- the store as a whole -------------------------------------------------------------

    suspend fun status(s: State): JsonObject {
        val colls = s.store.collections.value
        val version = s.sql.dataVersion()
        return buildJsonObject {
            put("calendars", colls.size)
            put("ready", colls.any { !it.readOnly })
            put("version", Core.API_VERSION)
            put("dataDir", s.dir)
            put("zone", s.zone.id)
            put("today", today(s.zone).toString())
            put("now", nowLocal(s.zone).toString())
            put("firstDay", s.settings.firstDay().name)
            put("use24h", s.settings.use24h())
            put("defaultLength", s.settings.defaultLength())
            put("defaultCalendar", defaultCalendar(s, task = false)?.id)
            put("secrets", s.secrets.where)
            put("accounts", s.sync.accounts().size)
            put("dataVersion", version)
        }
    }

    private suspend fun reload(s: State): JsonObject {
        s.settings.reload()
        s.store.reloadFromDisk()
        s.store.habits.reload()
        s.store.countdowns.reload()
        s.applySettings()
        return status(s)
    }

    // ---- calendars ------------------------------------------------------------------------

    private fun active(s: State): List<Collection> = s.store.collections.value.filter { Wire.isActive(it) }

    private fun calendars(s: State): JsonArray {
        val def = defaultCalendar(s, task = false)?.id
        return buildJsonArray { for (c in active(s)) add(Wire.calendar(c, def)) }
    }

    private fun writable(s: State, task: Boolean) = active(s).filter { !it.readOnly && (if (task) it.holdsTasks else it.holdsEvents) }

    /** Where a new event (or task) goes: the default calendar if it can take it, else the first that can. */
    private fun defaultCalendar(s: State, task: Boolean): Collection? {
        val w = writable(s, task)
        return w.firstOrNull { it.id == s.settings.defaultCalendar() } ?: w.firstOrNull()
    }

    /** A calendar named by id or by title (case ignored); null when [e] names none. */
    private fun calendarArg(s: State, e: JsonElement?, task: Boolean): Collection? {
        val p = e as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        val list = writable(s, task)
        p.longOrNull?.let { id -> return list.firstOrNull { it.id == id } ?: throw ApiError("no_calendar", "No writable calendar $id") }
        val name = p.content.trim()
        if (name.isEmpty()) return null
        return list.firstOrNull { it.title.equals(name, ignoreCase = true) } ?: throw ApiError("no_calendar", "No writable calendar called “$name”")
    }

    private suspend fun collectionSave(s: State, a: JsonObject): JsonObject {
        val id = a.long("id")
        val title = a.str("title")?.trim()?.ifEmpty { null }
        val color = colorOf(a["color"])
        val type = a.str("type")?.uppercase()?.let { t ->
            runCatching { CollectionType.valueOf(t) }.getOrElse { throw ApiError("bad_type", "Type is EVENTS, TASKS or BOTH") }
        }
        val existing = id?.let { cid -> s.store.collections.value.firstOrNull { it.id == cid } ?: throw ApiError("not_found", "No calendar $cid") }
        val next = when {
            existing == null -> Collection(
                accountId = s.store.localAccount(LOCAL_ACCOUNT), source = SourceKind.LOCAL,
                name = title ?: throw ApiError("missing_title", "A new calendar needs a title"),
                color = color ?: PALETTE[(s.store.collections.value.size * 7 + 3) % PALETTE.size],
                type = type ?: CollectionType.EVENTS,
            )
            // A calendar of this computer is changed itself; one from a server keeps the server's
            // name and colour, with the person's own on top, as the phone does.
            existing.source == SourceKind.LOCAL -> existing.copy(
                name = title ?: existing.name, color = color ?: existing.color, type = type ?: existing.type,
            )
            else -> existing.copy(nameOverride = title ?: existing.nameOverride, colorOverride = color ?: existing.colorOverride)
        }
        val saved = s.store.saveCollection(next)
        a.bool("visible")?.let { s.store.setVisible(saved, it) }
        return buildJsonObject { put("id", saved) }
    }

    private suspend fun setVisible(s: State, a: JsonObject): JsonArray {
        val id = a.needLong("id")
        val visible = a.bool("visible") ?: throw ApiError("missing_visible", "“visible” is required")
        if (s.store.collections.value.none { it.id == id }) throw ApiError("not_found", "No calendar $id")
        s.store.setVisible(id, visible)
        return calendars(s)
    }

    // ---- reading events -------------------------------------------------------------------

    /** The days [a] asks for ("from", "to"), at most [max] of them; a week from today by default. */
    private fun range(s: State, a: JsonObject, max: Int, days: Int = 7): DayRange {
        val from = a.str("from")?.let(::day) ?: today(s.zone)
        val to = a.str("to")?.let(::day) ?: from.plusDays(days - 1)
        if (to < from) throw ApiError("bad_range", "“to” is before “from”")
        return DayRange(from, minOf(to, from.plusDays(max - 1)))
    }

    private fun instances(s: State, a: JsonObject): JsonArray =
        buildJsonArray { s.store.queryInstances(range(s, a, MAX_DAYS), s.zone).forEach { add(Wire.instance(it)) } }

    private fun busy(s: State, a: JsonObject): JsonArray = buildJsonArray {
        s.store.queryInstances(range(s, a, 31, days = 1), s.zone)
            .filter { it.busy && !it.allDay && !it.isTask }
            .forEach { add(buildJsonObject { put("start", it.startLocal.toString()); put("end", it.endLocal.toString()) }) }
    }

    private fun digests(s: State, a: JsonObject): JsonArray {
        val r = range(s, a, MAX_DIGEST_DAYS, days = 365)
        val list = s.store.digestsOf(r, s.store.queryInstances(r, s.zone), s.zone)
        return buildJsonArray {
            for (d in list) add(buildJsonObject {
                put("date", d.date.toString()); put("count", d.count); put("busyMinutes", d.busyMinutes)
                put("colors", buildJsonArray { d.colors.forEach { add(JsonPrimitive(it)) } })
            })
        }
    }

    private fun search(s: State, a: JsonObject): JsonArray {
        val query = a.need("query")
        val limit = (a.int("limit") ?: 100).coerceIn(1, 500)
        val read = SearchQuery.read(query, today(s.zone), s.settings.firstDay())
        return buildJsonArray { s.store.runSearch(read, s.zone, limit).forEach { add(Wire.instance(it)) } }
    }

    /** A series and the occurrence [a] names: by "master" and "occurrence", or by an item "id". */
    private suspend fun resolve(s: State, a: JsonObject): Pair<Long, kotlinx.datetime.LocalDateTime?> {
        val occ = a.str("occurrence")?.let(::wall)
        a.long("master")?.let { return it to occ }
        val id = a.long("id") ?: throw ApiError("missing_master", "“master” (or “id”) is required")
        val found = s.store.item(id) ?: throw notFound()
        val masterId = found.masterId ?: return found.id to occ
        val rid = found.recurrenceId
        if (occ != null || rid == null) return masterId to occ
        val m = s.store.item(masterId) ?: throw notFound()
        return masterId to Expansion.wallInSeries(m, rid)
    }

    private fun notFound() = ApiError("not_found", "That event is no longer there")

    private suspend fun item(s: State, a: JsonObject): JsonObject {
        val zone = s.zone
        val (masterId, occ) = resolve(s, a)
        val (m, overrides) = s.store.series(masterId) ?: throw notFound()
        val at = occ ?: m.start.local
        val override = if (m.isRecurring) overrides.firstOrNull { o -> o.recurrenceId?.let { Expansion.wallInSeries(m, it) } == at } else null
        val shown = override ?: m
        val start = override?.start ?: if (m.isRecurring) m.start.withLocal(at) else m.start
        val end = override?.end ?: if (m.isRecurring) start.plus(m.duration) else m.end
        val coll = s.store.collections.value.firstOrNull { it.id == m.collectionId }
        return buildJsonObject {
            put("id", shown.id); put("master", m.id); put("uid", m.uid); put("calendar", m.collectionId)
            put("calendarTitle", coll?.title); put("calendarColor", coll?.shownColor); put("color", shown.color ?: coll?.shownColor)
            put("type", shown.type.name); put("task", shown.isTask); put("done", shown.isDone)
            put("title", shown.title); put("location", shown.location); put("notes", shown.description); put("url", shown.url)
            put("allDay", start.isAllDay); put("start", Wire.local(start, zone)); put("end", Wire.local(end, zone))
            put("zone", start.zoneId); put("occurrence", at.toString())
            put("recurring", m.isRecurring); put("isOverride", override != null)
            put("rrule", m.rules.firstOrNull()?.let { RRuleCodec.format(it) })
            put("reminders", buildJsonArray { shown.alarms.filter { it.at == null && !it.fromEnd }.forEach { add(JsonPrimitive(it.minutesBefore)) } })
            put("attendees", buildJsonArray {
                for (p in shown.attendees) add(buildJsonObject {
                    put("email", p.email); put("name", p.name); put("partstat", p.partstat.name)
                    put("optional", p.optional); put("self", p.isSelf); put("organizer", p.isOrganizer)
                })
            })
            put("organizer", shown.organizer)
            put("status", shown.status.name); put("busy", shown.busy); put("privacy", shown.privacy.name)
            put("categories", buildJsonArray { shown.categories.forEach { add(JsonPrimitive(it)) } })
            put("due", shown.due?.let { Wire.local(it, zone) }); put("priority", shown.priority)
            put("readOnly", coll?.readOnly ?: true)
            put("created", shown.created?.wallIn(zone)); put("modified", shown.modified?.wallIn(zone))
        }
    }

    private suspend fun history(s: State, a: JsonObject): JsonArray {
        val uid = a.str("uid") ?: run {
            val (masterId, _) = resolve(s, a)
            s.store.item(masterId)?.uid ?: throw notFound()
        }
        return buildJsonArray {
            for (h in s.store.history(uid)) add(buildJsonObject {
                put("at", h.at.wallIn(s.zone)); put("actor", h.actor); put("op", h.op); put("group", h.group); put("undone", h.undone)
                put("before", Wire.brief(h.before, s.zone)); put("after", Wire.brief(h.after, s.zone))
            })
        }
    }

    // ---- quick add and saving -------------------------------------------------------------

    private fun parse(s: State, a: JsonObject): JsonObject {
        val text = a.str("text").orEmpty()
        val now = nowLocal(s.zone)
        val r = When.parseAny(text, now, language())
        return buildJsonObject {
            put("title", r.title)
            r.start(now)?.let { put("start", it.toString()) }
            r.end(now, s.settings.defaultLength().minutes)?.let { put("end", it.toString()) }
            put("allDay", r.allDay)
            r.rule?.let { put("rrule", RRuleCodec.format(it)) }
            r.location?.let { put("location", it) }
            put("reminders", buildJsonArray { r.reminders.forEach { add(JsonPrimitive(it)) } })
            put("language", r.language)
        }
    }

    /**
     * An event or task from a draft, as the phone's bridge reads one: {title, start, end?,
     * allDay?, location?, notes?, calendar?, rrule?, reminders?, task?}, or {text} read as quick
     * add reads it, any field given beside it winning over the reading. A task needs no start.
     */
    private fun draft(s: State, o: JsonObject): Item {
        val zone = s.zone
        val now = nowLocal(zone)
        val read = o.str("text")?.takeIf { it.isNotBlank() }?.let { When.parseAny(it, now, language()) }
        val task = o.bool("task") == true
        val cal = calendarArg(s, o["calendar"], task) ?: defaultCalendar(s, task)
            ?: throw ApiError("no_calendar", "There is no calendar to save to")
        val title = o.str("title") ?: read?.title ?: ""
        val reminders = o.arr("reminders")?.mapNotNull { (it as? JsonPrimitive)?.intOrNull } ?: read?.reminders.orEmpty()
        val rules = (o.str("rrule")?.takeIf { it.isNotBlank() } ?: read?.rule?.let(RRuleCodec::format))
            ?.let { RRuleCodec.parseOrNull(it) ?: throw ApiError("bad_rrule", "Not a repeat rule: $it") }?.let { listOf(it) }.orEmpty()
        val startText = o.str("start")
        if (task && startText == null && read?.start(now) == null) {
            // A task with no date: on no day, as the phone's task list adds one.
            return Tasks.new(collectionId = cal.id, title = title, day = null, today = today(zone))
                .copy(description = o.str("notes").orEmpty(), location = o.str("location") ?: read?.location.orEmpty())
        }
        val start = startText?.let(::wall) ?: read?.start(now) ?: throw ApiError("no_start", "The draft has no start")
        val allDay = o.bool("allDay") ?: read?.allDay ?: false
        val length = s.settings.defaultLength()
        val end = o.str("end")?.let(::wall) ?: read?.end(now, length.minutes) ?: start.plusMinutes(length)
        val st: TimeSpec = if (allDay) TimeSpec.AllDay(start.date) else TimeSpec.Zoned(start, zone)
        val en: TimeSpec = if (allDay) TimeSpec.AllDay(maxOf(end.date, start.date.plusDays(1))) else TimeSpec.Zoned(maxOf(end, start), zone)
        return Item(
            collectionId = cal.id, uid = "", type = if (task) ItemType.TASK else ItemType.EVENT,
            title = title, location = o.str("location") ?: read?.location.orEmpty(), description = o.str("notes").orEmpty(),
            start = st, end = en, rules = rules,
            due = if (task) st else null,
            alarms = reminders.ifEmpty { if (allDay) cal.defaultAllDayAlarms else cal.defaultAlarms }.map { Alarm(minutesBefore = it) },
        )
    }

    private suspend fun save(s: State, a: JsonObject): JsonObject {
        val item = draft(s, a.obj("draft") ?: a)
        val (id, token) = s.store.create(item)
        return buildJsonObject { put("id", id); put("undo", Wire.undo(token)) }
    }

    // ---- changing events ------------------------------------------------------------------

    private fun requireWritable(s: State, collectionId: Long) {
        val c = s.store.collections.value.firstOrNull { it.id == collectionId }
        if (c == null || c.readOnly) throw ApiError("read_only", "This calendar cannot be changed here")
    }

    /**
     * [base] with the [f]ields given: title, location, notes, busy, allDay, start, end (wall
     * times here), rrule ("" for none) and reminders (minutes before). Times keep their kind:
     * an event in another zone stays in it. A start moved without an end keeps the length.
     */
    private fun applyFields(s: State, base: Item, f: JsonObject): Item {
        val zone = s.zone
        var e = base
        f.str("title")?.let { e = e.copy(title = it) }
        f.str("location")?.let { e = e.copy(location = it) }
        f.str("notes")?.let { e = e.copy(description = it) }
        f.bool("busy")?.let { e = e.copy(busy = it) }
        if (f.has("allDay") || f.has("start") || f.has("end")) {
            val allDay = f.bool("allDay") ?: base.isAllDay
            val switched = allDay != base.isAllDay
            val st = f.str("start")?.let(::wall) ?: base.start.localIn(zone)
            val length = if (switched) (if (allDay) 24L * 60 else s.settings.defaultLength().toLong()) else base.duration.inWholeMinutes
            val en = f.str("end")?.let(::wall) ?: if (f.has("start") || switched) st.plusMinutes(length) else base.end.localIn(zone)
            e = if (allDay) {
                e.copy(start = TimeSpec.AllDay(st.date), end = TimeSpec.AllDay(maxOf(en.date, st.date.plusDays(1))))
            } else {
                val likeStart = if (base.isAllDay) null else base.start
                val likeEnd = if (base.isAllDay) null else base.end
                e.copy(start = specLike(st, likeStart, zone), end = specLike(maxOf(en, st), likeEnd, zone))
            }
            if (e.isTask && e.due != null) e = e.copy(due = e.start)
        }
        if (f.has("rrule")) {
            val text = f.str("rrule")?.trim().orEmpty()
            e = e.copy(rules = if (text.isEmpty()) emptyList() else listOf(RRuleCodec.parseOrNull(text) ?: throw ApiError("bad_rrule", "Not a repeat rule: $text")))
        }
        f.arr("reminders")?.let { list ->
            val relative = list.mapNotNull { (it as? JsonPrimitive)?.intOrNull }.distinct().map { Alarm(minutesBefore = it) }
            // Reminders at a fixed moment or from the end are not shown in the editor; they stay.
            e = e.copy(alarms = relative + e.alarms.filter { it.at != null || it.fromEnd })
        }
        return e
    }

    private suspend fun edit(s: State, a: JsonObject, preview: Boolean): JsonObject {
        val masterId = a.needLong("master")
        val (m, overrides) = s.store.series(masterId) ?: throw notFound()
        val occ = a.str("occurrence")?.let(::wall) ?: m.start.local
        val scope = scopeOf(a.str("scope"))
        // The occurrence as the editor holds it: its own changed copy, or the series' fields at its time.
        val base = if (!m.isRecurring) m else overrides.firstOrNull { o -> o.recurrenceId?.let { Expansion.wallInSeries(m, it) } == occ }
            ?: m.start.withLocal(occ).let { st -> m.copy(start = st, end = st.plus(m.duration)) }
        val f = a.obj("fields") ?: JsonObject(emptyMap())
        val edited = applyFields(s, base, f)
        if (preview) return Wire.preview(s.store.previewEdit(masterId, occ, edited, scope))
        requireWritable(s, m.collectionId)
        val target = calendarArg(s, f["calendar"], m.isTask)
        val token = s.store.edit(masterId, occ, edited, scope)
        // Another calendar is a move of the whole series, as on the phone.
        val moved = if (target != null && target.id != m.collectionId) s.store.move(masterId, target.id) else null
        return buildJsonObject { put("undo", Wire.undo(moved ?: token)); put("edit", Wire.undo(token)); put("moved", Wire.undo(moved)) }
    }

    private suspend fun delete(s: State, a: JsonObject, preview: Boolean): JsonObject {
        val (masterId, given) = resolve(s, a)
        val (m, _) = s.store.series(masterId) ?: throw notFound()
        val occ = given ?: m.start.local
        val scope = scopeOf(a.str("scope"))
        if (preview) return Wire.preview(s.store.previewDelete(masterId, occ, scope))
        requireWritable(s, m.collectionId)
        val token = s.store.delete(masterId, occ, scope)
        return buildJsonObject { put("undo", Wire.undo(token)) }
    }

    private suspend fun duplicate(s: State, a: JsonObject): JsonObject {
        val masterId = a.needLong("master")
        val m = s.store.item(masterId) ?: throw notFound()
        val target = calendarArg(s, a["calendar"], m.isTask)
        if (target == null) requireWritable(s, m.collectionId)
        val (id, token) = s.store.duplicate(masterId, target?.id)
        return buildJsonObject { put("id", id); put("undo", Wire.undo(token)) }
    }

    private suspend fun move(s: State, a: JsonObject): JsonObject {
        val masterId = a.needLong("master")
        val m = s.store.item(masterId) ?: throw notFound()
        requireWritable(s, m.collectionId)
        val target = calendarArg(s, a["calendar"], m.isTask) ?: throw ApiError("missing_calendar", "“calendar” is required")
        val token = s.store.move(masterId, target.id)
        return buildJsonObject { put("undo", Wire.undo(token)) }
    }

    private suspend fun undo(s: State, a: JsonObject): JsonObject {
        val token = a.long("group")?.let { UndoToken(it, a.str("label").orEmpty()) } ?: s.store.lastUndoable()
            ?: return buildJsonObject { put("undone", false); put("label", JsonNull); put("redo", JsonNull) }
        val redo = s.store.undo(token)
        return buildJsonObject { put("undone", redo != null); put("label", token.label); put("redo", Wire.undo(redo)) }
    }

    // ---- tasks ----------------------------------------------------------------------------

    private fun tasks(s: State, a: JsonObject): JsonArray {
        val zone = s.zone
        val day0 = today(zone)
        val withDone = a.bool("done") == true
        val colors = s.store.collections.value.associate { it.id to it.shownColor }
        val list = s.store.tasks(all = a.bool("all") == true)
            .filter { withDone || !it.isDone }
            .sortedWith(compareBy<Item>({ it.isDone }, { Tasks.whenOf(it)?.local?.toString() ?: "~" }, { -it.priority }, { it.title.lowercase() }))
            .take(500)
        return buildJsonArray {
            for (t in list) add(buildJsonObject {
                put("id", t.id); put("title", t.title); put("calendar", t.collectionId); put("color", t.color ?: colors[t.collectionId])
                put("due", Tasks.whenOf(t)?.let { Wire.local(it, zone) }); put("allDay", Tasks.whenOf(t)?.isAllDay ?: true)
                put("done", t.isDone); put("priority", t.priority); put("notes", t.description); put("recurring", t.isRecurring)
                put("group", Tasks.group(t, day0, zone).name)
            })
        }
    }

    private suspend fun taskToggle(s: State, a: JsonObject): JsonObject {
        val id = a.needLong("id")
        val t = s.store.item(id)?.takeIf { it.isTask } ?: throw ApiError("no_task", "No task $id")
        requireWritable(s, t.collectionId)
        val next = if (t.isDone) Tasks.reopen(t) else Tasks.complete(t, Clock.System.now())
        val token = s.store.put(next, (if (t.isDone) "Reopen “" else "Done: “") + t.title + "”")
        return buildJsonObject { put("done", next.isDone); put("undo", Wire.undo(token)) }
    }

    // ---- habits and countdowns ------------------------------------------------------------

    private fun habits(s: State): JsonArray {
        val day0 = today(s.zone)
        val first = s.settings.firstDay()
        val log = s.store.habits.log.value
        return buildJsonArray {
            for (h in s.store.habits.habits.value) {
                val l = log[h.id].orEmpty()
                val streak = Habits.streak(h, l, day0, first)
                add(buildJsonObject {
                    put("id", h.id); put("name", h.name); put("icon", h.icon); put("color", h.color); put("target", h.target)
                    put("schedule", h.schedule.encode()); put("archived", h.archived); put("due", Habits.isDue(h, day0))
                    put("today", l[day0] ?: 0); put("streak", streak.length); put("streakInWeeks", streak.inWeeks)
                    put("best", Habits.best(h, l, day0, first))
                    // The last seven days' counts, oldest first, today last.
                    put("week", buildJsonArray { for (i in 6 downTo 0) add(JsonPrimitive(l[day0.minusDays(i)] ?: 0)) })
                })
            }
        }
    }

    private fun habitCheck(s: State, a: JsonObject): JsonObject {
        val id = a.needLong("id")
        val h = s.store.habits.habits.value.firstOrNull { it.id == id } ?: throw ApiError("not_found", "No habit $id")
        val d: LocalDate = a.str("day")?.let(::day) ?: today(s.zone)
        val now = s.store.habits.log.value[id]?.get(d) ?: 0
        // Without a count, one more check-in, or none again once the target is met.
        val count = (a.int("count") ?: if (now >= h.target) 0 else now + 1).coerceIn(0, 1000)
        val before = s.store.habits.set(id, d, count)
        return buildJsonObject { put("count", count); put("before", before) }
    }

    private fun countdowns(s: State): JsonArray {
        val now = nowLocal(s.zone)
        return buildJsonArray {
            for (c in s.store.countdowns.all.value) {
                val r = Countdowns.remaining(c, now, s.zone)
                add(buildJsonObject {
                    put("id", c.id); put("title", c.title); put("target", c.target.toString()); put("next", Countdowns.next(c, now).toString())
                    put("allDay", c.allDay); put("color", c.color); put("icon", c.icon); put("yearly", c.yearly)
                    put("past", r.past); put("days", r.days); put("hours", r.hours); put("minutes", r.minutes)
                    put("weeks", r.weeks); put("months", r.months)
                })
            }
        }
    }

    // ---- files ----------------------------------------------------------------------------

    private suspend fun importIcs(s: State, a: JsonObject): JsonObject {
        val path = a.need("path")
        val bytes = Files.readBytes(path) ?: throw ApiError("no_file", "Cannot read $path")
        // Folds joined in the bytes, so a long line folded inside a character keeps it.
        val text = ContentLines.unfoldBytes(bytes).decodeToString().removePrefix("﻿")
        if (!text.contains("BEGIN:VCALENDAR", ignoreCase = true) && !text.contains("BEGIN:VEVENT", ignoreCase = true)) {
            throw ApiError("not_a_calendar", "$path is not a calendar file")
        }
        val cal = IcsCodec.decode(text, s.zone)
        val target = calendarArg(s, a["calendar"], task = false) ?: defaultCalendar(s, task = false)
            ?: throw ApiError("no_calendar", "There is no calendar to import into")
        val mode = when (a.str("mode")?.trim()?.lowercase()) {
            null, "", "skip", "skip_existing" -> ImportMode.SKIP_EXISTING
            "replace" -> ImportMode.REPLACE
            "both", "keep_both" -> ImportMode.KEEP_BOTH
            else -> throw ApiError("bad_mode", "Mode is skip, replace or both")
        }
        val name = path.substringAfterLast('/')
        val (r, token) = if (a.bool("preview") == true) s.store.previewImport(target.id, cal.series, mode) to null
        else s.store.import(target.id, cal.series, mode, "Import “$name”")
        return buildJsonObject {
            put("calendar", target.id); put("events", cal.series.size); put("skipped", cal.skipped)
            put("added", r.added); put("updated", r.updated); put("same", r.same); put("elsewhere", r.elsewhere); put("removed", r.removed)
            put("undo", Wire.undo(token))
        }
    }

    private suspend fun exportIcs(s: State, a: JsonObject): JsonObject {
        val path = a.need("path")
        val shown = active(s).filter { it.holdsEvents || it.holdsTasks }
        val ids = a.arr("calendars")?.mapNotNull { (it as? JsonPrimitive)?.longOrNull }?.filter { id -> shown.any { it.id == id } }
            ?: shown.map { it.id }
        if (ids.isEmpty()) throw ApiError("no_calendar", "No calendar to export")
        val series = s.store.exportSeries(ids)
        val one = ids.singleOrNull()?.let { id -> shown.firstOrNull { it.id == id } }
        val text = IcsCodec.encode(series, one?.title, one?.shownColor)
        if (!Files.writeText(path, text)) throw ApiError("write_failed", "Cannot write $path")
        return buildJsonObject { put("path", path); put("events", series.size); put("calendars", ids.size) }
    }

    // ---- settings -------------------------------------------------------------------------

    private fun settingsGet(s: State): JsonObject = buildJsonObject {
        put("values", JsonObject(s.settings.all.mapValues { JsonPrimitive(it.value) }))
        put("firstDay", s.settings.firstDay().name)
        put("use24h", s.settings.use24h())
        put("defaultLength", s.settings.defaultLength())
        put("defaultCalendar", defaultCalendar(s, task = false)?.id)
    }

    private fun settingsSet(s: State, a: JsonObject): JsonObject {
        val values = a.obj("values") ?: throw ApiError("missing_values", "“values” is required")
        val updates = values.mapValues { (k, v) ->
            if (!Settings.isOwn(k)) throw ApiError("not_own_key", "“$k” is not the terminal's to change (its keys start with ${Settings.OWN_PREFIX})")
            (v as? JsonPrimitive)?.contentOrNull
        }
        if (!s.settings.write(updates)) throw ApiError("write_failed", "Cannot write settings.json")
        return settingsGet(s)
    }

    // ---- accounts and the network ---------------------------------------------------------

    private fun accounts(s: State): JsonArray {
        val zone = s.zone
        val syncable = s.sync.accounts().map { it.id }.toSet()
        val colls = s.store.collections.value
        return buildJsonArray {
            for (acc in s.store.accounts.value) add(buildJsonObject {
                put("id", acc.id); put("kind", acc.kind.name); put("label", acc.label); put("user", acc.user)
                put("baseUrl", acc.baseUrl); put("state", acc.state.name)
                put("lastSuccess", acc.lastSuccess?.wallIn(zone)); put("lastError", acc.lastError)
                put("syncable", acc.id in syncable)
                if (acc.id in syncable) put("nextDue", s.sync.nextDue(acc).wallIn(zone))
                put("calendars", buildJsonArray { colls.filter { it.accountId == acc.id }.forEach { add(JsonPrimitive(it.id)) } })
                put("log", buildJsonArray { s.store.accountStore.log(acc.id, 5).forEach { add(Wire.run(it, zone)) } })
            })
        }
    }

    private suspend fun sync(s: State, a: JsonObject): JsonObject {
        val account = a.long("account")
        val runs = if (account != null) {
            if (s.store.accounts.value.none { it.id == account }) throw ApiError("not_found", "No account $account")
            listOf(s.sync.sync(account, force = true))
        } else {
            s.sync.syncAll(force = a.bool("force") ?: true)
        }
        return buildJsonObject { put("runs", buildJsonArray { runs.forEach { add(Wire.run(it, s.zone)) } }) }
    }

    private fun hostOf(url: String): String =
        url.substringAfter("://").substringBefore('/').substringBefore('?').substringAfterLast('@').substringBefore(':').removePrefix("www.")

    private suspend fun subscribe(s: State, a: JsonObject): JsonObject {
        val url = a.need("url")
        val probe = IcsSubscriptions.probe(KtorHttp(), url, s.zone)
        val name = a.str("name")?.trim()?.ifEmpty { null } ?: probe.calendar.name?.trim()?.ifEmpty { null } ?: hostOf(probe.url)
        if (a.bool("probe") == true) {
            return buildJsonObject { put("url", probe.url); put("name", name); put("events", probe.calendar.series.size) }
        }
        val color = colorOf(a["color"]) ?: PALETTE[(s.store.collections.value.size * 7 + 3) % PALETTE.size]
        val refresh = (a.int("refresh") ?: s.settings.subscriptionRefresh()).coerceIn(15, 10080)
        val id = IcsSubscriptions.add(s.store, probe, name, color, refresh, a.bool("remind") == true)
        return buildJsonObject { put("account", id); put("name", name); put("events", probe.calendar.series.size) }
    }

    private suspend fun caldavAdd(s: State, a: JsonObject): JsonObject {
        val url = a.need("url")
        val user = a.need("user").trim()
        val password = a.str("password") ?: throw ApiError("missing_password", "“password” is required")
        val found = CalDavDiscovery.discover(Dav(KtorDavHttp(user, password)), url)
        if (a.bool("discover") == true) {
            return buildJsonObject {
                put("home", found.home)
                put("calendars", buildJsonArray {
                    for (c in found.calendars) add(buildJsonObject {
                        put("url", c.url); put("name", c.name); put("color", c.color); put("events", c.events); put("tasks", c.tasks); put("writable", c.writable)
                    })
                })
            }
        }
        val wanted = a.arr("calendars")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet()
        val chosen = found.calendars.filter { c -> if (wanted != null) c.url in wanted else c.events || c.tasks }
        if (chosen.isEmpty()) throw ApiError("no_calendar", "The server has no calendar to add")
        val label = user + " · " + hostOf(CalDavDiscovery.normalise(url))
        val id = s.store.accountStore.addWithCalendars(SourceKind.CALDAV, label, found.home, user, mapOf(IcsSubscriptions.REFRESH to "30")) { acct ->
            chosen.mapIndexed { n, c ->
                val key = CollectionKeys.dav(c.url)
                val taken = s.store.collections.value.any { it.key == key && it.route == Route.ACTIVE }
                Collection(
                    accountId = acct, source = SourceKind.CALDAV, name = c.name, color = c.color ?: PALETTE[n % PALETTE.size],
                    readOnly = !c.writable, key = key, remoteId = c.url, route = if (taken) Route.SHADOW else Route.ACTIVE, alertOwner = AlertOwner.WM,
                    type = if (c.tasks && !c.events) CollectionType.TASKS else if (c.tasks) CollectionType.BOTH else CollectionType.EVENTS,
                )
            }
        }
        if (!s.secrets.put("dav:$id", password)) {
            // An account whose password could not be kept would only fail every sync.
            s.store.accountStore.remove(id)
            throw ApiError("secret_failed", "The password could not be kept")
        }
        val run = s.sync.sync(id)
        return buildJsonObject { put("account", id); put("calendars", chosen.size); put("run", Wire.run(run, s.zone)) }
    }
}
