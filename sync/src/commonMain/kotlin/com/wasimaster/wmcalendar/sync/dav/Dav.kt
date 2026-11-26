package com.wasimaster.wmcalendar.sync.dav

import com.wasimaster.wmcalendar.sync.ByteSink
import com.wasimaster.wmcalendar.sync.HEX_UPPER
import com.wasimaster.wmcalendar.sync.SyncProblem
import com.wasimaster.wmcalendar.sync.latin1

/** One <response> of a multistatus: a resource, its status, and the properties found. */
data class DavResponse(val href: String, val status: Int, val props: Map<String, XmlElement>) {
    fun text(name: String): String? = props[name]?.textContent?.trim()?.ifEmpty { null }
}

data class Multistatus(val responses: List<DavResponse>, val syncToken: String?)

const val DAV = "DAV:"
const val CALDAV = "urn:ietf:params:xml:ns:caldav"
const val CS = "http://calendarserver.org/ns/"
const val APPLE = "http://apple.com/ns/ical/"

/** WebDAV and CalDAV requests, and their answers read into plain values. */
class Dav(private val http: DavHttp) {
    suspend fun propfind(url: String, depth: Int, props: String): Multistatus = multistatus(
        call("PROPFIND", url, mapOf("Depth" to depth.toString()), """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:" xmlns:c="$CALDAV" xmlns:cs="$CS" xmlns:a="$APPLE"><d:prop>$props</d:prop></d:propfind>"""),
        url,
    )

    suspend fun report(url: String, depth: Int, body: String): Multistatus = multistatus(call("REPORT", url, mapOf("Depth" to depth.toString()), body), url)

    /** PUT of one calendar resource; returns the new ETag if the server gave one. Null body status means "precondition failed". */
    suspend fun put(url: String, ics: String, ifMatch: String?, create: Boolean): PutResult {
        val headers = buildMap {
            if (create) put("If-None-Match", "*")
            strong(ifMatch)?.let { put("If-Match", it) }
        }
        val r = http.request("PUT", url, headers, ics.encodeToByteArray(), "text/calendar; charset=utf-8")
        return when (r.code) {
            in 200..299 -> PutResult.Ok(r.header("ETag"))
            412 -> PutResult.Conflict
            else -> throw problem(r, url)
        }
    }

    sealed interface PutResult {
        data class Ok(val etag: String?) : PutResult
        data object Conflict : PutResult
    }

    suspend fun delete(url: String, ifMatch: String?): Boolean {
        val r = http.request("DELETE", url, strong(ifMatch)?.let { mapOf("If-Match" to it) } ?: emptyMap(), null, null)
        return when (r.code) {
            in 200..299, 404, 410 -> true
            412 -> false
            else -> throw problem(r, url)
        }
    }

    suspend fun get(url: String): Pair<String, String?> {
        val r = http.request("GET", url, emptyMap(), null, null)
        if (r.code !in 200..299) throw problem(r, url)
        return (r.body ?: ByteArray(0)).decodeToString() to r.header("ETag")
    }

    /** A weak ETag (W/"..") never matches If-Match (RFC 9110 13.1.1), so the write goes without one rather than failing every time. */
    private fun strong(etag: String?) = etag?.takeUnless { it.startsWith("W/") }

    private suspend fun call(method: String, url: String, headers: Map<String, String>, xml: String): ByteArray {
        val r = http.request(method, url, headers, xml.encodeToByteArray(), "application/xml; charset=utf-8")
        if (r.code != 207 && r.code !in 200..299) throw problem(r, url)
        return r.body ?: ByteArray(0)
    }

    private fun problem(r: com.wasimaster.wmcalendar.sync.HttpResponse, url: String) = when (val code = r.code) {
        401 -> SyncProblem("The server did not accept the user name or password", SyncProblem.Kind.AUTH, code = code)
        403 -> SyncProblem("The server refused this ($code)", SyncProblem.Kind.AUTH, code = code)
        404, 410 -> SyncProblem("Nothing at $url ($code)", SyncProblem.Kind.NOT_FOUND, code = code)
        507 -> SyncProblem("The server is out of space", SyncProblem.Kind.SERVER, code = code)
        else -> SyncProblem("The server answered $code", SyncProblem.Kind.SERVER, com.wasimaster.wmcalendar.sync.IcsSubscriptions.retryAfterOf(r), code)
    }

