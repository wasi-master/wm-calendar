package com.wasimaster.wmcalendar.sync.dav

/**
 * java.net.URI's reading of an address (RFC 2396, with Java's own allowances) and its
 * resolve, for CalDAV hrefs: which hrefs Java refused decided how they were escaped, so the
 * same ones are refused here. [parse] returns null where `URI(s)` threw.
 */
internal class JavaUri private constructor(
    val scheme: String?,
    /** The scheme-specific part of an opaque URI ("mailto:x" has "x"); null for a hierarchical one. */
    private val opaquePart: String?,
    val rawAuthority: String?,
    /** Null for an opaque URI, as Java's getRawPath. */
    val rawPath: String?,
    val rawQuery: String?,
    val rawFragment: String?,
    private val string: String?,
) {
    val isOpaque: Boolean get() = rawPath == null

    override fun toString(): String = string ?: buildString {
        scheme?.let { append(it).append(':') }
        if (isOpaque) append(opaquePart) else {
            rawAuthority?.let { append("//").append(it) }
            append(rawPath)
            rawQuery?.let { append('?').append(it) }
        }
        rawFragment?.let { append('#').append(it) }
    }

    /** Java's URI.resolve (RFC 2396 5.2, as java.net does it). */
    fun resolve(child: JavaUri): JavaUri {
        if (child.isOpaque || isOpaque) return child
        // 5.2 (2): a lone fragment.
        if (child.scheme == null && child.rawAuthority == null && child.rawPath == "" && child.rawFragment != null && child.rawQuery == null) {
            if (rawFragment != null && child.rawFragment == rawFragment) return this
            return JavaUri(scheme, null, rawAuthority, rawPath, rawQuery, child.rawFragment, null)
        }
        // 5.2 (3): the child is absolute.
        if (child.scheme != null) return child
        val path: String
        val authority: String?
        if (child.rawAuthority == null) {
            authority = rawAuthority
            val cp = child.rawPath!!
            path = if (cp.isNotEmpty() && cp[0] == '/') cp else resolvePath(rawPath!!, cp)
        } else {
            authority = child.rawAuthority
            path = child.rawPath!!
        }
        return JavaUri(scheme, null, authority, path, child.rawQuery, child.rawFragment, null)
    }

    companion object {
        fun parse(s: String): JavaUri? = Parser(s).parse()

        /**
         * As the JDK 8 to 17 and Android do it: with no slash in the base's path (a bare
         * "https://host"), the child is put straight after the authority, slash or not.
         */
        private fun resolvePath(base: String, child: String): String {
            val i = base.lastIndexOf('/')
            val path = if (child.isEmpty()) {
                if (i >= 0) base.substring(0, i + 1) else ""
            } else base.substring(0, i + 1) + child
            return normalize(path)
        }

        /** Java's URI.normalize of a path: "." and "x/.." taken out, runs of slashes made one. */
        internal fun normalize(ps: String): String {
            if (ps.isEmpty()) return ps
            val absolute = ps[0] == '/'
            var p = 0
            while (p < ps.length && ps[p] == '/') p++
            var normal = p <= 1
            val segs = ArrayList<String>()
            val slashAfter = ArrayList<Boolean>()
            while (p < ps.length) {
                val start = p
                while (p < ps.length && ps[p] != '/') p++
                val seg = ps.substring(start, p)
                if (seg == "." || seg == "..") normal = false
                segs += seg
                var slashes = 0
                while (p < ps.length && ps[p] == '/') { p++; slashes++ }
                if (slashes > 1) normal = false
                slashAfter += slashes > 0
            }
            if (normal) return ps
            val gone = BooleanArray(segs.size)
            for (i in segs.indices) {
                when (segs[i]) {
                    "." -> gone[i] = true
                    ".." -> {
                        var j = i - 1
                        while (j >= 0 && gone[j]) j--
                        // A preceding segment other than "..": both go; none, and this ".." stays.
                        if (j >= 0 && segs[j] != "..") { gone[i] = true; gone[j] = true }
                    }
                }
            }
            val out = StringBuilder(ps.length)
            if (absolute) out.append('/')
            else {
                // A relative path whose first segment went, and whose first one left could read as a scheme: "./" before it.
                val f = gone.indexOfFirst { !it }
                if (f > 0 && ':' in segs[f]) out.append("./")
            }
            for (i in segs.indices) {
                if (gone[i]) continue
                out.append(segs[i])
                if (slashAfter[i]) out.append('/')
            }
            return out.toString()
        }

        // Character classes, as java.net.URI names them.
        private const val DIGIT = "0123456789"
        private const val ALPHA = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
        private const val ALPHANUM = ALPHA + DIGIT
        private const val UNRESERVED = "$ALPHANUM-_.!~*'()"
        private const val RESERVED = ";/?:@&=+$,[]"
        private const val URIC = RESERVED + UNRESERVED
        private const val PCHAR = "$UNRESERVED:@&=+$,"
        private const val PATH = "$PCHAR;/"
        private const val USERINFO = "$UNRESERVED;:&=+$,"
        private const val REG_NAME = "$UNRESERVED$,;:@&=+"
        private const val SERVER = "$USERINFO$ALPHANUM-.:@[]"
        private const val SCHEME = "$ALPHA$DIGIT+-."
    }

    private class Parser(val input: String) {
        val n = input.length
        var scheme: String? = null
        var opaque: String? = null
        var authority: String? = null
        var path: String? = null
        var query: String? = null
        var fragment: String? = null

        fun parse(): JavaUri? = runCatching { parseOrThrow() }.getOrNull()

        private fun fail(): Nothing = throw IllegalArgumentException(input)

        private fun parseOrThrow(): JavaUri {
            var p = scanTo(0, n, "/?#", ":")
            if (p >= 0 && at(p, ':')) {
                if (p == 0) fail()
                if (input[0] !in ALPHA) fail()
                for (i in 1 until p) if (input[i] !in SCHEME) fail()
                scheme = input.substring(0, p)
                p++
                if (at(p, '/')) p = hierarchical(p)
                else {
                    val q = scanTo(p, n, "", "#")
                    if (q <= p) fail()
                    check(p, q, URIC)
                    opaque = input.substring(p, q)
                    p = q
                }
            } else p = hierarchical(0)
            if (at(p, '#')) {
                check(p + 1, n, URIC)
                fragment = input.substring(p + 1, n)
                p = n
            }
            if (p < n) fail()
            return JavaUri(scheme, opaque, authority, if (opaque != null) null else path, query, fragment, input)
        }

        private fun hierarchical(start: Int): Int {
            var p = start
            if (at(p, '/') && at(p + 1, '/')) {
                p += 2
                val q = scanTo(p, n, "", "/?#")
                if (q > p) {
                    authority(p, q)
                    p = q
                } else if (q >= n) fail()
                // An empty authority before a path, query or fragment is allowed, as Java allows it.
            }
            var q = scanTo(p, n, "", "?#")
            check(p, q, PATH)
            path = input.substring(p, q)
            p = q
            if (at(p, '?')) {
                p++
                q = scanTo(p, n, "", "#")
                check(p, q, URIC)
                query = input.substring(p, q)
                p = q
            }
            return p
        }

        /** Java takes an authority that reads as a server (user, host, port) or failing that as a registry name. */
        private fun authority(start: Int, end: Int) {
            val serverChars = scanMask(start, end, SERVER) == end
            val regChars = scanMask(start, end, REG_NAME) == end
            if (!serverChars && !regChars) fail()
            if (!regChars) {
                // Only brackets set it apart from a registry name: it must be an IPv6 literal.
                val a = input.substring(start, end).substringAfterLast('@')
                val open = a.indexOf('[')
                val close = a.indexOf(']')
                if (open != 0 || close < 2) fail()
                val inner = a.substring(1, close)
                if (inner.any { !(it in DIGIT || it in "abcdefABCDEF:.") } || ':' !in inner) fail()
                val rest = a.substring(close + 1)
                if (rest.isNotEmpty() && !(rest[0] == ':' && rest.drop(1).all { it in DIGIT })) fail()
            }
            authority = input.substring(start, end)
        }

        private fun at(p: Int, c: Char) = p < n && input[p] == c

        /** Java's scan(start, end, err, stop): the index of the first stop char, the end if none, -1 if an err char comes first. */
        private fun scanTo(start: Int, end: Int, err: String, stop: String): Int {
            var p = start
            while (p < end) {
                val c = input[p]
                if (c in err) return -1
                if (c in stop) break
                p++
            }
            return p
        }

        /** How far the characters allowed by [mask] (or an escape, or a visible non-ASCII one) reach. */
        private fun scanMask(start: Int, end: Int, mask: String): Int {
            var p = start
            while (p < end) {
                val c = input[p]
                if (c.code < 128 && c in mask) { p++; continue }
                if (c == '%') {
                    if (p + 3 <= end && isHex(input[p + 1]) && isHex(input[p + 2])) { p += 3; continue }
                    fail()
                }
                // Java lets through unescaped non-ASCII that is neither a space nor a control character.
                if (c.code > 128 && !c.isJavaSpaceChar() && !c.isISOControl()) { p++; continue }
                break
            }
            return p
        }

        private fun check(start: Int, end: Int, mask: String) {
            if (scanMask(start, end, mask) < end) fail()
        }

        private fun isHex(c: Char) = c in DIGIT || c in 'a'..'f' || c in 'A'..'F'
    }
}

/** Java's Character.isSpaceChar: a space, line or paragraph separator. */
internal fun Char.isJavaSpaceChar(): Boolean = category == CharCategory.SPACE_SEPARATOR || category == CharCategory.LINE_SEPARATOR || category == CharCategory.PARAGRAPH_SEPARATOR
