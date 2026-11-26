package com.wasimaster.wmcalendar.capi

import com.wasimaster.wmcalendar.data.SyncRun
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.EditPreview
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Route
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.UndoToken
import com.wasimaster.wmsuite.platform.localeTag
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.time.Clock
import kotlin.time.Instant

/** A failure with a code the caller can act on, answered as `{"state":"error","error":code}`. */
internal class ApiError(val code: String, message: String = code) : Exception(message)

// ---- reading arguments --------------------------------------------------------------------

internal fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.longOrNull
internal fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.intOrNull
internal fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.booleanOrNull
internal fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
internal fun JsonObject.arr(k: String): JsonArray? = this[k] as? JsonArray
internal fun JsonObject.has(k: String): Boolean = containsKey(k)

internal fun JsonObject.need(k: String): String = str(k)?.takeIf { it.isNotBlank() } ?: throw ApiError("missing_$k", "“$k” is required")
internal fun JsonObject.needLong(k: String): Long = long(k) ?: throw ApiError("missing_$k", "“$k” is required, as a number")

/** A day, "2026-12-03". */
internal fun day(s: String): LocalDate = runCatching { LocalDate.parse(s.trim()) }.getOrElse { throw ApiError("bad_date", "Not a day: $s") }

/** A wall time, "2026-12-03T10:00" (seconds allowed); a bare day reads as its midnight. */
internal fun wall(s: String): LocalDateTime {
    val t = s.trim()
    return runCatching { if ('T' in t) LocalDateTime.parse(t) else LocalDateTime(LocalDate.parse(t), LocalTime(0, 0)) }
        .getOrElse { throw ApiError("bad_time", "Not a time: $s") }
}

internal fun scopeOf(s: String?): EditScope = when (s?.trim()?.uppercase()) {
    null, "", "THIS" -> EditScope.THIS
    "FOLLOWING" -> EditScope.FOLLOWING
    "ALL" -> EditScope.ALL
    else -> throw ApiError("bad_scope", "Scope is THIS, FOLLOWING or ALL")
}

/** A colour given as a number (ARGB) or as "#RRGGBB". */
internal fun colorOf(e: JsonElement?): Int? {
    val p = e as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    p.longOrNull?.let { return it.toInt() }
    val s = p.content.trim().removePrefix("#")
    if (s.length != 6) return null
    return s.toLongOrNull(16)?.let { (0xFF000000L or it).toInt() }
}

// ---- clocks -------------------------------------------------------------------------------

internal fun nowLocal(zone: TimeZone): LocalDateTime = Clock.System.now().toLocalDateTime(zone)
internal fun today(zone: TimeZone): LocalDate = nowLocal(zone).date

/** The language quick add reads first: the system's ("en" from "en-GB"). */
internal fun language(): String = localeTag().substringBefore('-').substringBefore('_').lowercase().ifEmpty { "en" }

internal fun Instant.wallIn(zone: TimeZone): String = toLocalDateTime(zone).toString()

/**
 * A wall time typed in the local [zone], as the same kind of time [like] is: a time in another
 * zone stays in that zone (moved to the same instant), a floating time stays floating, and a
 * whole day becomes a time here.
 */
internal fun specLike(wall: LocalDateTime, like: TimeSpec?, zone: TimeZone): TimeSpec = when (like) {
    is TimeSpec.Zoned -> if (like.zone.id == zone.id) TimeSpec.Zoned(wall, zone) else TimeSpec.Zoned(wall.toInstant(zone).toLocalDateTime(like.zone), like.zone)
    is TimeSpec.Floating -> TimeSpec.Floating(wall)
    is TimeSpec.AllDay, null -> TimeSpec.Zoned(wall, zone)
}

// ---- answers ------------------------------------------------------------------------------

internal object Wire {
    fun calendar(c: Collection, defaultId: Long?) = buildJsonObject {
        put("id", c.id); put("title", c.title); put("color", c.shownColor); put("writable", !c.readOnly)
        put("visible", c.visible); put("default", c.id == defaultId)
        put("events", c.holdsEvents); put("tasks", c.holdsTasks); put("account", c.accountId); put("source", c.source.name)
        put("holidays", c.isHolidays)
    }

    fun isActive(c: Collection) = c.route == Route.ACTIVE

    fun instance(i: Instance) = buildJsonObject {
        // As the phone's bridge has it.
        put("item", i.itemId); put("master", i.masterId); put("occurrence", i.key.occurrence.toString())
        put("calendar", i.collectionId); put("title", i.title); put("location", i.location); put("color", i.color)
        put("start", i.startLocal.toString()); put("end", i.endLocal.toString()); put("allDay", i.allDay)
        put("task", i.isTask); put("done", i.done); put("recurring", i.recurring); put("readOnly", i.readOnly)
        // And what the terminal draws besides.
        put("startDay", i.startDay.toString()); put("endDay", i.endDay.toString())
        put("busy", i.busy); put("status", i.status.name); put("icon", i.icon); put("alarms", i.hasAlarms)
        put("attendees", i.attendeeCount); put("partstat", i.selfPartstat?.name); put("organizer", i.organizer)
    }

    fun undo(t: UndoToken?): JsonElement = if (t == null || t.group <= 0) JsonNull else buildJsonObject { put("group", t.group); put("label", t.label) }

    fun preview(p: EditPreview) = buildJsonObject {
        put("scope", p.scope.name); put("affected", p.affected); put("overridesLost", p.overridesLost)
        put("overridesKept", p.overridesKept); put("notified", p.notified)
    }

    fun run(r: SyncRun, zone: TimeZone) = buildJsonObject {
        put("account", r.accountId); put("at", r.at.wallIn(zone)); put("ok", r.ok); put("message", r.message)
        put("added", r.added); put("updated", r.updated); put("removed", r.removed); put("durationMs", r.durationMs)
    }

    /** An item's start or end as the terminal shows it: the wall time here. */
    fun local(t: TimeSpec, zone: TimeZone): String = t.localIn(zone).toString()

    /** A short form of an item, for history. */
    fun brief(i: Item?, zone: TimeZone): JsonElement = if (i == null) JsonNull else buildJsonObject {
        put("title", i.title); put("start", local(i.start, zone)); put("end", local(i.end, zone)); put("allDay", i.isAllDay)
        put("location", i.location); put("calendar", i.collectionId)
    }
}
