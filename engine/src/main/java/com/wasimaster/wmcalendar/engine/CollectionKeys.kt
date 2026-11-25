package com.wasimaster.wmcalendar.engine

import java.net.URI
import java.net.URLDecoder

/**
 * One key per real calendar, whichever way it reaches the phone: Google's own sync, DAVx5
 * over CalDAV, ICSx5 or a subscription here. Two copies with one key are one calendar; only
 * one of them is shown and rings, the others are kept as shadows.
 */
object CollectionKeys {
    /** A Google calendar by its id ("someone@gmail.com", "…@group.calendar.google.com"). */
    fun google(id: String): String = "google:" + id.trim().lowercase()

    /** A calendar file's address. Google's public and secret iCal links are the Google calendar itself. */
    fun ics(url: String): String {
        googleFromUrl(url)?.let { return google(it) }
        val u = runCatching { URI(url.trim().replace(" ", "%20")) }.getOrNull() ?: return "ics:" + url.trim().lowercase()
        val host = (u.host ?: "").lowercase().removePrefix("www.")
        val path = (u.rawPath ?: "").trimEnd('/')
        return "ics:$host$path" + (u.rawQuery?.let { "?$it" } ?: "")
    }

    /** A CalDAV collection's address. Google's CalDAV address is the Google calendar itself. */
    fun dav(url: String): String {
        googleFromUrl(url)?.let { return google(it) }
        val u = runCatching { URI(url.trim()) }.getOrNull() ?: return "dav:" + url.trim().lowercase()
        return "dav:" + (u.host ?: "").lowercase() + (if (u.port > 0 && u.port != 443 && u.port != 80) ":${u.port}" else "") + (u.rawPath ?: "").trimEnd('/') + "/"
    }

    private val googleIcal = Regex("""calendar\.google\.com/calendar/ical/([^/]+)/""")
    private val googleDav = Regex("""(?:apidata\.googleusercontent\.com|www\.google\.com|calendar\.google\.com)/caldav/v2/([^/]+)/""")

    private fun googleFromUrl(url: String): String? {
        val m = googleIcal.find(url) ?: googleDav.find(url) ?: return null
        // A broken escape ("%ZZ") is kept as written rather than thrown on.
        return runCatching { URLDecoder.decode(m.groupValues[1], "UTF-8") }.getOrDefault(m.groupValues[1])
    }

    /**
     * The key of a calendar in Android's calendar provider, from how its account syncs it.
     * Null where the account gives nothing to match on (a phone-only calendar).
     */
    fun device(accountType: String, ownerAccount: String?, syncId: String?, calSync1: String?, name: String?): String? = when (accountType) {
        "com.google" -> (syncId?.takeIf { '@' in it } ?: ownerAccount?.takeIf { '@' in it })?.let(::google)
        "bitfire.at.davdroid", "com.davdroid", "at.bitfire.davdroid", "com.etesync.syncadapter", "org.dmfs.caldav.account" ->
            listOfNotNull(syncId, calSync1, name).firstOrNull { it.startsWith("http") }?.let(::dav)
        "at.bitfire.icsdroid" -> listOfNotNull(name, syncId, calSync1).firstOrNull { it.startsWith("http") || it.startsWith("webcal") }
            ?.let { ics(it.replaceFirst(Regex("^webcals?://", RegexOption.IGNORE_CASE), "https://")) }
        else -> listOfNotNull(syncId, calSync1).firstOrNull { it.startsWith("http") }?.let(::dav)
    }
}
