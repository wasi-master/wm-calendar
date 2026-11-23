package com.wasimaster.wmcalendar.ai

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import com.wasimaster.wmcalendar.BuildConfig
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.platform.Secrets
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.sync.ai.AiParser
import com.wasimaster.wmcalendar.sync.ai.AiService
import com.wasimaster.wmtranslate.engine.http.OkHttpTransport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** One model to ask: which service, where, with what key. */
data class AiRow(val service: AiService, val apiKey: String, val url: String, val model: String, val name: String)

/**
 * WM Keyboard's AI setup, read through its bridge: the person sets up a model once, in the
 * keyboard, and the calendar uses the same one. The keyboard decides what it shares; this
 * only asks, and only the real keyboard (same signing certificate as this app) is believed.
 */
object KeyboardAi {
    const val PACKAGE = "com.wasimaster.wmkeyboard"
    const val AUTHORITY = "com.wasimaster.wmkeyboard.calendar"
    const val CALL = "ai_config"

    /** MISSING: no keyboard. UNTRUSTED: not signed like this app. OLD: a keyboard without the calendar bridge. OFF: not shared. */
    enum class State { MISSING, UNTRUSTED, OLD, OFF, OK }

    data class Answer(val state: State, val rows: List<AiRow> = emptyList())

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun read(context: Context): Answer {
        val pm = context.packageManager
        val installed = runCatching { pm.getPackageInfo(PACKAGE, 0) }.isSuccess
        if (!installed) return Answer(State.MISSING)
        if (pm.checkSignatures(context.packageName, PACKAGE) != PackageManager.SIGNATURE_MATCH) return Answer(State.UNTRUSTED)
        if (pm.resolveContentProvider(AUTHORITY, 0) == null) return Answer(State.OLD)
        val reply = runCatching { context.contentResolver.call(Uri.parse("content://$AUTHORITY"), CALL, null, null) }.getOrNull() ?: return Answer(State.OLD)
        return when (reply.getString("state")) {
            "ok" -> Answer(State.OK, rows(reply.getString("values")))
            "off" -> Answer(State.OFF)
            else -> Answer(State.OLD)
        }
    }

    /** The keyboard's AI list in order, enabled rows only, as models this app can ask. */
    fun rows(values: String?): List<AiRow> {
        val root = values?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() } ?: return emptyList()
        // Each value may come as a JSON string (as WM Translate's copy is written) or inline.
        fun inner(e: JsonElement?): JsonElement? = (e as? JsonPrimitive)?.contentOrNull?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() } ?: e
        val creds = (inner(root["provider_credentials"]) as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val chain = (inner(root["provider_chains"]) as? JsonObject)?.get("ai") as? JsonObject ?: return emptyList()
        fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        return (chain["entries"] as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            if ((o["enabled"] as? JsonPrimitive)?.booleanOrNull == false) return@mapNotNull null
            val type = AiService.of(o.s("typeId")) ?: return@mapNotNull null
            val credId = o.s("credentialId").ifEmpty { o.s("typeId") }
            val c = creds.firstOrNull { it.s("id") == credId } ?: creds.firstOrNull { it.s("typeId") == type.id }
            AiRow(type, c?.s("apiKey").orEmpty(), c?.s("url").orEmpty(), c?.s("model").orEmpty(), c?.s("name").orEmpty().ifEmpty { type.label })
        }
    }
}

/** Where quick add's AI comes from, by the settings. */
object AiSetup {
    const val KEY = "ai_key"

    fun own(context: Context): AiRow? {
        val p = Wiring.prefs(context)
        val service = AiService.of(p[S.aiService]) ?: return null
        val key = Secrets.get(context, KEY).orEmpty()
        if (service.needsKey && key.isBlank()) return null
        if (service.needsUrl && p[S.aiUrl].isBlank()) return null
        return AiRow(service, key, p[S.aiUrl], p[S.aiModel], service.label)
    }

    /** The model to ask now, or null when AI is off or not set up. Reads the keyboard off the main thread. */
    fun current(context: Context): AiRow? {
        if (BuildConfig.OFFLINE) return null
        return when (Wiring.prefs(context)[S.aiSource]) {
            "keyboard" -> KeyboardAi.read(context).rows.firstOrNull()
            "own" -> own(context)
            else -> null
        }
    }

    fun parser(row: AiRow) = AiParser(OkHttpTransport(userAgent = "WMCalendar"), row.service, row.apiKey, row.url, row.model)
}