    private fun multistatus(bytes: ByteArray, base: String): Multistatus {
        if (bytes.isEmpty()) return Multistatus(emptyList(), null)
        // Read as the DOM parser was set to read it: a server's XML may not pull in other files or entities, nor have a DOCTYPE.
        val root = try {
            Xml.parse(unfoldCalendarData(bytes))
        } catch (e: XmlException) {
            throw SyncProblem("The server's answer could not be read", SyncProblem.Kind.SERVER)
        }
        val out = ArrayList<DavResponse>()
        val list = (if (root.namespaceURI == DAV && root.localName == "response") listOf(root) else emptyList()) + root.getElementsByTagNameNS(DAV, "response")
        for (r in list) {
            val href = child(r, DAV, "href")?.textContent?.trim() ?: continue
            val props = HashMap<String, XmlElement>()
            var status = 200
            child(r, DAV, "status")?.textContent?.let { status = statusOf(it) }
            for (ps in children(r, DAV, "propstat")) {
                val st = child(ps, DAV, "status")?.textContent?.let(::statusOf) ?: 200
                if (st !in 200..299) continue
                val prop = child(ps, DAV, "prop") ?: continue
                for (n in prop.children) props[(n.namespaceURI ?: "") + n.localName] = n
            }
            out += DavResponse(resolve(base, href), status, props)
        }
        // The collection's token is the multistatus' own child, not a member's (empty) property of that name.
        val token = child(root, DAV, "sync-token")?.textContent?.trim()?.ifEmpty { null }
        return Multistatus(out, token)
    }

    private fun statusOf(s: String) = Regex("""HTTP/\S+\s+(\d{3})""").find(s)?.groupValues?.get(1)?.toIntOrNull() ?: 200

    companion object {
        fun child(e: XmlElement, ns: String, name: String): XmlElement? = children(e, ns, name).firstOrNull()

        fun children(e: XmlElement, ns: String, name: String): List<XmlElement> = e.children.filter { it.namespaceURI == ns && it.localName == name }

        fun resolve(base: String, href: String): String {
            val h = href.replace(" ", "%20")
            // A server may leave characters in an href that a URI may not hold ("|", "[", a lone "%"): those are escaped, not given up on.
            val b = JavaUri.parse(base) ?: return href
            fun against(s: String) = JavaUri.parse(s)?.let { b.resolve(it).toString() }
            return against(h)
                ?: against(quote(h))
                // A colon before the first slash would read as a scheme.
                ?: against(quote(h).replace(":", "%3A"))
                ?: href
        }

        private fun quote(s: String) = buildString {
            var fragment = false
            var i = 0
            while (i < s.length) {
                val c = s[i]
                // A whole surrogate pair is one code point; a lone half is one of its own.
                val pair = c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()
                val cp = if (pair) 0x10000 + ((c.code - 0xD800) shl 10) + (s[i + 1].code - 0xDC00) else c.code
                when {
                    c == '%' && i + 2 < s.length && s[i + 1].isHex() && s[i + 2].isHex() -> append(c)
                    c == '#' && !fragment -> { fragment = true; append(c) }
                    cp < 128 && (c.isLetterOrDigit() || c in "-._~!$&'()*+,;=:@/?") -> append(c)
                    pair -> append(c).append(s[i + 1])
                    cp >= 128 && !c.isSurrogate() && !c.isISOControl() && !c.isJavaSpaceChar() -> append(c)
                    // As Java writes it in UTF-8: a lone half of a pair as "?".
                    c.isSurrogate() -> append("%3F")
                    else -> c.toString().encodeToByteArray().forEach { append('%').append(HEX_UPPER[(it.toInt() shr 4) and 0xF]).append(HEX_UPPER[it.toInt() and 0xF]) }
                }
                i += if (pair) 2 else 1
            }
        }

        private fun Char.isHex() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

        fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

        private val CALENDAR_DATA = Regex("""<([A-Za-z0-9_.-]+:)?calendar-data(\s[^>]*)?(?<!/)>""")

        /**
         * The calendar text in each calendar-data element unfolded in its bytes, before the XML
         * is read: a server that folds a line inside a multibyte character (as RFC 5545 allows)
         * would otherwise make the XML unreadable, or the character two U+FFFD.
         */
        internal fun unfoldCalendarData(bytes: ByteArray): ByteArray {
            // ISO-8859-1 maps every byte to one char, so indexes into the text are indexes into the bytes.
            val text = bytes.latin1()
            val out = ByteSink(bytes.size)
            var at = 0
            for (m in CALENDAR_DATA.findAll(text)) {
                if (m.range.first < at) continue
                val start = m.range.last + 1
                val end = text.indexOf("</" + m.groupValues[1] + "calendar-data", start).takeIf { it >= 0 } ?: break
                out.write(bytes, at, start - at)
                out.write(com.wasimaster.wmcalendar.engine.ics.ContentLines.unfoldBytes(bytes.copyOfRange(start, end)))
                at = end
            }
            if (at == 0) return bytes
            out.write(bytes, at, bytes.size - at)
            return out.toByteArray()
        }
    }
}
