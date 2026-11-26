package com.wasimaster.wmcalendar.data

import com.wasimaster.wmcalendar.engine.Account
import com.wasimaster.wmcalendar.engine.AccountState
import com.wasimaster.wmcalendar.engine.AlertOwner
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.CollectionType
import com.wasimaster.wmcalendar.engine.Route
import com.wasimaster.wmcalendar.engine.SourceKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.time.Instant

/** Row mapping for accounts and calendars, and their JSON for the journal. */
internal object Rows {
    const val COLLECTION_COLUMNS = "id, account_id, source, name, name_override, color, color_override, type, read_only, visible, " +
        "sync_enabled, route, ckey, remote_id, alert_owner, default_alarms, default_allday_alarms, ord, is_holidays, zone"

    fun collection(r: Row) = Collection(
        id = r.long(0),
        accountId = r.long(1),
        source = enumOr(r.string(2), SourceKind.LOCAL),
        name = r.string(3) ?: "",
        nameOverride = r.string(4),
        color = r.int(5),
        colorOverride = r.intOrNull(6),
        type = enumOr(r.string(7), CollectionType.EVENTS),
        readOnly = r.bool(8),
        visible = r.bool(9),
        syncEnabled = r.bool(10),
        route = enumOr(r.string(11), Route.ACTIVE),
        key = r.string(12),
        remoteId = r.string(13),
        alertOwner = enumOr(r.string(14), AlertOwner.WM),
        defaultAlarms = ints(r.string(15)),
        defaultAllDayAlarms = ints(r.string(16)),
        order = r.int(17),
        isHolidays = r.bool(18),
        zone = r.string(19),
    )

    fun collectionArgs(c: Collection): Array<Any?> = arrayOf(
        c.accountId, c.source.name, c.name, c.nameOverride, c.color, c.colorOverride, c.type.name, c.readOnly, c.visible,
        c.syncEnabled, c.route.name, c.key, c.remoteId, c.alertOwner.name, c.defaultAlarms.joinToString(","),
        c.defaultAllDayAlarms.joinToString(","), c.order, c.isHolidays, c.zone,
    )

    const val COLLECTION_SET = "account_id = ?, source = ?, name = ?, name_override = ?, color = ?, color_override = ?, type = ?, " +
        "read_only = ?, visible = ?, sync_enabled = ?, route = ?, ckey = ?, remote_id = ?, alert_owner = ?, default_alarms = ?, " +
        "default_allday_alarms = ?, ord = ?, is_holidays = ?, zone = ?"

    const val COLLECTION_INSERT_COLUMNS = "account_id, source, name, name_override, color, color_override, type, read_only, visible, " +
        "sync_enabled, route, ckey, remote_id, alert_owner, default_alarms, default_allday_alarms, ord, is_holidays, zone"

    fun collectionJson(c: Collection): String = buildJsonObject {
        put("id", c.id); put("accountId", c.accountId); put("source", c.source.name); put("name", c.name)
        c.nameOverride?.let { put("nameOverride", it) }
        put("color", c.color)
        c.colorOverride?.let { put("colorOverride", it) }
        put("type", c.type.name); put("readOnly", c.readOnly); put("visible", c.visible); put("syncEnabled", c.syncEnabled)
        put("route", c.route.name)
        c.key?.let { put("key", it) }
        c.remoteId?.let { put("remoteId", it) }
        put("alertOwner", c.alertOwner.name); put("defaultAlarms", c.defaultAlarms.joinToString(","))
        put("defaultAllDayAlarms", c.defaultAllDayAlarms.joinToString(",")); put("order", c.order); put("isHolidays", c.isHolidays)
        c.zone?.let { put("zone", it) }
    }.toString()

    fun collectionFromJson(text: String): Collection {
        val o = Json.parseToJsonElement(text).jsonObject
        return Collection(
            id = o.l("id") ?: 0, accountId = o.l("accountId") ?: 0, source = enumOr(o.s("source"), SourceKind.LOCAL), name = o.s("name") ?: "",
            nameOverride = o.s("nameOverride"), color = o.l("color")?.toInt() ?: 0, colorOverride = o.l("colorOverride")?.toInt(),
            type = enumOr(o.s("type"), CollectionType.EVENTS), readOnly = o.b("readOnly") ?: false, visible = o.b("visible") ?: true,
            syncEnabled = o.b("syncEnabled") ?: true, route = enumOr(o.s("route"), Route.ACTIVE), key = o.s("key"), remoteId = o.s("remoteId"),
            alertOwner = enumOr(o.s("alertOwner"), AlertOwner.WM), defaultAlarms = ints(o.s("defaultAlarms")),
            defaultAllDayAlarms = ints(o.s("defaultAllDayAlarms")), order = (o["order"] as? JsonPrimitive)?.intOrNull ?: 0,
            isHolidays = o.b("isHolidays") ?: false, zone = o.s("zone"),
        )
    }

    const val ACCOUNT_COLUMNS = "id, kind, label, user, base_url, state, last_success, last_error"

    fun account(r: Row) = Account(
        id = r.long(0), kind = enumOr(r.string(1), SourceKind.LOCAL), label = r.string(2) ?: "", user = r.string(3) ?: "",
        baseUrl = r.string(4) ?: "", state = enumOr(r.string(5), AccountState.OK),
        lastSuccess = r.longOrNull(6)?.let { Instant.fromEpochMilliseconds(it) }, lastError = r.string(7),
    )

    fun ints(s: String?): List<Int> = s?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: emptyList()

    inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E = name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: fallback

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.l(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull
}
