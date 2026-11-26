package com.wasimaster.wmcalendar.sync.dav

import com.wasimaster.wmcalendar.sync.HttpResponse
import com.wasimaster.wmcalendar.sync.WebUrl

/**
 * WebDAV's verbs over HTTP, narrowed so tests can stand in for a server. Suspending, as a
 * browser has no blocking calls: OkDavHttp on the phone, [KtorDavHttp] everywhere else.
 */
interface DavHttp {
    suspend fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?, contentType: String?): HttpResponse
}

/** A [DavHttp] from a lambda: `DavHttp { method, url, headers, body, type -> ... }` (see [com.wasimaster.wmcalendar.sync.Http]). */
fun DavHttp(
    block: suspend (method: String, url: String, headers: Map<String, String>, body: ByteArray?, contentType: String?) -> HttpResponse,
): DavHttp = object : DavHttp {
    override suspend fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?, contentType: String?): HttpResponse =
        block(method, url, headers, body, contentType)
}

/**
 * Whether a password meant for [origin] may go to [target]: the same host, or another host of
 * the same site (iCloud sends caldav.icloud.com on to p12-caldav.icloud.com), and never from
 * https down to plain http.
 */
internal fun sameSite(origin: String, target: String): Boolean {
    val a = WebUrl.parse(origin) ?: return false
    val b = WebUrl.parse(target) ?: return false
    if (a.isHttps && !b.isHttps) return false
    if (a.host == b.host) return true
    val site = registrableDomain(a.host) ?: return false
    return site == registrableDomain(b.host)
}

/**
 * The registrable domain of [host] ("icloud.com", "example.co.uk"); null for an address or a
 * bare name. On the JVM from OkHttp's copy of the public suffix list; elsewhere [strictRegistrableDomain].
 */
internal expect fun registrableDomain(host: String): String?

/**
 * The registrable domain of [host] without the public suffix list: the last two labels, or
 * three under a country's second level ("co.uk", "com.au"), or one more under a suffix known
 * to give each customer a host of their own ("github.io"), so two of them are never one site.
 * Null for an address, a bare name or a suffix itself.
 */
internal fun guessRegistrableDomain(host: String): String? {
    val h = host.lowercase().trimEnd('.')
    if (h.startsWith("[") || h.isEmpty()) return null
    val labels = h.split('.')
    if (labels.size < 2 || labels.any { it.isEmpty() }) return null
    if (labels.all { l -> l.all { it in '0'..'9' } }) return null
    val last2 = labels.takeLast(2).joinToString(".")
    val suffixLabels = when {
        last2 in SHARED_SUFFIXES -> 2
        labels.takeLast(3).joinToString(".") in SHARED_SUFFIXES -> 3
        labels.last().length == 2 && labels[labels.size - 2] in COUNTRY_SECOND_LEVEL -> 2
        else -> 1
    }
    if (labels.size <= suffixLabels) return null
    return labels.takeLast(suffixLabels + 1).joinToString(".")
}

/**
 * The registrable domain where a password may follow a redirect to another host, for platforms
 * with no public suffix list (the browser, the terminal app): only the providers known to spread
 * one account over several hosts. Everywhere else the password stays with the exact host it was
 * typed for. A guess that is too wide would hand a password to another customer of a host
 * company the suffix table does not know, so the guess alone is never enough here; a server
 * that redirects across hosts of its own is asked for the password again instead (a 401).
 */
internal fun strictRegistrableDomain(host: String): String? = guessRegistrableDomain(host)?.takeIf { it in MULTI_HOST_PROVIDERS }

private val MULTI_HOST_PROVIDERS = setOf("icloud.com", "me.com", "mac.com", "google.com", "googleusercontent.com", "yahoo.com", "aol.com")

private val COUNTRY_SECOND_LEVEL = setOf("co", "com", "net", "org", "gov", "edu", "ac", "or", "ne", "go", "gob", "gv", "mil", "nic", "ltd", "plc", "sch", "nhs", "nom", "info", "biz", "int")

/** Suffixes under which each customer has a host of their own: never one site with another customer's. */
private val SHARED_SUFFIXES = setOf(
    "github.io", "gitlab.io", "herokuapp.com", "appspot.com", "blogspot.com", "netlify.app", "vercel.app", "pages.dev", "workers.dev",
    "cloudfront.net", "azurewebsites.net", "firebaseapp.com", "web.app", "onrender.com", "fly.dev", "ngrok.io", "ngrok-free.app",
    "duckdns.org", "dyndns.org", "no-ip.org", "ddns.net", "synology.me", "myqnapcloud.com", "myfritz.net", "tailscale.net", "ts.net",
    "s3.amazonaws.com", "compute.amazonaws.com", "elasticbeanstalk.com", "glitch.me", "repl.co", "surge.sh", "now.sh", "deno.dev",
    "owncloud.online", "dynv6.net", "freeddns.org", "hopto.org", "zapto.org", "sytes.net",
)
