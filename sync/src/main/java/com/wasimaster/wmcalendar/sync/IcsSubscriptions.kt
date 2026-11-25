package com.wasimaster.wmcalendar.sync

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.data.SyncRun
import com.wasimaster.wmcalendar.engine.Account
import com.wasimaster.wmcalendar.engine.AlertOwner
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.ics.IcsCalendar
import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.Charset
import java.time.Instant
import java.time.ZoneId

/**
 * Why a fetch could not be used, in words for the person. [retryAfter]: how long the server
 * asked to be left alone (Retry-After on a 429 or 503), within [SyncProblem.retryAfter]'s bounds.
 * [code]: the HTTP status, where one came.
 */
class SyncProblem(message: String, val kind: Kind, val retryAfter: java.time.Duration? = null, val code: Int? = null) : Exception(message) {
    enum class Kind { NETWORK, NOT_FOUND, AUTH, NOT_A_CALENDAR, SERVER, SHRANK, DUPLICATE }


    companion object {
        private val MIN = java.time.Duration.ofSeconds(1)
        private val MAX = java.time.Duration.ofHours(1)

        /**
         * A Retry-After [value] (seconds, or an HTTP date read against the answer's [date] or
         * [now]), held between a second and an hour; null when there is none or it cannot be read.
         */
        fun retryAfter(value: String?, date: String? = null, now: Instant = Instant.now()): java.time.Duration? {
            val v = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            fun http(s: String) = runCatching { java.time.ZonedDateTime.parse(s.trim(), java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }.getOrNull()
            val wait = v.toLongOrNull()?.let { java.time.Duration.ofSeconds(it.coerceIn(0, MAX.seconds)) }
                ?: http(v)?.let { java.time.Duration.between(date?.let(::http) ?: now, it) } ?: return null
            return wait.coerceIn(MIN, MAX)
        }
    }
}

/**
 * Calendars read from an address (webcal, https): holidays, sports fixtures, a school's term
 * dates, a published work calendar. Read-only here; refreshed on their own interval, and only
 * downloaded again when the server says the file changed.
 */
object IcsSubscriptions {
    const val REFRESH = "refresh_min"
    const val ETAG = "etag"
    const val LAST_MODIFIED = "last_modified"
    const val FAILS = "fails"
    const val LAST_TRY = "last_try"
    const val HELD = "held"
    const val COUNT = "count"
    const val DEFAULT_REFRESH = 360

    /** What an address points to, read before subscribing, to show and to name it. */
    data class Probe(val url: String, val calendar: IcsCalendar, val etag: String?, val lastModified: String?)

    /**
     * The address to fetch: webcal and webcals read as https, a missing scheme as https, and a
     * Google Calendar embed or settings link turned into its public calendar file.
     */
    fun normalise(input: String): String {
        var s = input.trim().replace(" ", "%20")
        s = when {
            s.startsWith("webcals://", true) -> "https://" + s.substring(10)
            s.startsWith("webcal://", true) -> "https://" + s.substring(9)
            !s.contains("://") -> "https://$s"
            else -> s
        }
        Regex("""calendar\.google\.com/calendar/(?:u/\d+/)?embed\?(?:.*&)?src=([^&]+)""").find(s)?.let { m ->
            val id = runCatching { URLDecoder.decode(m.groupValues[1], "UTF-8") }.getOrNull() ?: return s
            return "https://calendar.google.com/calendar/ical/" + java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20") + "/public/basic.ics"
        }
        return s
    }

    /** The same calendar's key whatever way its address was typed: one subscription per calendar. */
    fun key(url: String): String = com.wasimaster.wmcalendar.engine.CollectionKeys.ics(normalise(url))

    /** Fetches [input] once and reads it, for the subscribe screen. */
    fun probe(http: Http, input: String, zone: ZoneId): Probe {
        val url = normalise(input)
        val res = fetch(http, url, emptyMap())
        val body = res.body ?: throw SyncProblem("The server sent nothing", SyncProblem.Kind.SERVER)
        // A file cut off part way is not marked as read, so the next refresh fetches it whole.
        val whole = whole(body)
        return Probe(res.finalUrl, read(body, res, zone), res.header("ETag")?.takeIf { whole }, res.header("Last-Modified")?.takeIf { whole })
    }

    /** Whether the file ends as a whole calendar does, with END:VCALENDAR (in UTF-16 too). */
    private fun whole(body: ByteArray) =
        String(body.copyOfRange(maxOf(0, body.size - 64), body.size), Charsets.ISO_8859_1).replace("\u0000", "").trimEnd().endsWith("END:VCALENDAR", ignoreCase = true)

    private fun fetch(http: Http, url: String, headers: Map<String, String>): HttpResponse {
        // webcal:// is read as https only: the app may not fetch plain http, so trying it would only hide the real error.
        val res = try {
            http.get(url, headers)
        } catch (e: IOException) {
            throw SyncProblem(e.message ?: "No connection", SyncProblem.Kind.NETWORK)
        }
        when (res.code) {
            in 200..299, 304 -> return res
            401, 403 -> throw SyncProblem("The server refused access (${res.code}). A private calendar needs its secret address.", SyncProblem.Kind.AUTH)
            404, 410 -> throw SyncProblem("Nothing at this address any more (${res.code})", SyncProblem.Kind.NOT_FOUND)
            else -> throw SyncProblem("The server answered ${res.code}", SyncProblem.Kind.SERVER, retryAfterOf(res))
        }
    }

