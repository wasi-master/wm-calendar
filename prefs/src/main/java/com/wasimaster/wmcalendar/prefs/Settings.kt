package com.wasimaster.wmcalendar.prefs

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.vector.ImageVector
import com.wasimaster.wmsuite.settings.SettingLevel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Who a setting belongs to, which decides whether it travels in a settings file.
 * [DEVICE] describes this phone; [PROTECTED] is something a file from someone else must never change.
 */
enum class Portability { PORTABLE, DEVICE, PROTECTED }

/** How a value is kept, read back from a file, and clamped. */
interface Codec<T> {
    fun read(sp: SharedPreferences, key: String, default: T): T
    fun write(editor: SharedPreferences.Editor, key: String, value: T)
    /** The value [raw] stands for, clamped, or null when it is not one this setting understands. */
    fun parse(raw: JsonElement): T?
    fun encode(value: T): JsonElement
}

object Codecs {
    val bool = object : Codec<Boolean> {
        override fun read(sp: SharedPreferences, key: String, default: Boolean) = sp.getBoolean(key, default)
        override fun write(editor: SharedPreferences.Editor, key: String, value: Boolean) { editor.putBoolean(key, value) }
        override fun parse(raw: JsonElement) = (raw as? JsonPrimitive)?.booleanOrNull
        override fun encode(value: Boolean) = JsonPrimitive(value)
    }

    fun int(range: IntRange) = object : Codec<Int> {
        override fun read(sp: SharedPreferences, key: String, default: Int) = sp.getInt(key, default).coerceIn(range)
        override fun write(editor: SharedPreferences.Editor, key: String, value: Int) { editor.putInt(key, value.coerceIn(range)) }
        override fun parse(raw: JsonElement) = (raw as? JsonPrimitive)?.intOrNull?.coerceIn(range)
        override fun encode(value: Int) = JsonPrimitive(value)
    }

    fun float(range: ClosedFloatingPointRange<Float>) = object : Codec<Float> {
        override fun read(sp: SharedPreferences, key: String, default: Float) = sp.getFloat(key, default).coerceIn(range)
        override fun write(editor: SharedPreferences.Editor, key: String, value: Float) { editor.putFloat(key, value.coerceIn(range)) }
        override fun parse(raw: JsonElement) = (raw as? JsonPrimitive)?.doubleOrNull?.toFloat()?.coerceIn(range)
        override fun encode(value: Float) = JsonPrimitive(value)
    }

    /** A word from a fixed set; anything else reads as the default. */
    fun word(allowed: Collection<String>?) = object : Codec<String> {
        override fun read(sp: SharedPreferences, key: String, default: String) =
            (sp.getString(key, default) ?: default).let { if (allowed == null || it in allowed) it else default }
        override fun write(editor: SharedPreferences.Editor, key: String, value: String) { editor.putString(key, value) }
        override fun parse(raw: JsonElement) = (raw as? JsonPrimitive)?.contentOrNull?.takeIf { (allowed == null || it in allowed) && it.length <= 2000 }
        override fun encode(value: String) = JsonPrimitive(value)
    }

    fun <E : Enum<E>> enum(values: Array<E>) = object : Codec<E> {
        override fun read(sp: SharedPreferences, key: String, default: E) = sp.getString(key, null)?.let { n -> values.firstOrNull { it.name == n } } ?: default
        override fun write(editor: SharedPreferences.Editor, key: String, value: E) { editor.putString(key, value.name) }
        override fun parse(raw: JsonElement) = (raw as? JsonPrimitive)?.contentOrNull?.let { n -> values.firstOrNull { it.name == n } }
        override fun encode(value: E) = JsonPrimitive(value.name)
    }

    /** An ordered list of words, for orders and multi-choices. */
    fun words(allowed: Collection<String>?) = object : Codec<List<String>> {
        override fun read(sp: SharedPreferences, key: String, default: List<String>) =
            sp.getString(key, null)?.split(',')?.filter { it.isNotBlank() && (allowed == null || it in allowed) } ?: default
        override fun write(editor: SharedPreferences.Editor, key: String, value: List<String>) { editor.putString(key, value.joinToString(",")) }
        override fun parse(raw: JsonElement) = when (raw) {
            is JsonArray -> raw.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            is JsonPrimitive -> raw.contentOrNull?.split(',')
            else -> null
        }?.filter { it.isNotBlank() && (allowed == null || it in allowed) }
        override fun encode(value: List<String>) = buildJsonArray { value.forEach { add(JsonPrimitive(it)) } }
    }
}

/** What a setting's row is drawn as, so its page can be generated. */
sealed interface Control {
    data object Toggle : Control

    data class Slider(val range: ClosedFloatingPointRange<Float>, val steps: Int = 0, val format: (Float) -> String) : Control

    /** A choice of values, each with its label. [labels] maps a value's id to a string resource. */
    data class Choice(val labels: List<Pair<String, Int>>) : Control

    data class Stepper(val values: List<Int>, val format: (Int) -> String) : Control

    data class Multi(val labels: List<Pair<String, Int>>) : Control

