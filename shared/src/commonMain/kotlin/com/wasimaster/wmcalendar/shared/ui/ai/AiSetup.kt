package com.wasimaster.wmcalendar.shared.ui.ai

import com.wasimaster.wmcalendar.shared.AppGraph
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.secret
import com.wasimaster.wmcalendar.sync.ai.AiParser
import com.wasimaster.wmcalendar.sync.ai.AiService

/** One model to ask: which service, where, with what key. */
data class AiRow(val service: AiService, val apiKey: String, val url: String, val model: String, val name: String)

/**
 * Where quick add's AI comes from, by the settings. Off the phone there is no WM Keyboard to
 * borrow a model from, so "keyboard" (a value a settings file from the phone may bring) reads
 * as not set up; only the person's own model is asked.
 */
object AiSetup {
    /** The secret the API key is kept under, the phone's name for it. */
    const val KEY = "ai_key"

    /** The model set up here, or null when it is missing what its service needs. */
    suspend fun own(graph: AppGraph): AiRow? {
        val p = graph.prefs
        val service = AiService.of(p[S.aiService]) ?: return null
        val key = graph.secret(KEY).orEmpty()
        if (service.needsKey && key.isBlank()) return null
        if (service.needsUrl && p[S.aiUrl].isBlank()) return null
        return AiRow(service, key, p[S.aiUrl], p[S.aiModel], service.label)
    }

    /** The model to ask now, or null when AI is off or not set up. */
    suspend fun current(graph: AppGraph): AiRow? = when (graph.prefs[S.aiSource]) {
        "own" -> own(graph)
        else -> null
    }

    fun parser(graph: AppGraph, row: AiRow): AiParser = AiParser(aiTransport(graph), row.service, row.apiKey, row.url, row.model)
}

/**
 * The AI engine's network: the suite's Ktor transport, with the same limits the phone's OkHttp
 * one keeps. One for the desktop (which names itself) and one for the browser (which sends no
 * User-Agent of its own: setting one costs a CORS preflight the providers may refuse).
 */
private val desktopTransport by lazy { com.wasimaster.wmtranslate.engine.http.KtorTransport(userAgent = "WMCalendar") }
private val webTransport by lazy { com.wasimaster.wmtranslate.engine.http.KtorTransport(userAgent = null) }

internal fun aiTransport(graph: AppGraph) = if (graph.host.kind == com.wasimaster.wmcalendar.shared.HostKind.WEB) webTransport else desktopTransport
