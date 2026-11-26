package com.wasimaster.wmcalendar.capi

import com.wasimaster.wmsuite.platform.regionFirstDayOfWeek
import com.wasimaster.wmsuite.platform.uses24HourClock
import kotlinx.datetime.DayOfWeek
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * settings.json in the data folder, which the desktop app writes too: a flat map from the
 * phone's key names to text. Only keys this app owns ([OWN_PREFIX]) are ever written, and the
 * file is read again just before each write, so whatever the desktop put there stays as it was.
 */
internal class Settings(private val path: String) {
    private var raw: Map<String, JsonElement> = emptyMap()

    init {
        reload()
    }

    fun reload() {
        raw = read()
    }

    private fun read(): Map<String, JsonElement> {
        val text = Files.readText(path) ?: return emptyMap()
        return runCatching { (Json.parseToJsonElement(text) as? JsonObject)?.toMap() }.getOrNull() ?: emptyMap()
    }

    /** Every key's text. A value the desktop wrote as a number or a flag reads as its text. */
    val all: Map<String, String>
        get() = raw.filterValues { it !is JsonNull }.mapValues { (_, v) -> (v as? JsonPrimitive)?.content ?: v.toString() }

    operator fun get(key: String): String? = raw[key]?.takeIf { it !is JsonNull }?.let { (it as? JsonPrimitive)?.content ?: it.toString() }

    /** Sets (or, with null, removes) [values], all of them keys this app owns. */
    fun write(values: Map<String, String?>): Boolean {
        val next = read().toMutableMap()
        for ((k, v) in values) {
            require(isOwn(k)) { "not_own_key" }
            if (v == null) next.remove(k) else next[k] = JsonPrimitive(v)
        }
        val ok = Files.writeText(path, JsonObject(next).toString())
        if (ok) raw = next
        return ok
    }

    fun bool(key: String, default: Boolean): Boolean = this[key]?.toBooleanStrictOrNull() ?: default

    /** The first day of the week: the phone's `first_day` ("locale", "MONDAY", "SUNDAY", "SATURDAY"). */
    fun firstDay(): DayOfWeek = when (val v = this["first_day"]) {
        "MONDAY", "SUNDAY", "SATURDAY" -> DayOfWeek.valueOf(v)
        else -> regionFirstDayOfWeek()
    }

    /** The phone's `time_format` ("system", "12", "24"). */
    fun use24h(): Boolean = when (this["time_format"]) {
        "12" -> false
        "24" -> true
        else -> uses24HourClock()
    }

    /** Minutes a new event lasts (`default_length`). */
    fun defaultLength(): Int = this["default_length"]?.toIntOrNull()?.coerceIn(5, 24 * 60) ?: 60

    /** The calendar new events go to (`default_calendar`), by id. */
    fun defaultCalendar(): Long? = this["default_calendar"]?.toLongOrNull()

    /** Minutes between refreshes of a new subscription (`subscription_refresh`). */
    fun subscriptionRefresh(): Int = this["subscription_refresh"]?.toIntOrNull()?.coerceIn(15, 10080) ?: 360

    companion object {
        /** The terminal app's own keys: its last view, its colours. Nothing else is written. */
        const val OWN_PREFIX = "tui_"

        fun isOwn(key: String) = key.startsWith(OWN_PREFIX) && key.length > OWN_PREFIX.length
    }
}
