package com.wasimaster.wmcalendar.sync.dav

import com.wasimaster.wmcalendar.sync.SyncProblem
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory

/** One <response> of a multistatus: a resource, its status, and the properties found. */
data class DavResponse(val href: String, val status: Int, val props: Map<String, Element>) {
    fun text(name: String): String? = props[name]?.textContent?.trim()?.ifEmpty { null }
}

data class Multistatus(val responses: List<DavResponse>, val syncToken: String?)

const val DAV = "DAV:"
const val CALDAV = "urn:ietf:params:xml:ns:caldav"
const val CS = "http://calendarserver.org/ns/"
const val APPLE = "http://apple.com/ns/ical/"

/** WebDAV and CalDAV requests, and their answers read into plain values. */
class Dav(private val http: DavHttp) {
    fun propfind(url: String, depth: Int, props: String): Multistatus = multistatus(
        call("PROPFIND", url, mapOf("Depth" to depth.toString()), """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:" xmlns:c="$CALDAV" xmlns:cs="$CS" xmlns:a="$APPLE"><d:prop>$props</d:prop></d:propfind>"""),
        url,
    )

    fun report(url: String, depth: Int, body: String): Multistatus = multistatus(call("REPORT", url, mapOf("Depth" to depth.toString()), body), url)

    /** PUT of one calendar resource; returns the new ETag if the server gave one. Null body status means "precondition failed". */
    fun put(url: String, ics: String, ifMatch: String?, create: Boolean): PutResult {
        val headers = buildMap {
            if (create) put("If-None-Match", "*")
            ifMatch?.let { put("If-Match", it) }
        }
        val r = http.request("PUT", url, headers, ics.toByteArray(), "text/calendar; charset=utf-8")
        return when (r.code) {
            in 200..299 -> PutResult.Ok(r.header("ETag"))
            412 -> PutResult.Conflict
            else -> throw problem(r.code, url)
        }
    }

    sealed interface PutResult {
        data class Ok(val etag: String?) : PutResult
        data object Conflict : PutResult
    }

    fun delete(url: String, ifMatch: String?): Boolean {
        val r = http.request("DELETE", url, ifMatch?.let { mapOf("If-Match" to it) } ?: emptyMap(), null, null)
        return when (r.code) {
            in 200..299, 404, 410 -> true
            412 -> false
            else -> throw problem(r.code, url)
        }
    }

    fun get(url: String): Pair<String, String?> {
        val r = http.request("GET", url, emptyMap(), null, null)
        if (r.code !in 200..299) throw problem(r.code, url)
        return String(r.body ?: ByteArray(0)) to r.header("ETag")
    }

    private fun call(method: String, url: String, headers: Map<String, String>, xml: String): ByteArray {
        val r = http.request(method, url, headers, xml.toByteArray(), "application/xml; charset=utf-8")
        if (r.code != 207 && r.code !in 200..299) throw problem(r.code, url)
        return r.body ?: ByteArray(0)
    }

    private fun problem(code: Int, url: String) = when (code) {
        401 -> SyncProblem("The server did not accept the user name or password", SyncProblem.Kind.AUTH)
        403 -> SyncProblem("The server refused this ($code)", SyncProblem.Kind.AUTH)
        404, 410 -> SyncProblem("Nothing at $url ($code)", SyncProblem.Kind.NOT_FOUND)
        507 -> SyncProblem("The server is out of space", SyncProblem.Kind.SERVER)
        else -> SyncProblem("The server answered $code", SyncProblem.Kind.SERVER)
    }

    private fun multistatus(bytes: ByteArray, base: String): Multistatus {
        if (bytes.isEmpty()) return Multistatus(emptyList(), null)
        val f = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            // A server's XML may not pull in other files or entities.
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            isExpandEntityReferences = false
        }
        val doc = f.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        val out = ArrayList<DavResponse>()
        val list = doc.getElementsByTagNameNS(DAV, "response")
        for (i in 0 until list.length) {
            val r = list.item(i) as Element
            val href = child(r, DAV, "href")?.textContent?.trim() ?: continue
            val props = HashMap<String, Element>()
            var status = 200
            child(r, DAV, "status")?.textContent?.let { status = statusOf(it) }
            for (ps in children(r, DAV, "propstat")) {
                val st = child(ps, DAV, "status")?.textContent?.let(::statusOf) ?: 200
                if (st !in 200..299) continue
                val prop = child(ps, DAV, "prop") ?: continue
                var n = prop.firstChild
                while (n != null) {
                    if (n is Element) props[(n.namespaceURI ?: "") + n.localName] = n
                    n = n.nextSibling
                }
            }
            out += DavResponse(resolve(base, href), status, props)
        }
        val token = doc.getElementsByTagNameNS(DAV, "sync-token").let { if (it.length > 0) it.item(it.length - 1).textContent.trim() else null }
        return Multistatus(out, token)
    }

    private fun statusOf(s: String) = Regex("""HTTP/\S+\s+(\d{3})""").find(s)?.groupValues?.get(1)?.toIntOrNull() ?: 200

    companion object {
        fun child(e: Element, ns: String, name: String): Element? = children(e, ns, name).firstOrNull()

        fun children(e: Element, ns: String, name: String): List<Element> {
            val out = ArrayList<Element>()
            var n = e.firstChild
            while (n != null) {
                if (n is Element && n.namespaceURI == ns && n.localName == name) out += n
                n = n.nextSibling
            }
            return out
        }

        fun resolve(base: String, href: String): String = runCatching { URI(base).resolve(href.replace(" ", "%20")).toString() }.getOrDefault(href)

        fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    }
}
