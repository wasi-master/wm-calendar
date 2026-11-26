package com.wasimaster.wmcalendar.engine

/**
 * The parts of an address that [CollectionKeys] reads, as java.net.URI read them: the host
 * (null where the authority is not a server name, such as one with an underscore), the port
 * (-1 when none is written), and the path and query as written, escapes and all.
 */
internal class UriParts(val host: String?, val port: Int, val rawPath: String?, val rawQuery: String?)

internal object Uris {
    /** Marks that are never in an address: java.net.URI refused them. */
    private const val ILLEGAL = " \"<>\\^`{|}"

    private const val UNRESERVED_MARKS = "-_.!~*'()"

    /**
     * [s] split as java.net.URI splits it, or null where that threw: a character no address
     * may hold, a broken escape ("%ZZ"), a second '#', a bad scheme.
     */
    fun parse(s: String): UriParts? {
        if (!legal(s)) return null
        val n = s.length
        // A scheme ends at the first ':' before any '/', '?' or '#'.
        var colon = -1
        for (i in 0 until n) {
            val c = s[i]
            if (c == '/' || c == '?' || c == '#') break
            if (c == ':') {
                colon = i
                break
            }
        }
        var p = 0
        if (colon >= 0) {
            if (colon == 0 || !isAlpha(s[0])) return null
            for (i in 1 until colon) if (!isAlpha(s[i]) && !isDigit(s[i]) && s[i] != '+' && s[i] != '-' && s[i] != '.') return null
            p = colon + 1
            // java.net.URI wants something between the scheme and a fragment: "mailto:#x" is refused.
            if (p >= n || s[p] == '#') return null
            // "mailto:a@b.c" and the like: no host, no path.
            if (s[p] != '/') return if (s.indexOf('#', p).let { it < 0 || s.indexOf('#', it + 1) < 0 }) UriParts(null, -1, null, null) else null
        }
        var host: String? = null
        var port = -1
        if (p + 1 < n && s[p] == '/' && s[p + 1] == '/') {
            p += 2
            var q = p
            while (q < n && s[q] != '/' && s[q] != '?' && s[q] != '#') q++
            if (q > p) {
                val authority = s.substring(p, q)
                val found = server(authority)
                // Not a server name: a registry name, which may not hold brackets.
                if (found == null && ('[' in authority || ']' in authority)) return null
                host = found?.first
                port = found?.second ?: -1
            } else if (q >= n) {
                return null
            }
            p = q
        }
        var q = p
        while (q < n && s[q] != '?' && s[q] != '#') q++
        val path = s.substring(p, q)
        // A path may not hold brackets; a query or a fragment may.
        if ('[' in path || ']' in path) return null
        var query: String? = null
        if (q < n && s[q] == '?') {
            var e = q + 1
            while (e < n && s[e] != '#') e++
            query = s.substring(q + 1, e)
            q = e
        }
        if (q < n && s[q] == '#' && s.indexOf('#', q + 1) >= 0) return null
        return UriParts(host, port, path, query)
    }

