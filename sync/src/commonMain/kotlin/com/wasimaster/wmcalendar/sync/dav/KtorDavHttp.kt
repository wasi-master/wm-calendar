package com.wasimaster.wmcalendar.sync.dav

import com.wasimaster.wmcalendar.sync.Answer
import com.wasimaster.wmcalendar.sync.challenges
import com.wasimaster.wmcalendar.sync.Digests
import com.wasimaster.wmcalendar.sync.HttpResponse
import com.wasimaster.wmcalendar.sync.WebUrl
import com.wasimaster.wmcalendar.sync.configured
import com.wasimaster.wmcalendar.sync.defaultKtorClient
import com.wasimaster.wmcalendar.sync.exchange
import com.wasimaster.wmcalendar.sync.headerProblem
import com.wasimaster.wmcalendar.sync.hex
import com.wasimaster.wmcalendar.sync.proxiedFinalUrl
import com.wasimaster.wmcalendar.sync.readCapped
import com.wasimaster.wmcalendar.sync.setHeader
import com.wasimaster.wmsuite.platform.secureRandomBytes
import io.ktor.client.HttpClient
import kotlinx.io.IOException
import kotlin.io.encoding.Base64

/**
 * The real network off the phone, as OkDavHttp is on it: signing in with Basic or Digest as
 * the server asks, the password sent only to the address it was given for or another host of
 * the same site, redirects followed by hand (five at most) so PROPFIND stays PROPFIND.
 * [rewrite] gives the address actually fetched (a CORS proxy, in a browser); which host is
 * trusted, the Digest signature, redirects and [HttpResponse.finalUrl] stay in terms of the
 * address asked for. [userAgent] null sends none.
 */
class KtorDavHttp(
    private val user: String,
    private val password: String,
    client: HttpClient = defaultKtorClient,
    private val rewrite: (String) -> String = { it },
    private val userAgent: String? = "WMCalendar/1",
) : DavHttp {
    private val client = client.configured(connectMs = 20_000, socketMs = 60_000, requestMs = null)

    override suspend fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?, contentType: String?): HttpResponse {
        var target = url
        val payload = body ?: if (method in setOf("PROPFIND", "REPORT", "PUT")) ByteArray(0) else null
        val type = if (body != null) contentType else null
        repeat(5) {
            // The password goes only where it was meant to: the address asked for, or another host of the same site (iCloud sends
            // caldav.icloud.com on to p12-caldav.icloud.com), and never from https down to plain http.
            val trusted = sameSite(url, target)
            val at = WebUrl.parse(target) ?: throw IllegalArgumentException("Not a web address: $target")
            val sent = ArrayList<Pair<String, String>>()
            userAgent?.let { sent.setHeader("User-Agent", it) }
            // Basic up front over TLS: most servers want it and it saves a round trip.
            if (trusted && password.isNotEmpty() && target.startsWith("https://")) sent.setHeader("Authorization", basic())
            for ((k, v) in headers) {
                headerProblem(k, v)?.let { throw IllegalArgumentException(it) }
                sent.setHeader(k, v)
            }
            val proxied = rewrite(at.toString()) != at.toString()
            var res = send(method, at, sent, payload, type)
            // A 401 is answered once, Digest when the server offers it, otherwise Basic; never for a host the password does not belong to.
            if (res.code == 401 && trusted) {
                val digest = challenges(proxied, res.headers).firstOrNull { it.startsWith("Digest", ignoreCase = true) }
                val again = ArrayList(sent)
                again.setHeader("Authorization", if (digest != null) digest(method, at, digest) else basic())
                again.setHeader("X-Auth-Tried", "1")
                res = send(method, at, again, payload, type)
            }
            if (res.code in setOf(301, 302, 307, 308)) {
                val loc = res.header("Location") ?: return HttpResponse(res.code, res.joined(), null, target)
                target = WebUrl.resolve(at, loc)?.toString() ?: loc
                return@repeat
            }
            // Through the proxy, which follows redirects itself, the address it ended at is the one that counts.
            return HttpResponse(res.code, res.joined(), res.body, (proxiedFinalUrl(proxied, res.headers) ?: at).toString())
        }
        throw IOException("Too many redirects")
    }

    private suspend fun send(method: String, at: WebUrl, headers: List<Pair<String, String>>, body: ByteArray?, contentType: String?): Answer =
        client.exchange(method, rewrite(at.toString()), headers, body, contentType) { code, hs, _, channel ->
            Answer(code, hs, channel.readCapped(Long.MAX_VALUE))
        }

    private fun basic(): String = "Basic " + Base64.Default.encode("$user:$password".encodeToByteArray())

    private fun digest(method: String, at: WebUrl, challenge: String): String {
        val p = Regex("""(\w+)=(?:"([^"]*)"|([^,\s]*))""").findAll(challenge.substringAfter(' ')).associate { it.groupValues[1].lowercase() to (it.groupValues[2].ifEmpty { it.groupValues[3] }) }
        val realm = p["realm"] ?: ""
        val nonce = p["nonce"] ?: ""
        val qop = p["qop"]?.split(',')?.map { it.trim() }?.firstOrNull { it == "auth" }
        val algorithm = p["algorithm"] ?: "MD5"
        val uri = at.pathAndQuery
        fun md5(s: String) = Digests.md5(s.encodeToByteArray()).hex()
        val cnonce = secureRandomBytes(8).hex()
        var ha1 = md5("$user:$realm:$password")
        if (algorithm.equals("MD5-sess", true)) ha1 = md5("$ha1:$nonce:$cnonce")
        val ha2 = md5("$method:$uri")
        val nc = "00000001"
        val response = if (qop != null) md5("$ha1:$nonce:$nc:$cnonce:$qop:$ha2") else md5("$ha1:$nonce:$ha2")
        return buildString {
            append("Digest username=\"$user\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\", response=\"$response\", algorithm=$algorithm")
            p["opaque"]?.let { append(", opaque=\"$it\"") }
            if (qop != null) append(", qop=$qop, nc=$nc, cnonce=\"$cnonce\"")
        }
    }
}
