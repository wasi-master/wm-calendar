package com.wasimaster.wmcalendar.shared

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * One setting: its key in the store, its default, and how it is written as text. The settings
 * themselves are declared once, in [S] (Settings.kt), with the same names and keys as the phone's,
 * so a settings file moves between the phone, the desktop and the browser.
 */
class Setting<T>(
    val key: String,
    val default: T,
    val codec: TextCodec<T>,
    /** The settings page it shows on ("settings/general"), or null for one kept out of the pages. */
    val page: String? = null,
    val group: String = "",
    val title: String = "",
    val summary: String = "",
    val control: Control = Control.Custom,
    val level: Level = Level.BASIC,
    /** Left out of a settings file: it describes this machine, not the person. */
    val deviceOnly: Boolean = false,
    val visibleWhen: (Prefs.() -> Boolean)? = null,
)

enum class Level { BASIC, STANDARD, ADVANCED }

sealed interface Control {
    data object Toggle : Control
    data class Choice(val options: List<Pair<String, String>>) : Control
    data class Stepper(val values: List<Int>, val format: (Int) -> String) : Control
    data class Slider(val range: ClosedFloatingPointRange<Float>, val steps: Int, val format: (Float) -> String) : Control
    /** Drawn by its own row: a colour, a zone, a list. */
    data object Custom : Control
}

/** A value as the text the key-value store keeps. [decode] returns null for text it cannot read. */
interface TextCodec<T> {
    fun encode(value: T): String
    fun decode(text: String): T?
}

object TextCodecs {
    val bool = object : TextCodec<Boolean> {
        override fun encode(value: Boolean) = value.toString()
        override fun decode(text: String) = text.toBooleanStrictOrNull()
    }

    fun int(range: IntRange = Int.MIN_VALUE..Int.MAX_VALUE) = object : TextCodec<Int> {
        override fun encode(value: Int) = value.coerceIn(range).toString()
        override fun decode(text: String) = text.toIntOrNull()?.coerceIn(range)
    }

    fun long() = object : TextCodec<Long> {
        override fun encode(value: Long) = value.toString()
        override fun decode(text: String) = text.toLongOrNull()
    }

    fun float(range: ClosedFloatingPointRange<Float>) = object : TextCodec<Float> {
        override fun encode(value: Float) = value.coerceIn(range).toString()
        override fun decode(text: String) = text.toFloatOrNull()?.coerceIn(range)
    }

    /** A word from [allowed] (any word when null); anything else reads as the default. */
    fun word(allowed: List<String>? = null) = object : TextCodec<String> {
        override fun encode(value: String) = value
        override fun decode(text: String) = text.takeIf { allowed == null || it in allowed }
    }

    /** A set of words, kept one per line. */
    val words = object : TextCodec<Set<String>> {
        override fun encode(value: Set<String>) = value.joinToString("\n")
        override fun decode(text: String) = text.split('\n').filter { it.isNotEmpty() }.toSet()
    }
}

/**
 * The settings, read as Compose state: a screen that reads `prefs[S.firstDay]` redraws when it
 * changes. Writes go to the host's [KeyValueStore] at once.
 */
class Prefs(private val store: KeyValueStore) {
    private val cache = mutableStateMapOf<String, String?>()

    init {
        store.keys().forEach { cache[it] = store.get(it) }
    }

    operator fun <T> get(s: Setting<T>): T = cache[s.key]?.let { s.codec.decode(it) } ?: s.default

    operator fun <T> set(s: Setting<T>, value: T) {
        val text = if (value == s.default) null else s.codec.encode(value)
        cache[s.key] = text
        store.put(s.key, text)
    }

    fun reset(s: Setting<*>) {
        cache[s.key] = null
        store.put(s.key, null)
    }

    /** The raw text kept for [key], for settings files. */
    fun raw(key: String): String? = cache[key]

    fun putRaw(key: String, text: String?) {
        cache[key] = text
        store.put(key, text)
    }

    /**
     * Re-reads every key, after something outside this object wrote to the store. Only the keys
     * whose text changed are touched, so a screen never sees a setting fall back to its default
     * for a moment while the rest is read.
     */
    fun reload() {
        val fresh = store.keys().associateWith { store.get(it) }
        for (k in cache.keys.toList()) if (k !in fresh) cache.remove(k)
        for ((k, v) in fresh) if (cache[k] != v) cache[k] = v
    }
}

val LocalPrefs = staticCompositionLocalOf<Prefs> { error("No Prefs") }