    /** Every character one an address may hold, and every '%' the start of an escape. */
    private fun legal(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '%' -> {
                    if (i + 2 >= s.length || !isHex(s[i + 1]) || !isHex(s[i + 2])) return false
                    i += 3
                    continue
                }
                c.code < 0x20 || c.code == 0x7F || c in ILLEGAL -> return false
                // Letters beyond ASCII may stand unescaped; spaces and control characters may not.
                c.code >= 0x80 && (c.code <= 0x9F || c.isWhitespace()) -> return false
            }
            i++
        }
        return true
    }

    /** A server authority, [user@]host[:port], as its host and port; null where it is not one. */
    private fun server(a: String): Pair<String, Int>? {
        var p = 0
        val at = a.lastIndexOf('@')
        if (at >= 0) {
            for (i in 0 until at) if (!userInfoChar(a[i])) return null
            p = at + 1
        }
        val hostEnd: Int
        if (p < a.length && a[p] == '[') {
            val close = a.indexOf(']', p)
            if (close < 0) return null
            if (!ipv6(a.substring(p + 1, close))) return null
            hostEnd = close + 1
        } else {
            var e = p
            while (e < a.length && a[e] != ':') e++
            if (!hostname(a.substring(p, e))) return null
            hostEnd = e
        }
        val host = a.substring(p, hostEnd)
        var port = -1
        if (hostEnd < a.length) {
            if (a[hostEnd] != ':') return null
            val digits = a.substring(hostEnd + 1)
            if (!digits.all { isDigit(it) }) return null
            if (digits.isNotEmpty()) port = digits.toIntOrNull() ?: return null
        }
        return host to port
    }

    /** RFC 2396 host names (labels of letters, digits and inner hyphens, the last starting with a letter) and IPv4 addresses. */
    private fun hostname(h: String): Boolean {
        if (h.isEmpty()) return false
        // An IPv4 address, with no dot after it: "10.0.0.1." is a host name, and its last label a number.
        h.split('.').let { q -> if (q.size == 4 && q.all { octet(it) }) return true }
        val labels = h.removeSuffix(".").split('.')
        if (labels.any { it.isEmpty() }) return false
        for (l in labels) {
            if (!l.all { isAlpha(it) || isDigit(it) || it == '-' }) return false
            if (l.first() == '-' || l.last() == '-') return false
        }
        return labels.size == 1 || isAlpha(labels.last().first())
    }

    private fun octet(l: String) = l.isNotEmpty() && l.all { isDigit(it) } && (l.toIntOrNull() ?: 256) <= 255

    /** RFC 2373: eight groups of up to four hex digits, "::" standing for a run of zero groups, an IPv4 address as the last two. */
    private fun ipv6(a: String): Boolean {
        val halves = a.split("::")
        if (halves.size > 2) return false
        var groups = 0
        for ((h, half) in halves.withIndex()) {
            if (half.isEmpty()) continue
            val parts = half.split(':')
            for ((i, g) in parts.withIndex()) {
                val last = h == halves.lastIndex && i == parts.lastIndex
                when {
                    last && '.' in g -> {
                        val q = g.split('.')
                        if (q.size != 4 || !q.all { octet(it) }) return false
                        groups += 2
                    }
                    g.length in 1..4 && g.all { isHex(it) } -> groups++
                    else -> return false
                }
            }
        }
        return if (halves.size == 2) groups <= 7 else groups == 8
    }

    private fun userInfoChar(c: Char) = isAlpha(c) || isDigit(c) || c in UNRESERVED_MARKS || c in ";:&=+$,%" || c.code > 128

    private fun isAlpha(c: Char) = c in 'a'..'z' || c in 'A'..'Z'
    private fun isDigit(c: Char) = c in '0'..'9'
    private fun isHex(c: Char) = isDigit(c) || c in 'a'..'f' || c in 'A'..'F'

    /**
     * URLDecoder.decode(s, "UTF-8"): "+" is a space and each run of %XX escapes is read as
     * UTF-8, a broken sequence as U+FFFD. Throws IllegalArgumentException on a broken escape.
     */
    fun decode(s: String): String {
        if ('%' !in s && '+' !in s) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when (c) {
                '+' -> {
                    out.append(' ')
                    i++
                }
                '%' -> {
                    val bytes = ArrayList<Byte>()
                    while (i + 2 < s.length && s[i] == '%') {
                        val hi = s[i + 1].digitToIntOrNull(16)
                        val lo = s[i + 2].digitToIntOrNull(16)
                        if (hi == null || lo == null) throw IllegalArgumentException("Illegal hex characters in escape (%) pattern")
                        bytes += (hi * 16 + lo).toByte()
                        i += 3
                    }
                    if (i < s.length && s[i] == '%') throw IllegalArgumentException("Incomplete trailing escape (%) pattern")
                    out.append(bytes.toByteArray().decodeToString())
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }
}
