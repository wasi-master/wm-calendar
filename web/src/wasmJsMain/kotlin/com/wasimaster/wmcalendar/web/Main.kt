package com.wasimaster.wmcalendar.web

import androidx.compose.ui.window.ComposeViewport
import com.wasimaster.wmcalendar.shared.App
import com.wasimaster.wmcalendar.shared.AppGraph
import com.wasimaster.wmcalendar.shared.startServices
import kotlinx.browser.document
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.js.JsAny

/**
 * The IANA time zone database for kotlinx-datetime, which a browser does not carry: importing
 * the npm module is what registers it, as kotlinx-datetime's README describes for Wasm.
 */
@JsModule("@js-joda/timezone")
external object JsJodaTimeZoneModule : JsAny

private val jsJodaTz = JsJodaTimeZoneModule

/** Holds on to a JavaScript value so the import above is not left out. */
private fun keep(module: JsAny): Unit = js("{ }")

/**
 * The web app's entry point, run once the page has loaded its WebAssembly. index.html shows a
 * loading screen meanwhile; it stays up while this tab waits for another one to hand the calendar
 * over (wmcal.js), and goes once the app draws.
 */
fun main() {
    keep(jsJodaTz)
    bridgeRegisterServiceWorker()
    val host = WebHost()
    host.attach()
    CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
        try {
            val graph = AppGraph.open(host)
            graph.startServices()
            val container = document.getElementById("app") ?: document.body ?: error("The page has no body")
            ComposeViewport(container) {
                App(graph)
            }
            bridgeBooted()
        } catch (t: Throwable) {
            println("WM Calendar could not start: $t")
            bridgeBootFailed(t.message ?: t.toString())
        }
    }
}
