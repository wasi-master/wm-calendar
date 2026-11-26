package com.wasimaster.wmcalendar.sync.oauth

import com.wasimaster.wmcalendar.sync.Answer
import com.wasimaster.wmcalendar.sync.FOLLOWED
import com.wasimaster.wmcalendar.sync.HttpResponse
import com.wasimaster.wmcalendar.sync.SyncProblem
import com.wasimaster.wmcalendar.sync.WebUrl
import com.wasimaster.wmcalendar.sync.dav.DavHttp
import com.wasimaster.wmcalendar.sync.defaultKtorClient
import com.wasimaster.wmcalendar.sync.configured
import com.wasimaster.wmcalendar.sync.exchange
import com.wasimaster.wmcalendar.sync.headerProblem
import com.wasimaster.wmcalendar.sync.proxiedFinalUrl
import com.wasimaster.wmcalendar.sync.readCapped
import com.wasimaster.wmcalendar.sync.setHeader
import io.ktor.client.HttpClient
import kotlinx.io.IOException

/**
 * Plain HTTPS for the REST services and token endpoints off the phone, as [OkPlainHttp] is on
 * it; the bearer token is added by [RestJson]. Redirects are followed as OkHttp follows them
 * (twenty at most; a POST turned into a GET by 301, 302 and 303; the Authorization header
 * dropped for another host). [rewrite] gives the address actually fetched (a CORS proxy, in a
 * browser); everything else stays in terms of the address asked for. [userAgent] null sends none.
 */
class KtorPlainHttp(
    private val maxBytes: Long = 50L * 1024 * 1024,
    client: HttpClient = defaultKtorClient,
    private val rewrite: (String) -> String = { it },
    private val userAgent: String? = "WMCalendar/1",
) : DavHttp {
    private val client = client.configured(connectMs = 20_000, socketMs = 60_000, requestMs = 3 * 60_000L)

    private sealed interface Step {
        class Follow(val code: Int, val next: WebUrl) : Step
        class Done(val answer: Answer, val ended: String) : Step
    }

    override suspend fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?, contentType: String?): HttpResponse {
        // An address or a header that cannot be sent (a next-page link from a service, a line break in a value): a sync problem, not a crash.
        val target = WebUrl.parse(url) ?: throw SyncProblem("Not a web address: $url", SyncProblem.Kind.SERVER)
        val sent = ArrayList<Pair<String, String>>()
        userAgent?.let { sent.setHeader("User-Agent", it) }
        for ((k, v) in headers) {
            headerProblem(k, v)?.let { throw SyncProblem(it, SyncProblem.Kind.SERVER) }
            sent.setHeader(k, v)
        }
        var current = target
        var verb = method
        var payload = body ?: if (method in setOf("POST", "PUT", "PATCH")) ByteArray(0) else null
        var type = if (body != null) contentType else null
        var followUps = 0
        try {
            while (true) {
                val here = current
                val address = here.toString()
                val sentTo = rewrite(address)
                val step = client.exchange(verb, sentTo, sent, payload, type) { code, hs, _, channel ->
                    val next = if (code in FOLLOWED) hs.lastOrNull { it.first.equals("Location", ignoreCase = true) }?.second?.let { WebUrl.resolve(here, it) } else null
                    if (next != null) return@exchange Step.Follow(code, next)
                    // Answers are held whole; a reply without end (a broken proxy, a captive portal) stops at the cap.
                    val bytes = channel.readCapped(maxBytes) ?: throw SyncProblem("The service sent more than ${maxBytes / 1_048_576} MB at once", SyncProblem.Kind.SERVER)
                    // Through the proxy, which follows redirects itself, the address it ended at is the one that counts.
                    Step.Done(Answer(code, hs, bytes), (proxiedFinalUrl(sentTo != address, hs) ?: here).toString())
                }
                when (step) {
                    is Step.Done -> return HttpResponse(step.answer.code, step.answer.headers.toMap(), step.answer.body, step.ended)
                    is Step.Follow -> {
                        if (++followUps > 20) throw IOException("Too many follow-up requests: $followUps")
                        // As OkHttp: a body goes on only with 307 and 308 (and for PROPFIND); any other redirect of a request with one is a GET.
                        if (verb != "GET" && verb != "HEAD" && verb != "PROPFIND") {
                            if (step.code != 307 && step.code != 308) {
                                verb = "GET"
                                payload = null
                                type = null
                            }
                        }
                        if (!here.sameOrigin(step.next)) sent.removeAll { it.first.equals("Authorization", ignoreCase = true) }
                        current = step.next
                    }
                }
            }
        } catch (e: IOException) {
            throw SyncProblem(e.message ?: "No connection", SyncProblem.Kind.NETWORK)
        }
    }
}
