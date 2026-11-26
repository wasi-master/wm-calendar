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
        for ((k, v0) in params) {
            append(';').append(k).append('=')
            // A parameter value cannot hold a quote or a line break: RFC 6868 writes them as ^' and ^n.
            val v = if (v0.any { it == '"' || it == '\n' || it == '\r' || it == '^' }) {
                v0.replace("\r\n", "\n").replace("^", "^^").replace("\"", "^'").replace("\n", "^n").replace("\r", "^n")
            } else v0
            // MEMBER and DELEGATED-TO/FROM are lists: each address quoted on its own, or the list reads as one address.
            if (k in LIST_PARAMS) v.split(',').joinToString(",") { quoted(it) }.let(::append) else append(quoted(v))
        }
        append(':').append(value)
    }

    private fun quoted(v: String) = if (v.any { it == ':' || it == ';' || it == ',' }) "\"$v\"" else v

    companion object {
        /** Parameters whose value is a list of addresses. */
        private val LIST_PARAMS = setOf("MEMBER", "DELEGATED-TO", "DELEGATED-FROM")

        /** Reads one unfolded line; null for a line that is not a property. */
        fun parse(line: String): Prop? {
            var i = 0
            val n = line.length
            while (i < n && line[i] != ';' && line[i] != ':') i++
            // A name starting with a space (a fold after a blank line) would be written as a fold.
            if (i == 0 || i >= n || line[0] == ' ' || line[0] == '\t') return null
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
                            v.appendRange(line, i + 1, close)
                            i = (close + 1).coerceAtMost(n)
                        } else {
                            val s = i
                            while (i < n && line[i] != ',' && line[i] != ';' && line[i] != ':') i++
                            v.appendRange(line, s, i)
                        }
                        if (i < n && line[i] == ',') {
                            v.append(','); i++
                        } else break
                    }
                    params += key to caret(v.toString())
                } else if (key.isNotEmpty()) {
                    params += key to ""
                }
            }
            if (i >= n || line[i] != ':') return null
            return Prop(name, params, line.substring(i + 1))
        }

        /** [params] as [line] writes them, without the name: `K=V;K2="V;2"`. */
        fun paramsText(params: List<Pair<String, String>>): String = Prop("X", params, "").line().removePrefix("X;").removeSuffix(":")

        /** Reads [paramsText] back, and the older form with nothing quoted (`SENT-BY=mailto:a@b.c`). */
        fun parseParams(text: String): List<Pair<String, String>> {
            val out = ArrayList<Pair<String, String>>()
            val cur = StringBuilder()
            var quoted = false
            fun flush() {
                val kv = cur.toString()
                cur.clear()
                if (kv.isNotEmpty()) out += kv.substringBefore('=') to caret(kv.substringAfter('=', "").filter { it != '"' })
            }
            for (c in text) {
                if (c == '"') quoted = !quoted
                if (c == ';' && !quoted) flush() else cur.append(c)
            }
            flush()
            return out
        }

        /** RFC 6868: ^n is a line break, ^' a quote, ^^ a caret; any other caret stays. */
        private fun caret(s: String): String {
            if ('^' !in s) return s
            val out = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                val next = if (s[i] == '^' && i + 1 < s.length) s[i + 1] else null
                when (next) {
                    'n' -> out.append('\n')
                    '\'' -> out.append('"')
                    '^' -> out.append('^')
                    else -> {
                        out.append(s[i]); i++; continue
                    }
                }
                i += 2
            }
            return out.toString()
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

    /** The component as unfolded lines, BEGIN to END. Walked without recursion: a file may nest thousands deep. */
    fun lines(out: MutableList<String> = ArrayList()): MutableList<String> {
        // Each entry is a component and how many of its children are written so far.
        val stack = ArrayDeque<Pair<Comp, Int>>()
        out += "BEGIN:$name"
        props.forEach { out += it.line() }
        stack.addLast(this to 0)
        while (stack.isNotEmpty()) {
            val (c, next) = stack.removeLast()
            if (next < c.children.size) {
                stack.addLast(c to next + 1)
                val child = c.children[next]
                out += "BEGIN:${child.name}"
                child.props.forEach { out += it.line() }
                stack.addLast(child to 0)
            } else {
                out += "END:${c.name}"
            }
        }
        return out
    }

    fun add(name: String, value: String, vararg params: Pair<String, String>): Comp {
        props += Prop(name, params.toList(), value)
        return this
    }
}

object ContentLines {
    /** The components a VCALENDAR holds directly. */
    private val CALENDAR_PARTS = setOf("VEVENT", "VTODO", "VJOURNAL", "VFREEBUSY", "VTIMEZONE")