    /** Drawn by a page of its own (a colour, an order, a gesture map). */
    data object Custom : Control
}

/**
 * One setting, declared once. Its page, search entry, reset, backup and import all come from
 * this declaration, so a setting cannot be added and then forgotten in one of them.
 */
class Setting<T>(
    val key: String,
    val default: T,
    val codec: Codec<T>,
    /** The settings route its row lives on. */
    val page: String,
    /** The heading of the group on that page, a string resource. */
    @StringRes val group: Int,
    @StringRes val title: Int,
    @StringRes val summary: Int = 0,
    /** Extra words search should match, as one string resource; 0 for none. */
    @StringRes val keywords: Int = 0,
    @StringRes val info: Int = 0,
    val level: SettingLevel = SettingLevel.BASIC,
    val control: Control,
    val icon: ImageVector? = null,
    val portability: Portability = Portability.PORTABLE,
    /** The version a setting arrived in, for the new-row mark. */
    val since: Int = 1,
    /** Hidden while this says false, as a toggle hides the options under it. */
    val visibleWhen: (PrefStore.() -> Boolean)? = null,
)

/** Every setting there is, in declaration order. */
open class SettingsRegistry {
    private val list = ArrayList<Setting<*>>()
    val all: List<Setting<*>> get() = list

    protected fun <T> add(s: Setting<T>): Setting<T> {
        require(list.none { it.key == s.key }) { "Duplicate setting key ${s.key}" }
        list += s
        return s
    }

    fun byKey(key: String): Setting<*>? = list.firstOrNull { it.key == key }

    fun onPage(page: String): List<Setting<*>> = list.filter { it.page == page }
}

/**
 * The values. Kept in SharedPreferences and mirrored in snapshot state, so a composable that
 * reads one redraws when it changes, and a widget or a tile can read one with no wait.
 */
class PrefStore(context: Context, val registry: SettingsRegistry, name: String = "prefs") {
    private val sp: SharedPreferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val values = mutableStateMapOf<String, Any?>()

    init {
        for (s in registry.all) load(s)
    }

    private fun <T> load(s: Setting<T>) {
        // A key kept as another type by an older version (an Int that became a String) throws
        // ClassCastException, which here would stop the app from starting at all.
        values[s.key] = runCatching { s.codec.read(sp, s.key, s.default) }.getOrDefault(s.default)
    }

    @Suppress("UNCHECKED_CAST")
    operator fun <T> get(s: Setting<T>): T = (values[s.key] ?: s.default) as T

    operator fun <T> set(s: Setting<T>, value: T) {
        if (get(s) == value) return
        values[s.key] = value
        sp.edit().also { s.codec.write(it, s.key, value) }.apply()
    }

    fun <T> reset(s: Setting<T>) = set(s, s.default)

    fun isDefault(s: Setting<*>): Boolean = get(s) == s.default

    /** Every value on [page], for a page-wide reset that can be undone with [restore]. */
    fun snapshot(settings: List<Setting<*>>): Map<String, Any?> = settings.associate { it.key to values[it.key] }

    @Suppress("UNCHECKED_CAST")
    fun restore(saved: Map<String, Any?>) {
        for ((k, v) in saved) {
            val s = registry.byKey(k) as? Setting<Any?> ?: continue
            set(s, v)
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun resetAll(settings: List<Setting<*>>) = settings.forEach { reset(it as Setting<Any?>) }

    fun visible(s: Setting<*>): Boolean = s.visibleWhen?.invoke(this) ?: true

    /** The person's settings as a file. Device-only and protected settings stay out. */
    fun exportJson(format: String = "wmcalendar-settings", only: Set<String>? = null, name: String? = null): JsonObject = buildJsonObject {
        put("format", format)
        put("version", 1)
        name?.let { put("name", it) }
        put("settings", buildJsonObject {
            for (s in registry.all) if (s.portability == Portability.PORTABLE && (only == null || s.key in only)) {
                @Suppress("UNCHECKED_CAST")
                val typed = s as Setting<Any?>
                put(s.key, typed.codec.encode(get(typed)))
            }
        })
    }

    /**
     * Applies a settings file from anyone. Unknown keys, values out of range and every
     * non-portable setting are skipped. Returns how many settings changed.
     */
    fun importJson(text: String, format: String = "wmcalendar-settings", only: Set<String>? = null): Int {
        require(text.length <= 2_000_000) { "That file is too long to be settings." }
        val root = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrElse { throw IllegalArgumentException("That is not a settings file.") }
        require((root["format"] as? JsonPrimitive)?.contentOrNull == format) { "That is not a settings file." }
        val incoming = root["settings"]?.jsonObject ?: return 0
        var changed = 0
        for (s in registry.all) {
            if (s.portability != Portability.PORTABLE || (only != null && s.key !in only)) continue
            val raw = incoming[s.key] ?: continue
            @Suppress("UNCHECKED_CAST")
            val typed = s as Setting<Any?>
            val parsed = typed.codec.parse(raw) ?: continue
            if (parsed != get(typed)) {
                set(typed, parsed)
                changed++
            }
        }
        return changed
    }
}