    /** What a 429 or 503 asked for in Retry-After. */
    fun retryAfterOf(res: HttpResponse): java.time.Duration? =
        if (res.code == 429 || res.code == 503) SyncProblem.retryAfter(res.header("Retry-After"), res.header("Date")) else null

    private fun read(body: ByteArray, res: HttpResponse, zone: ZoneId): IcsCalendar {
        val charset = res.header("Content-Type")?.let { Regex("charset=([^;]+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1)?.trim() }
            ?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
        // Folds joined in the bytes, before decoding: a long line folded inside a multibyte character keeps it.
        val wide = charset.name().uppercase().let { it.startsWith("UTF-16") || it.startsWith("UTF-32") }
        val text = String(if (wide) body else com.wasimaster.wmcalendar.engine.ics.ContentLines.unfoldBytes(body), charset)
        if (!text.contains("BEGIN:VCALENDAR", ignoreCase = true) && !text.contains("BEGIN:VEVENT", ignoreCase = true)) {
            throw SyncProblem(
                if (text.trimStart().startsWith("<")) "This address opens a web page, not a calendar file. Look for an iCal or .ics link." else "This is not a calendar file",
                SyncProblem.Kind.NOT_A_CALENDAR,
            )
        }
        return IcsCodec.decode(text, zone)
    }

    /** Public holiday calendars, which mark days off for working-day rules and month cells. */
    fun isHolidayCalendar(url: String, name: String?): Boolean =
        url.contains("%23holiday", true) || url.contains("#holiday", true) || name?.contains("holiday", true) == true

    /** Subscribes: account, calendar and first contents together, or nothing at all. */
    suspend fun add(store: CalendarStore, probe: Probe, name: String, color: Int, refreshMinutes: Int, remind: Boolean, clock: () -> Instant = Instant::now): Long {
        val key = key(probe.url)
        store.collections.value.firstOrNull { it.key == key }?.let {
            throw SyncProblem("Already subscribed, as “${it.title}”", SyncProblem.Kind.DUPLICATE)
        }
        val (accountId, collectionId) = store.accountStore.addWithCalendar(
            SourceKind.ICS_URL, name, probe.url,
            mapOf(REFRESH to refreshMinutes.toString()) + listOfNotNull(probe.etag?.let { ETAG to it }, probe.lastModified?.let { LAST_MODIFIED to it }),
        ) { acct ->
            Collection(
                accountId = acct, source = SourceKind.ICS_URL, name = name, color = color, readOnly = true, key = key, remoteId = probe.url,
                alertOwner = if (remind) AlertOwner.WM else AlertOwner.NONE,
                isHolidays = isHolidayCalendar(probe.url, probe.calendar.name),
            )
        }
        try {
            val r = store.replaceContents(collectionId, probe.calendar.series, "Subscribe to “$name”")
            store.accountStore.setExtra(accountId, mapOf(COUNT to probe.calendar.series.size.toString(), LAST_TRY to clock().toEpochMilli().toString()))
            store.accountStore.record(SyncRun(accountId, clock(), true, null, r.added, r.updated, r.removed))
        } catch (t: Throwable) {
            store.accountStore.remove(accountId)
            throw t
        }
        return accountId
    }

    /**
     * Fetches [account]'s file if it changed and makes its calendar match. A file that has
     * suddenly lost most of its events is held, not applied, until the person says to use it:
     * a server's bad day should not empty a calendar.
     */
    suspend fun refresh(store: CalendarStore, http: Http, account: Account, zone: ZoneId, force: Boolean, acceptShrink: Boolean, clock: () -> Instant): RefreshOutcome {
        val extra = store.accountStore.extra(account.id)
        val coll = store.collections.value.firstOrNull { it.accountId == account.id } ?: throw SyncProblem("Its calendar is gone", SyncProblem.Kind.NOT_FOUND)
        val headers = if (force || acceptShrink) emptyMap() else buildMap {
            extra[ETAG]?.let { put("If-None-Match", it) }
            extra[LAST_MODIFIED]?.let { put("If-Modified-Since", it) }
        }
        val res = fetch(http, account.baseUrl, headers)
        if (res.code == 304) return RefreshOutcome(unchanged = true)
        val body = res.body ?: ByteArray(0)
        val cal = read(body, res, zone)
        val before = store.seriesCount(coll.id)
        val now = cal.series.size
        // A file cut off part way (the connection dropped) comes with the whole file's ETag: kept, every refresh after
        // would get 304 and it would stay cut. With a copy here it is refused; without one it is used but not marked as read.
        val whole = whole(body)
        if (!whole && before > 0) throw SyncProblem("The file came only in part; the copy here is kept", SyncProblem.Kind.SERVER)
        if (!acceptShrink && before >= 10 && now < before / 2) {
            store.accountStore.setExtra(account.id, mapOf(HELD to now.toString()))
            throw SyncProblem("The file now has $now events instead of $before. The old copy is kept until you choose.", SyncProblem.Kind.SHRANK)
        }
        val r = store.replaceContents(coll.id, cal.series, "Refresh “${coll.title}”")
        store.accountStore.setExtra(account.id, mapOf(ETAG to res.header("ETag")?.takeIf { whole }, LAST_MODIFIED to res.header("Last-Modified")?.takeIf { whole }, HELD to null, COUNT to now.toString()))
        return RefreshOutcome(added = r.added, updated = r.updated, removed = r.removed)
    }

    data class RefreshOutcome(val unchanged: Boolean = false, val added: Int = 0, val updated: Int = 0, val removed: Int = 0)
}
