package com.wasimaster.wmcalendar.engine.ics

/**
 * RFC 5545's lowest layer: folded lines, properties with parameters, and nested components.
 * Kept free of meaning, so whatever the layer above does not understand passes through as
 * it was read.
 */
data class Prop(val name: String, val params: List<Pair<String, String>>, val value: String) {
    fun param(key: String): String? = params.firstOrNull { it.first.equals(key, ignoreCase = true) }?.second

    /** The line as it would be written, unfolded. */
    fun line(): String = buildString {
        append(name)
        for ((k, v) in params) {
            append(';').append(k).append('=')
            append(if (v.any { it == ':' || it == ';' || it == ',' }) "\"$v\"" else v)
        }
        append(':').append(value)
    }

    companion object {
        /** Reads one unfolded line; null for a line that is not a property. */
        fun parse(line: String): Prop? {
            var i = 0
            val n = line.length
            while (i < n && line[i] != ';' && line[i] != ':') i++
            if (i == 0 || i >= n) return null
            val name = line.substring(0, i).uppercase()
            val params = ArrayList<Pair<String, String>>()
            while (i < n && line[i] == ';') {
                i++
                val k0 = i
                while (i < n && line[i] != '=' && line[i] != ':' && line[i] != ';') i++
                val key = line.substring(k0, i).uppercase()
                if (i < n && line[i] == '=') {
                    i++
                    val v = StringBuilder()
                    // A parameter value may be a list, each part quoted or not.
                    while (i < n) {
                        if (line[i] == '"') {
                            val close = line.indexOf('"', i + 1).let { if (it < 0) n else it }
                            v.append(line, i + 1, close)
                            i = (close + 1).coerceAtMost(n)
                        } else {
                            val s = i
                            while (i < n && line[i] != ',' && line[i] != ';' && line[i] != ':') i++
                            v.append(line, s, i)
                        }
                        if (i < n && line[i] == ',') {
                            v.append(','); i++
                        } else break
                    }
                    params += key to v.toString()
                } else if (key.isNotEmpty()) {
                    params += key to ""
                }
            }
            if (i >= n || line[i] != ':') return null
            return Prop(name, params, line.substring(i + 1))
        }
    }
}

/** One component: VCALENDAR, VEVENT, VALARM, VTIMEZONE and so on. */
class Comp(val name: String) {
    val props = ArrayList<Prop>()
    val children = ArrayList<Comp>()

    fun first(name: String): Prop? = props.firstOrNull { it.name == name }
    fun all(name: String): List<Prop> = props.filter { it.name == name }
    fun value(name: String): String? = first(name)?.value

    /** The component as unfolded lines, BEGIN to END. */
    fun lines(out: MutableList<String> = ArrayList()): MutableList<String> {
        out += "BEGIN:$name"
        props.forEach { out += it.line() }
        children.forEach { it.lines(out) }
        out += "END:$name"
        return out
    }

    fun add(name: String, value: String, vararg params: Pair<String, String>): Comp {
        props += Prop(name, params.toList(), value)
        return this
    }
}

object ContentLines {
    /** Joins folded lines: a line starting with a space or tab continues the one before. */
    fun unfold(text: String): List<String> {
        val out = ArrayList<String>()
        val src = text.removePrefix("﻿")
        var i = 0
        val cur = StringBuilder()
        var has = false
        while (i <= src.length) {
            val end = src.indexOf('\n', i).let { if (it < 0) src.length else it }
            var line = src.substring(i, end)
            if (line.endsWith('\r')) line = line.dropLast(1)
            if (line.isNotEmpty() && (line[0] == ' ' || line[0] == '\t') && has) {
                cur.append(line, 1, line.length)
            } else {
                if (has) out += cur.toString()
                cur.setLength(0)
                cur.append(line)
                has = true
            }
            i = end + 1
        }
        if (has && cur.isNotEmpty()) out += cur.toString()
        return out.filter { it.isNotBlank() }
    }

    /** Reads every top-level component. Lines outside any component and unbalanced ENDs are skipped. */
    fun parse(text: String): List<Comp> {
        val roots = ArrayList<Comp>()
        val stack = ArrayDeque<Comp>()
        for (line in unfold(text)) {
            val p = Prop.parse(line) ?: continue
            when (p.name) {
                "BEGIN" -> {
                    val c = Comp(p.value.trim().uppercase())
                    if (stack.isEmpty()) roots += c else stack.last().children += c
                    stack.addLast(c)
                }
                "END" -> {
                    val name = p.value.trim().uppercase()
                    // Close up to the matching BEGIN; a stray END closes nothing.
                    if (stack.any { it.name == name }) while (stack.isNotEmpty()) if (stack.removeLast().name == name) break
                }
                else -> stack.lastOrNull()?.props?.add(p)
            }
        }
        return roots
    }

    /** Folds at 75 octets, never inside a UTF-8 sequence, and ends every line with CRLF. */
    fun write(lines: List<String>): String = buildString {
        for (line in lines) {
            var octets = 0
            var limit = 75
            var i = 0
            while (i < line.length) {
                val cp = line.codePointAt(i)
                val len = Character.charCount(cp)
                val size = utf8Size(cp)
                if (octets + size > limit) {
                    append("\r\n ")
                    octets = 1
                    limit = 75
                }
                append(line, i, i + len)
                octets += size
                i += len
            }
            append("\r\n")
        }
    }

    private fun utf8Size(cp: Int) = when {
        cp < 0x80 -> 1
        cp < 0x800 -> 2
        cp < 0x10000 -> 3
        else -> 4
    }

    /** TEXT values: backslash, semicolon, comma and newline escaped. */
    fun escape(s: String): String = buildString {
        for (c in s) when (c) {
            '\\' -> append("\\\\")
            ';' -> append("\\;")
            ',' -> append("\\,")
            '\n' -> append("\\n")
            '\r' -> Unit
            else -> append(c)
        }
    }

    fun unescape(s: String): String {
        if ('\\' !in s) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) {
                    'n', 'N' -> out.append('\n')
                    else -> out.append(n)
                }
                i += 2
            } else {
                out.append(c); i++
            }
        }
        return out.toString()
    }

    /** Splits a TEXT list on commas that are not escaped. */
    fun splitText(s: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                cur.append(c).append(s[i + 1]); i += 2; continue
            }
            if (c == ',') {
                out += unescape(cur.toString()); cur.setLength(0)
            } else cur.append(c)
            i++
        }
        out += unescape(cur.toString())
        return out.filter { it.isNotEmpty() }
    }
}