    /**
     * Joins folded lines: a line starting with a space or tab continues the one before. Lines
     * may end in CRLF, LF or a lone CR (old Mac files).
     */
    fun unfold(text: String): List<String> {
        val out = ArrayList<String>()
        val src = text.removePrefix("﻿")
        var i = 0
        val cur = StringBuilder()
        var has = false
        while (i <= src.length) {
            var end = i
            while (end < src.length && src[end] != '\n' && src[end] != '\r') end++
            val line = src.substring(i, end)
            if (end + 1 < src.length && src[end] == '\r' && src[end + 1] == '\n') end++
            if (line.isNotEmpty() && (line[0] == ' ' || line[0] == '\t') && has) {
                cur.appendRange(line, 1, line.length)
            } else {
                if (has) out += cur.toString()
                cur.clear()
                cur.append(line)
                has = true
            }
            i = end + 1
        }
        if (has && cur.isNotEmpty()) out += cur.toString()
        return out.filter { it.isNotBlank() }
    }

    /**
     * Joins folded lines in the raw bytes, before they are read as text. A writer that folds at
     * 75 octets without care splits a UTF-8 character across the fold, and reading the bytes
     * first would turn each half into a replacement character. For UTF-8 and other encodings
     * that write CR, LF, space and tab as single bytes (not UTF-16). A fold after an empty
     * line is left alone, as [unfold] leaves it.
     */
    fun unfoldBytes(bytes: ByteArray): ByteArray {
        // Never longer than what it is made from: folds are only taken out.
        val out = ByteArray(bytes.size)
        var size = 0
        val cr = '\r'.code.toByte()
        val lf = '\n'.code.toByte()
        var i = 0
        while (i < bytes.size) {
            val b = bytes[i]
            val eol = if (b == cr && i + 1 < bytes.size && bytes[i + 1] == lf) 2 else if (b == cr || b == lf) 1 else 0
            val afterLine = i > 0 && bytes[i - 1] != cr && bytes[i - 1] != lf
            val next = if (eol > 0 && i + eol < bytes.size) bytes[i + eol] else null
            if (afterLine && (next == ' '.code.toByte() || next == '\t'.code.toByte())) {
                i += eol + 1
                continue
            }
            out[size++] = b
            i++
        }
        return out.copyOf(size)
    }

    /** Reads every top-level component. Lines outside any component and unbalanced ENDs are skipped. */
    fun parse(text: String): List<Comp> {
        val roots = ArrayList<Comp>()
        val stack = ArrayDeque<Comp>()
        // How many of each name are open, so a stray END is found without walking a deep stack.
        val open = HashMap<String, Int>()
        fun pop() = stack.removeLast().also { c -> open[c.name] = open.getValue(c.name) - 1 }
        for (line in unfold(text)) {
            val p = Prop.parse(line) ?: continue
            when (p.name) {
                "BEGIN" -> {
                    val c = Comp(p.value.trim().uppercase())
                    // These never sit inside one another: one opening here means the last lost its END.
                    if (c.name == "VCALENDAR") {
                        stack.clear(); open.clear()
                    } else if (c.name in CALENDAR_PARTS) while (stack.isNotEmpty() && stack.last().name != "VCALENDAR") pop()
                    if (stack.isEmpty()) roots += c else stack.last().children += c
                    stack.addLast(c)
                    open[c.name] = (open[c.name] ?: 0) + 1
                }
                "END" -> {
                    val name = p.value.trim().uppercase()
                    // Close up to the matching BEGIN; a stray END closes nothing.
                    if ((open[name] ?: 0) > 0) while (stack.isNotEmpty()) if (pop().name == name) break
                }
                else -> stack.lastOrNull()?.props?.add(p)
            }
        }
        return roots
    }

    /**
     * Folds at 75 octets, never inside a UTF-8 sequence, and ends every line with CRLF. A raw
     * line break inside a line (a URL or UID typed with one) is dropped: it would start a new line.
     */
    fun write(lines: List<String>): String = buildString {
        for (line0 in lines) {
            val line = if ('\n' in line0 || '\r' in line0) line0.filter { it != '\n' && it != '\r' } else line0
            var octets = 0
            var limit = 75
            var i = 0
            while (i < line.length) {
                // A character outside the BMP is a surrogate pair; a lone surrogate counts on its own.
                val c = line[i]
                val len = if (c.isHighSurrogate() && i + 1 < line.length && line[i + 1].isLowSurrogate()) 2 else 1
                val cp = if (len == 2) ((c.code - 0xD800) shl 10) + (line[i + 1].code - 0xDC00) + 0x10000 else c.code
                val size = utf8Size(cp)
                if (octets + size > limit) {
                    append("\r\n ")
                    octets = 1
                    limit = 75
                }
                appendRange(line, i, i + len)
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
    fun escape(s0: String): String = buildString {
        // CRLF and a lone CR are line breaks too.
        val s = if ('\r' in s0) s0.replace("\r\n", "\n").replace('\r', '\n') else s0
        for (c in s) when (c) {
            '\\' -> append("\\\\")
            ';' -> append("\\;")
            ',' -> append("\\,")
            '\n' -> append("\\n")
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
                out += unescape(cur.toString()); cur.clear()
            } else cur.append(c)
            i++
        }
        out += unescape(cur.toString())
        return out.filter { it.isNotEmpty() }
    }
}
