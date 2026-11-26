package com.wasimaster.wmcalendar.sync

/*
 * The little of OkHttp's HttpUrl and of java.net's URLEncoder and URLDecoder the sources use,
 * in common code: reading a web address, resolving a redirect against it, and form encoding.
 */

/**
 * An http or https address as OkHttp reads one: scheme and host in lower case, the default
 * port left out, "." and ".." taken out of the path, and characters a URL may not hold
 * percent-encoded. [toString] is the address in that form.
 */
internal class WebUrl(
    val scheme: String,
    val userInfo: String?,
    /** The host, in brackets for an IPv6 address. */
    val host: String,
    val port: Int,
    val path: String,
    val query: String?,
    val fragment: String?,
) {
    val isHttps: Boolean get() = scheme == "https"

    /** The path and query as sent in the request line, for a Digest signature. */
    val pathAndQuery: String get() = path + (query?.let { "?$it" } ?: "")

    private val defaultPort: Boolean get() = port == (if (isHttps) 443 else 80)

    /** Whether a connection to this address could be reused for [other]: OkHttp keeps a password only then. */
    fun sameOrigin(other: WebUrl): Boolean = scheme == other.scheme && host == other.host && port == other.port

    override fun toString(): String = buildString {
        append(scheme).append("://")
        userInfo?.let { append(it).append('@') }
        append(host)
        if (!defaultPort) append(':').append(port)
        append(path)
        query?.let { append('?').append(it) }
        fragment?.let { append('#').append(it) }
    }

    companion object {
        /** [input] read as an http or https address; null when it is not one (OkHttp's toHttpUrlOrNull). */
        fun parse(input: String): WebUrl? {
            val s = input.trim { it <= ' ' }
            val colon = s.indexOf(':')
            if (colon <= 0) return null
            val scheme = s.substring(0, colon).lowercase()
            if (scheme != "http" && scheme != "https") return null
            var i = colon + 1
            // OkHttp takes any run of slashes and backslashes here.
            while (i < s.length && (s[i] == '/' || s[i] == '\\')) i++
            var end = i
            while (end < s.length && s[end] != '/' && s[end] != '\\' && s[end] != '?' && s[end] != '#') end++
            var authority = s.substring(i, end)
            val at = authority.lastIndexOf('@')
            val userInfo = if (at >= 0) encode(authority.substring(0, at), USERINFO_BAD).also { authority = authority.substring(at + 1) } else null
            val hostPort = hostAndPort(authority, if (scheme == "https") 443 else 80) ?: return null
            val pathEnd = s.indexOfAny(charArrayOf('?', '#'), end).let { if (it < 0) s.length else it }
            val rawPath = s.substring(end, pathEnd).replace('\\', '/')
            val path = removeDotSegments(encode(rawPath.ifEmpty { "/" }, PATH_BAD))
            var query: String? = null
            var fragment: String? = null
            var p = pathEnd
            if (p < s.length && s[p] == '?') {
                val q = s.indexOf('#', p).let { if (it < 0) s.length else it }
                query = encode(s.substring(p + 1, q), QUERY_BAD)
                p = q
            }
            if (p < s.length && s[p] == '#') fragment = encode(s.substring(p + 1), FRAGMENT_BAD, unicodeAllowed = true)
            return WebUrl(scheme, userInfo, hostPort.first, hostPort.second, path, query, fragment)
        }

        /**
         * [link] (a Location header, say) read against [base], as OkHttp's HttpUrl.resolve does:
         * null when it is not an http or https address.
         */
        fun resolve(base: WebUrl, link: String): WebUrl? {
            val s = link.trim { it <= ' ' }
            if (hasScheme(s)) return parse(s)
            val slashes = s.takeWhile { it == '/' || it == '\\' }.length
            val origin = base.scheme + "://" + (base.userInfo?.let { "$it@" } ?: "") + base.host + (if (base.defaultPort) "" else ":" + base.port)
            val absolute = when {
                slashes >= 2 -> base.scheme + ":" + s
                slashes == 1 -> origin + s
                s.isEmpty() -> origin + base.path + (base.query?.let { "?$it" } ?: "")
                s.startsWith("?") -> origin + base.path + s
                s.startsWith("#") -> origin + base.path + (base.query?.let { "?$it" } ?: "") + s
                else -> origin + base.path.substring(0, base.path.lastIndexOf('/') + 1) + s
            }
            return parse(absolute)
        }

        private fun hasScheme(s: String): Boolean {
            if (s.isEmpty() || !s[0].isAsciiLetter()) return false
            for (c in s) {
                if (c == ':') return true
                if (!(c.isAsciiLetter() || c in '0'..'9' || c == '+' || c == '-' || c == '.')) return false
            }
            return false
        }

        private fun hostAndPort(authority: String, defaultPort: Int): Pair<String, Int>? {
            val host: String
            val portText: String?
            if (authority.startsWith("[")) {
                val close = authority.indexOf(']')
                if (close < 0) return null
                val inner = authority.substring(1, close)
                if (inner.isEmpty() || inner.any { !(it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.') }) return null
                host = "[" + inner.lowercase() + "]"
                val rest = authority.substring(close + 1)
                portText = if (rest.isEmpty()) null else if (rest.startsWith(":")) rest.substring(1) else return null
            } else {
                val c = authority.lastIndexOf(':')
                val name = percentDecode(if (c >= 0) authority.substring(0, c) else authority) ?: return null
                portText = if (c >= 0) authority.substring(c + 1) else null
                if (name.isEmpty() || name.any { !(it.isAsciiLetter() || it in '0'..'9' || it == '-' || it == '.' || it == '_' || it.code >= 0x80) }) return null
                host = name.lowercase()
            }
            val port = if (portText == null) defaultPort else portText.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            return host to port
        }

        private fun percentDecode(s: String): String? {
            if ('%' !in s) return s
            val out = ByteArray(s.length * 3)
            var n = 0
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '%') {
                    if (i + 2 >= s.length) return null
                    val h = hexValue(s[i + 1])
                    val l = hexValue(s[i + 2])
                    if (h < 0 || l < 0) return null
                    out[n++] = (h * 16 + l).toByte()
                    i += 3
                } else {
                    for (b in c.toString().encodeToByteArray()) out[n++] = b
                    i++
                }
            }
            return out.copyOf(n).decodeToString()
        }

        // What OkHttp encodes in each part (its encode sets), besides controls, DEL and, but in a fragment, non-ASCII.
        private const val PATH_BAD = " \"<>^`{}|?#"
        private const val QUERY_BAD = " \"'<>#"
        private const val FRAGMENT_BAD = " \"#<>\\^`{|}"
        private const val USERINFO_BAD = " \"';<=>@[]^`{}|/\\?#"

        /** [s] with each character OkHttp would encode as UTF-8 %XX. A "%" stays as written, escape or not, as OkHttp leaves it in an address it reads. */
        private fun encode(s: String, bad: String, unicodeAllowed: Boolean = false): String {
            fun plain(c: Char) = if (c.code >= 0x80) unicodeAllowed && !c.isSurrogate() else c.code in 0x21..0x7E && c != '%' && c !in bad
            if (s.all { plain(it) }) return s
            val out = StringBuilder(s.length + 16)
            var i = 0
            while (i < s.length) {
                val c = s[i]
                when {
                    c == '%' -> out.append(c)
                    plain(c) -> out.append(c)
                    c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate() -> {
                        if (unicodeAllowed) out.append(c).append(s[i + 1]) else appendEscaped(out, s.substring(i, i + 2))
                        i++
                    }
                    else -> appendEscaped(out, c.toString())
                }
                i++
            }
            return out.toString()
        }

        private fun appendEscaped(out: StringBuilder, s: String) {
            for (b in s.encodeToByteArray()) out.append('%').append(HEX_UPPER[(b.toInt() shr 4) and 0xF]).append(HEX_UPPER[b.toInt() and 0xF])
        }
    }
}

/** RFC 3986's remove_dot_segments, for an absolute path. */
internal fun removeDotSegments(path: String): String {
    if (!path.contains('.')) return path
    val segments = path.split('/')
    val out = ArrayList<String>()
    for ((i, seg) in segments.withIndex()) {
        if (i == 0) continue
        val last = i == segments.lastIndex
        when (seg.lowercase()) {
            ".", "%2e" -> if (last) out += ""
            "..", ".%2e", "%2e.", "%2e%2e" -> {
                if (out.isNotEmpty()) out.removeAt(out.lastIndex)
                if (last) out += ""
            }
            else -> out += seg
        }
    }
    return "/" + out.joinToString("/")
}

internal const val HEX_UPPER = "0123456789ABCDEF"
private const val HEX_LOWER = "0123456789abcdef"

internal fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'

internal fun hexValue(c: Char): Int = when (c) {
    in '0'..'9' -> c - '0'
    in 'a'..'f' -> c - 'a' + 10
    in 'A'..'F' -> c - 'A' + 10
    else -> -1
}

/** Bytes as lower-case hex, two digits each ("%02x"). */
internal fun ByteArray.hex(): String {
    val out = StringBuilder(size * 2)
    for (b in this) out.append(HEX_LOWER[(b.toInt() shr 4) and 0xF]).append(HEX_LOWER[b.toInt() and 0xF])
    return out.toString()
}

/** Bytes read as ISO-8859-1: one char a byte, so indexes into the text are indexes into the bytes. */
internal fun ByteArray.latin1(from: Int = 0, to: Int = size): String {
    val chars = CharArray(to - from)
    for (i in from until to) chars[i - from] = (this[i].toInt() and 0xFF).toChar()
    return chars.concatToString()
}

/** java.net.URLEncoder.encode(s, "UTF-8"): letters, digits and ".-*_" as they are, a space as "+", the rest as %XX of its UTF-8. */
internal fun formEncode(s: String): String {
    val out = StringBuilder(s.length + 16)
    var i = 0
    while (i < s.length) {
        val c = s[i]
        when {
            c.isAsciiLetter() || c in '0'..'9' || c == '.' || c == '-' || c == '*' || c == '_' -> out.append(c)
            c == ' ' -> out.append('+')
            else -> {
                // A whole surrogate pair is one character; a lone half is written as "?", as Java does.
                val unit = if (c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) s.substring(i, i + 2).also { i++ }
                else if (c.isSurrogate()) "?" else c.toString()
                for (b in unit.encodeToByteArray()) out.append('%').append(HEX_UPPER[(b.toInt() shr 4) and 0xF]).append(HEX_UPPER[b.toInt() and 0xF])
            }
        }
        i++
    }
    return out.toString()
}

/**
 * java.net.URLDecoder.decode(s, "UTF-8"): "+" as a space, each run of %XX as UTF-8. Throws
 * IllegalArgumentException for a "%" not followed by two hex digits, as Java does.
 */
internal fun formDecode(s: String): String {
    if ('%' !in s && '+' !in s) return s
    val out = StringBuilder(s.length)
    var i = 0
    while (i < s.length) {
        val c = s[i]
        when (c) {
            '+' -> { out.append(' '); i++ }
            '%' -> {
                val bytes = ArrayList<Byte>()
                while (i < s.length && s[i] == '%') {
                    if (i + 2 >= s.length) throw IllegalArgumentException("URLDecoder: Incomplete trailing escape (%) pattern")
                    // Integer.parseInt(xx, 16), as URLDecoder reads it: a sign may lead ("%+F", "%-0"), and a value below zero is refused.
                    val pair = s.substring(i + 1, i + 3)
                    val v = if (pair[0] == '-' || pair[0] == '+') hexValue(pair[1]).let { d -> if (d < 0) -1 else if (pair[0] == '-') -d else d } else {
                        val h = hexValue(pair[0])
                        val l = hexValue(pair[1])
                        if (h < 0 || l < 0) -1 else h * 16 + l
                    }
                    if (v < 0) throw IllegalArgumentException("URLDecoder: Illegal hex characters in escape (%) pattern")
                    bytes += v.toByte()
                    i += 3
                }
                out.append(bytes.toByteArray().decodeToString())
            }
            else -> { out.append(c); i++ }
        }
    }
    return out.toString()
}

/**
 * Why OkHttp would refuse a header: a name with anything but visible ASCII, a value with
 * anything but tabs and printable ASCII. Null when it may be sent.
 */
internal fun headerProblem(name: String, value: String): String? {
    if (name.isEmpty()) return "name is empty"
    name.forEachIndexed { i, c -> if (c !in '!'..'~') return "Unexpected char 0x${c.code.toString(16)} at $i in header name: $name" }
    value.forEachIndexed { i, c -> if (c != '\t' && c !in ' '..'~') return "Unexpected char 0x${c.code.toString(16)} at $i in $name value" }
    return null
}

/** Bytes gathered in pieces, for the few places Java code used a ByteArrayOutputStream. */
internal class ByteSink(capacity: Int = 256) {
    private var buf = ByteArray(maxOf(capacity, 16))
    var size = 0
        private set

    fun write(bytes: ByteArray, from: Int = 0, length: Int = bytes.size - from) {
        if (size + length > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + length))
        bytes.copyInto(buf, size, from, from + length)
        size += length
    }

    fun toByteArray(): ByteArray = buf.copyOf(size)
}
