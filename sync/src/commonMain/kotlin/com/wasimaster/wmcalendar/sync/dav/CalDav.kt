package com.wasimaster.wmcalendar.sync.dav

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.Account
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import com.wasimaster.wmcalendar.sync.IcsSubscriptions
import com.wasimaster.wmcalendar.sync.SyncProblem
import kotlinx.datetime.TimeZone

/** A calendar collection on a CalDAV server. */
data class DavCalendar(
    val url: String, val name: String, val color: Int?, val events: Boolean, val tasks: Boolean,
    val writable: Boolean, val ctag: String?, val syncToken: String?,
)

/** Known servers, so most people type only their address and password. */
enum class DavPreset(val label: String, val url: String) {
    NEXTCLOUD("Nextcloud", ""),
    ICLOUD("iCloud", "https://caldav.icloud.com"),
    FASTMAIL("Fastmail", "https://caldav.fastmail.com/dav/"),
    MAILBOX("mailbox.org", "https://dav.mailbox.org/"),
    POSTEO("Posteo", "https://posteo.de:8443/"),
    YAHOO("Yahoo", "https://caldav.calendar.yahoo.com/"),
    ZOHO("Zoho", "https://calendar.zoho.com/"),
    GMX("GMX", "https://caldav.gmx.net/"),
    WEBDE("WEB.DE", "https://caldav.web.de/"),
    OTHER("", ""),
}

/** RFC 6764 and RFC 4791 discovery: from an address and an account to the list of calendars. */
object CalDavDiscovery {
    private const val LIST_PROPS = "<d:resourcetype/><d:displayname/><a:calendar-color/><c:supported-calendar-component-set/><cs:getctag/><d:sync-token/><d:current-user-privilege-set/>"

    data class Found(val home: String, val principal: String?, val calendars: List<DavCalendar>)

    fun normalise(input: String): String {
        var s = input.trim()
        if (!s.contains("://")) s = "https://$s"
        return s
    }

