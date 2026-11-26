package com.wasimaster.wmcalendar.data

import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.AlertLevel
import com.wasimaster.wmcalendar.engine.Attendee
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.ItemType
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.Privacy
import com.wasimaster.wmcalendar.engine.Status
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmsuite.calendar.RRuleCodec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlin.time.Instant

/** Items as JSON, the form the store keeps them in and the journal records them in. */
object ItemCodec {
    private val json = Json { ignoreUnknownKeys = true }

    /** "D:2024-01-05", "F:2024-01-05T09:00", or "Z:2024-01-05T09:00@Europe/Paris". */
    fun spec(t: TimeSpec): String = when (t) {
        is TimeSpec.AllDay -> "D:${t.date}"
        is TimeSpec.Floating -> "F:${t.local}"
        is TimeSpec.Zoned -> "Z:${t.local}@${t.zone.id}"
    }

    fun spec(s: String): TimeSpec = when {
        s.startsWith("D:") -> TimeSpec.AllDay(LocalDate.parse(s.substring(2)))
        s.startsWith("F:") -> TimeSpec.Floating(LocalDateTime.parse(s.substring(2)))
        s.startsWith("Z:") -> {
            val at = s.lastIndexOf('@')
            TimeSpec.Zoned(LocalDateTime.parse(s.substring(2, at)), TimeZone.of(s.substring(at + 1)))
        }
        else -> throw IllegalArgumentException("Not a time: $s")
    }

    fun encode(item: Item): String = toJson(item).toString()

    /** Throws [IllegalArgumentException] when [text] is not an item. */
    fun decode(text: String): Item = try {
        fromJson(json.parseToJsonElement(text).jsonObject)
    } catch (e: IllegalArgumentException) {
        throw e
    } catch (e: RuntimeException) {
        throw IllegalArgumentException("Not an item: ${e.message}", e)
    }

    fun toJson(i: Item): JsonObject = buildJsonObject {
        put("id", i.id)
        put("collectionId", i.collectionId)
        put("uid", i.uid)
        put("type", i.type.name)
        put("title", i.title)
        if (i.description.isNotEmpty()) put("description", i.description)
        if (i.location.isNotEmpty()) put("location", i.location)
        if (i.url.isNotEmpty()) put("url", i.url)
        i.color?.let { put("color", it) }
        put("start", spec(i.start))
        put("end", spec(i.end))
        if (i.rules.isNotEmpty()) put("rules", buildJsonArray { i.rules.forEach { add(JsonPrimitive(RRuleCodec.format(it))) } })
        if (i.rdates.isNotEmpty()) put("rdates", buildJsonArray { i.rdates.forEach { add(JsonPrimitive(spec(it))) } })
        if (i.exdates.isNotEmpty()) put("exdates", buildJsonArray { i.exdates.forEach { add(JsonPrimitive(spec(it))) } })
        i.recurrenceId?.let { put("recurrenceId", spec(it)) }
        i.masterId?.let { put("masterId", it) }
        if (i.status != Status.NONE) put("status", i.status.name)
        if (!i.busy) put("busy", false)
        if (i.privacy != Privacy.PUBLIC) put("privacy", i.privacy.name)
        if (i.alarms.isNotEmpty()) put("alarms", buildJsonArray {
            i.alarms.forEach { a ->
                add(buildJsonObject {
                    put("m", a.minutesBefore)
                    if (a.fromEnd) put("end", true)
                    a.at?.let { put("at", it.toEpochMilliseconds()) }
                    a.level?.let { put("level", it.name) }
                })
            }
        })
        if (i.attendees.isNotEmpty()) put("attendees", buildJsonArray {
            i.attendees.forEach { a ->
                add(buildJsonObject {
                    put("email", a.email)
                    if (a.name.isNotEmpty()) put("name", a.name)
                    put("ps", a.partstat.name)
                    if (a.optional) put("opt", true)
                    if (a.isSelf) put("self", true)
                    if (a.isOrganizer) put("org", true)
                })
            }
        })
        i.organizer?.let { put("organizer", it) }
        if (i.categories.isNotEmpty()) put("categories", buildJsonArray { i.categories.forEach { add(JsonPrimitive(it)) } })
        i.icon?.let { put("icon", it) }
        i.due?.let { put("due", spec(it)) }
        i.completedAt?.let { put("completedAt", it.toEpochMilliseconds()) }
        if (i.priority != 0) put("priority", i.priority)
        if (i.percent != 0) put("percent", i.percent)
        i.parentUid?.let { put("parentUid", it) }
        if (i.sequence != 0) put("sequence", i.sequence)
        if (i.extra.isNotEmpty()) put("extra", buildJsonObject { i.extra.forEach { (k, v) -> put(k, v) } })
        i.created?.let { put("created", it.toEpochMilliseconds()) }
        i.modified?.let { put("modified", it.toEpochMilliseconds()) }
    }

    fun fromJson(o: JsonObject): Item = Item(
        id = o.long("id") ?: 0,
        collectionId = o.long("collectionId") ?: 0,
        uid = o.str("uid") ?: "",
        type = o.str("type")?.let { runCatching { ItemType.valueOf(it) }.getOrNull() } ?: ItemType.EVENT,
        title = o.str("title") ?: "",
        description = o.str("description") ?: "",
        location = o.str("location") ?: "",
        url = o.str("url") ?: "",
        color = o.long("color")?.toInt(),
        start = spec(o.str("start")!!),
        end = spec(o.str("end")!!),
        rules = o.arr("rules").mapNotNull { RRuleCodec.parseOrNull((it as JsonPrimitive).contentOrNull) },
        rdates = o.arr("rdates").map { spec((it as JsonPrimitive).content) },
        exdates = o.arr("exdates").map { spec((it as JsonPrimitive).content) },
        recurrenceId = o.str("recurrenceId")?.let { spec(it) },
        masterId = o.long("masterId"),
        status = o.str("status")?.let { runCatching { Status.valueOf(it) }.getOrNull() } ?: Status.NONE,
        busy = (o["busy"] as? JsonPrimitive)?.booleanOrNull ?: true,
        privacy = o.str("privacy")?.let { runCatching { Privacy.valueOf(it) }.getOrNull() } ?: Privacy.PUBLIC,
        alarms = o.arr("alarms").map { e ->
            val a = e.jsonObject
            Alarm(
                minutesBefore = (a["m"] as? JsonPrimitive)?.intOrNull ?: 0,
                fromEnd = (a["end"] as? JsonPrimitive)?.booleanOrNull ?: false,
                at = a.long("at")?.let { Instant.fromEpochMilliseconds(it) },
                level = a.str("level")?.let { runCatching { AlertLevel.valueOf(it) }.getOrNull() },
            )
        },
        attendees = o.arr("attendees").map { e ->
            val a = e.jsonObject
            Attendee(
                email = a.str("email") ?: "",
                name = a.str("name") ?: "",
                partstat = a.str("ps")?.let { runCatching { Partstat.valueOf(it) }.getOrNull() } ?: Partstat.NEEDS_ACTION,
                optional = (a["opt"] as? JsonPrimitive)?.booleanOrNull ?: false,
                isSelf = (a["self"] as? JsonPrimitive)?.booleanOrNull ?: false,
                isOrganizer = (a["org"] as? JsonPrimitive)?.booleanOrNull ?: false,
            )
        },
        organizer = o.str("organizer"),
        categories = o.arr("categories").mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
        icon = o.str("icon"),
        due = o.str("due")?.let { spec(it) },
        completedAt = o.long("completedAt")?.let { Instant.fromEpochMilliseconds(it) },
        priority = (o["priority"] as? JsonPrimitive)?.intOrNull ?: 0,
        percent = (o["percent"] as? JsonPrimitive)?.intOrNull ?: 0,
        parentUid = o.str("parentUid"),
        sequence = (o["sequence"] as? JsonPrimitive)?.intOrNull ?: 0,
        extra = (o["extra"] as? JsonObject)?.mapValues { (it.value as? JsonPrimitive)?.contentOrNull ?: it.value.toString() } ?: emptyMap(),
        created = o.long("created")?.let { Instant.fromEpochMilliseconds(it) },
        modified = o.long("modified")?.let { Instant.fromEpochMilliseconds(it) },
    )

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.arr(k: String): List<JsonElement> = (this[k] as? JsonArray)?.jsonArray ?: emptyList()
}