    suspend fun discover(dav: Dav, input: String): Found {
        val start = normalise(input)
        val host = JavaUri.parse(start)?.takeIf { it.rawAuthority != null }?.let { "${it.scheme}://${it.rawAuthority}" }
            ?: throw SyncProblem("This is not a server address", SyncProblem.Kind.NOT_FOUND)
        val candidates = linkedSetOf(start, "$host/.well-known/caldav", "$host/remote.php/dav/", "$host/dav.php/", "$host/")
        var lastError: Exception? = null
        for (c in candidates) {
            try {
                val principal = principalOf(dav, c)
                val home = principal?.let { homeOf(dav, it) } ?: c
                val cals = list(dav, home)
                if (cals.isNotEmpty() || principal != null) return Found(home, principal, cals)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: SyncProblem) {
                if (e.kind == SyncProblem.Kind.AUTH) throw e
                lastError = e
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw SyncProblem(lastError?.message?.let { "No calendars found: $it" } ?: "No calendars found at this address", SyncProblem.Kind.NOT_FOUND)
    }

    private suspend fun principalOf(dav: Dav, url: String): String? {
        val r = dav.propfind(url, 0, "<d:current-user-principal/>")
        return r.responses.firstNotNullOfOrNull { resp -> resp.props[DAV + "current-user-principal"]?.let { Dav.child(it, DAV, "href")?.textContent?.trim() }?.let { Dav.resolve(resp.href, it) } }
    }

    private suspend fun homeOf(dav: Dav, principal: String): String? {
        val r = dav.propfind(principal, 0, "<c:calendar-home-set/>")
        return r.responses.firstNotNullOfOrNull { resp -> resp.props[CALDAV + "calendar-home-set"]?.let { Dav.child(it, DAV, "href")?.textContent?.trim() }?.let { Dav.resolve(resp.href, it) } }
    }

    suspend fun list(dav: Dav, home: String): List<DavCalendar> = dav.propfind(home, 1, LIST_PROPS).responses.mapNotNull { r ->
        val type = r.props[DAV + "resourcetype"] ?: return@mapNotNull null
        if (Dav.child(type, CALDAV, "calendar") == null) return@mapNotNull null
        // An attribute not there reads as "", as in a DOM.
        val comps = r.props[CALDAV + "supported-calendar-component-set"]?.let { Dav.children(it, CALDAV, "comp").map { c -> c.getAttribute("name") } }
        val privs = r.props[DAV + "current-user-privilege-set"]?.getElementsByTagNameNS(DAV, "*")?.map { it.localName }
        DavCalendar(
            url = r.href.let { if (it.endsWith("/")) it else "$it/" },
            name = r.text(DAV + "displayname") ?: r.href.trimEnd('/').substringAfterLast('/'),
            color = r.text(APPLE + "calendar-color")?.let { runCatching { IcsCodec.parseColor(it) }.getOrNull() },
            events = comps == null || "VEVENT" in comps,
            tasks = comps != null && "VTODO" in comps,
            writable = privs == null || privs.any { it == "write" || it == "write-content" || it == "all" },
            ctag = r.text(CS + "getctag"),
            syncToken = r.text(DAV + "sync-token"),
        )
    }
}

/**
 * Two-way sync of one CalDAV account: what changed here goes up first (each event one
 * resource, written only if the server's copy is still the one last seen), then what changed
 * on the server comes down, by sync token where the server has them and by ETags where not.
 */
class CalDavSync(private val store: CalendarStore, private val dav: Dav, private val zone: TimeZone) {
    data class Outcome(val pushed: Int, val added: Int, val updated: Int, val removed: Int, val conflicts: Int)

    suspend fun sync(account: Account): Outcome {
        val colls = store.collections.value.filter { it.accountId == account.id && it.source == SourceKind.CALDAV }
        // Where this sync began: what is changed here after it, while the pull runs, is left for the next push rather than written over.
        val mark = store.lastJournalId()
        val (pushed, conflicts) = push(account, colls.map { it.id }.toSet())
        var a = 0; var u = 0; var r = 0
        for (c in colls) {
            if (!c.syncEnabled) continue
            val url = c.remoteId ?: continue
            val res = pull(account.id, c.id, url, mark)
            a += res.added; u += res.updated; r += res.removed
        }
        return Outcome(pushed, a, u, r, conflicts)
    }

    private suspend fun pull(accountId: Long, collectionId: Long, url: String, mark: Long): com.wasimaster.wmcalendar.engine.ics.ImportResult {
        val tokKey = "tok:$collectionId"
        val extra = store.accountStore.extra(accountId)
        // Masters by address: an occurrence changed here carries its series' address (and an old ETag) copied with its fields.
        val known = store.exportSeries(listOf(collectionId)).mapNotNull { s -> s.master.extra[HREF]?.let { it to s.master.id } }.toMap()
        var changed: List<String>
        var deleted: List<String>
        var newToken: String? = null
        val token = extra[tokKey]
        suspend fun since(t: String) = runCatching {
            dav.report(url, 1, """<?xml version="1.0" encoding="utf-8"?><d:sync-collection xmlns:d="DAV:"><d:sync-token>${Dav.escape(t)}</d:sync-token><d:sync-level>1</d:sync-level><d:prop><d:getetag/></d:prop></d:sync-collection>""")
        }.getOrNull()
        // A server may send only part of the changes, marking the collection 507 (RFC 6578 3.6): asked again from the token it gave until all came.
        var viaToken = token?.let { since(it) }
        val states = LinkedHashMap<String, Boolean>()
        var rounds = 0
        while (viaToken != null) {
            for (r in viaToken.responses) if (!r.href.endsWith("/") && r.href != url) {
                if (r.status in 200..299) states[r.href] = true else if (r.status == 404) states[r.href] = false
            }
            newToken = viaToken.syncToken
            val more = viaToken.responses.any { it.status == 507 && (it.href.endsWith("/") || it.href == url) }
            if (!more || newToken == null || newToken == token || ++rounds > 100) break
            viaToken = since(newToken) ?: break
        }
        if (viaToken != null) {
            changed = states.filterValues { it }.keys.toList()
            deleted = states.filterValues { !it }.keys.toList()
        } else {
            // No token, or the server forgot it: compare every ETag.
            val list = dav.propfind(url, 1, "<d:getetag/><d:resourcetype/><d:sync-token/>")
            val remote = list.responses.filter { it.props[DAV + "resourcetype"]?.let { t -> Dav.child(t, DAV, "collection") } == null && it.href != url }
                .associate { it.href to it.text(DAV + "getetag") }
            // Without an ETag there is no telling whether it changed, so it is read again.
            changed = remote.filter { (href, etag) -> etag == null || known[href]?.let { id -> store.itemNow(id)?.extra?.get(ETAG) != etag } ?: true }.keys.toList()
            deleted = known.keys.filter { it !in remote }
            // The token from this same listing: one asked for afterwards would also cover changes made in between, which were never read.
            newToken = list.responses.firstNotNullOfOrNull { it.text(DAV + "sync-token") }
        }
        val upserts = ArrayList<IcsSeries>()
        for (chunk in changed.chunked(50)) {
            val body = """<?xml version="1.0" encoding="utf-8"?><c:calendar-multiget xmlns:d="DAV:" xmlns:c="$CALDAV"><d:prop><d:getetag/><c:calendar-data/></d:prop>""" +
                chunk.joinToString("") { "<d:href>${Dav.escape(rawPathOf(it))}</d:href>" } + "</c:calendar-multiget>"
            for (resp in dav.report(url, 1, body).responses) {
                // Deleted between the listing and this read: the token stays, so the next listing names it as deleted.
                // Moved on, the token would never mention it again and it would stay here for ever.
                if (resp.status == 404) { newToken = null; continue }
                val data = resp.text(CALDAV + "calendar-data") ?: continue
                val etag = resp.text(DAV + "getetag")
                for (s in IcsCodec.decode(data, zone).series) {
                    upserts += IcsSeries(s.master.copy(extra = s.master.extra + (HREF to resp.href) + listOfNotNull(etag?.let { ETAG to it })), s.overrides)
                }
            }
        }
        val result = store.applyRemote(collectionId, upserts, deleted.toSet(), HREF, "Server changes", actor = "sync", localSince = mark)
        newToken?.let { store.accountStore.setExtra(accountId, mapOf(tokKey to it)) }
        return result
    }

    private suspend fun push(account: Account, collections: Set<Long>): Pair<Int, Int> {
        val wmKey = "push_wm"
        val extra = store.accountStore.extra(account.id)
        val since = extra[wmKey]?.toLongOrNull() ?: store.lastJournalId().also { store.accountStore.setExtra(account.id, mapOf(wmKey to it.toString())) }
        val all = store.journalSince(since)
        if (all.isEmpty()) return 0 to 0
        val colls = store.collections.value.associateBy { it.id }
        var pushed = 0
        var conflicts = 0
        val done = HashSet<Long>()
        // How far the push got: a failure part way keeps what went up, so it is not sent again over a change made there since.
        var mark = since
        var at = since
        try {
            for (row in all.filter { it.actor != "sync" }) {
                mark = at
                at = row.id
                val before = row.before
                val current = com.wasimaster.wmcalendar.sync.Moves.backHome(store, before, store.itemNow(row.itemId), HREF, "dav:")
                val masterId = current?.masterId ?: current?.id ?: before?.masterId
                // Gone from this account's calendar (deleted or moved): its resource goes.
                if (before != null && before.masterId == null && before.collectionId in collections && (current == null || current.collectionId != before.collectionId)) {
                    before.extra[HREF]?.let { href ->
                        var gone = dav.delete(href, before.extra[ETAG])
                        // Moved to another calendar here while changed on the server: the move wins, as an edit's PUT does, or it would be in both.
                        if (!gone && current != null) gone = dav.delete(href, runCatching { dav.get(href).second }.getOrNull())
                        if (gone) pushed++
                    }
                    // Only the keys of the resource that went: moved back home since, it holds its own again (see [Moves.backHome]).
                    if (current != null && current.extra[HREF] == before.extra[HREF]) store.annotate(current.id, mapOf(HREF to null, ETAG to null))
                }
                if (masterId == null || !done.add(masterId)) continue
                val master = store.itemNow(masterId) ?: continue
                if (master.collectionId !in collections) continue
                val coll = colls[master.collectionId] ?: continue
                if (coll.readOnly) continue
                val (m, overrides) = store.series(masterId) ?: continue
                // Only moved away and back since the last push: the copy there is this one, unless it was deleted there, and a
                // write without an ETag (a server that gives none) would make it again. The next read says which.
                if (m.extra[HREF] != null && com.wasimaster.wmcalendar.sync.Moves.untouched(store, all, m)) continue
                val ics = IcsCodec.encode(listOf(IcsSeries(m, overrides)))
                val href = m.extra[HREF] ?: (coll.remoteId!! + safe(m.uid) + ".ics")
                when (val res = dav.put(href, ics, m.extra[ETAG], create = m.extra[HREF] == null)) {
                    is Dav.PutResult.Ok -> {
                        store.annotate(masterId, mapOf(HREF to href, ETAG to res.etag))
                        pushed++
                    }
                    Dav.PutResult.Conflict -> {
                        // Changed on both sides: the edit made here wins; the server's copy stays in history as overwritten.
                        conflicts++
                        val got = runCatching { dav.get(href) }
                        val gone = (got.exceptionOrNull() as? SyncProblem)?.kind == SyncProblem.Kind.NOT_FOUND
                        // Not known to be there or gone (the read failed): the round stops. Written blind, a copy moved
                        // to another calendar on the server meanwhile would be made again here, and be in both.
                        got.exceptionOrNull()?.let { if (!gone) throw it }
                        // Gone because it moved to another calendar of the account: the edit follows it there, and the copy here
                        // keeps its old address so the next read moves it too. Written again where it was, it would be in both.
                        val moved = if (gone) movedTo(m.uid, collections - coll.id, colls) else null
                        if (moved != null) {
                            if (dav.put(moved.first, ics, moved.second, create = false) is Dav.PutResult.Ok) pushed++
                        } else if (gone && com.wasimaster.wmcalendar.sync.Moves.untouched(store, all, m)) {
                            // Only moved here (away and back) while deleted on the server: the delete stands, and the next read takes it away here.
                        } else {
                            (dav.put(href, ics, got.getOrNull()?.second, create = false) as? Dav.PutResult.Ok)?.let { store.annotate(masterId, mapOf(HREF to href, ETAG to it.etag)); pushed++ }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            if (mark > since) store.accountStore.setExtra(account.id, mapOf(wmKey to mark.toString()))
            throw e
        }
        store.accountStore.setExtra(account.id, mapOf(wmKey to all.last().id.toString()))
        return pushed to conflicts
    }

    /** Where the event [uid] is in another of [others] on the server, with its ETag; null when nowhere or the server cannot say. */
    private suspend fun movedTo(uid: String, others: Set<Long>, colls: Map<Long, com.wasimaster.wmcalendar.engine.Collection>): Pair<String, String?>? {
        val query = """<?xml version="1.0" encoding="utf-8"?><c:calendar-query xmlns:d="DAV:" xmlns:c="$CALDAV"><d:prop><d:getetag/></d:prop>""" +
            """<c:filter><c:comp-filter name="VCALENDAR"><c:comp-filter name="VEVENT"><c:prop-filter name="UID"><c:text-match collation="i;octet">${Dav.escape(uid)}</c:text-match></c:prop-filter></c:comp-filter></c:comp-filter></c:filter></c:calendar-query>"""
        for (id in others) {
            val url = colls[id]?.remoteId ?: continue
            // A server that cannot search says so; one down, unreachable or refusing the password has not said it is nowhere, and the round stops.
            val found = runCatching { dav.report(url, 1, query) }.onFailure { if (it !is SyncProblem || it.code !in CANNOT_SEARCH) throw it }
                .getOrNull()?.responses?.firstOrNull { it.status in 200..299 && !it.href.endsWith("/") } ?: continue
            return found.href to found.text(DAV + "getetag")
        }
        return null
    }

    private fun safe(uid: String) = uid.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)

    /** The raw path of [href], as java.net.URI(href).rawPath; it fails the same way for an href Java would not read. */
    private fun rawPathOf(href: String): String {
        val u = JavaUri.parse(href) ?: throw IllegalArgumentException("Illegal character in href: $href")
        return u.rawPath ?: throw NullPointerException("No path in $href")
    }

    companion object {
        const val HREF = "dav:href"
        const val ETAG = "dav:etag"
        /** Answers to a search by UID that mean the server does not do it, not that it failed. */
        private val CANNOT_SEARCH = setOf(400, 403, 404, 405, 410, 415, 422, 501)
    }
}
