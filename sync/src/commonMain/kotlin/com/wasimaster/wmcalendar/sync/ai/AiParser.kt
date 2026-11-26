package com.wasimaster.wmcalendar.sync.ai

import com.wasimaster.wmcalendar.sync.SyncProblem
import com.wasimaster.wmtranslate.engine.ai.AiConfig
import com.wasimaster.wmtranslate.engine.ai.AnthropicDialect
import com.wasimaster.wmtranslate.engine.ai.ChatEvent
import com.wasimaster.wmtranslate.engine.ai.ChatMessage
import com.wasimaster.wmtranslate.engine.ai.ChatModel
import com.wasimaster.wmtranslate.engine.ai.ChatRequest
import com.wasimaster.wmtranslate.engine.ai.ChatRole
import com.wasimaster.wmtranslate.engine.ai.Dialect
import com.wasimaster.wmtranslate.engine.ai.GeminiDialect
import com.wasimaster.wmtranslate.engine.ai.HttpChatModel
import com.wasimaster.wmtranslate.engine.ai.OllamaDialect
import com.wasimaster.wmtranslate.engine.ai.OpenAiDialect
import com.wasimaster.wmtranslate.engine.http.HttpException
import com.wasimaster.wmtranslate.engine.http.HttpTransport
import kotlinx.coroutines.flow.collect
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.JsonObject
import com.wasimaster.wmcalendar.sync.Iso
import com.wasimaster.wmsuite.time.atStartOfDay
import com.wasimaster.wmsuite.time.withNano
import com.wasimaster.wmsuite.time.withSecond
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.io.IOException

/** What the model read the text as. Everything but the title may be missing. */
data class AiEvent(
    val title: String,
    val start: LocalDateTime?,
    val end: LocalDateTime?,
    val allDay: Boolean,
    val location: String?,
    val rrule: String?,
    val reminders: List<Int>,
)

/** The services quick add can ask, with the wire format each speaks. Same ids as WM Keyboard's AI rows. */
enum class AiService(val id: String, val label: String, val dialect: Dialect, val root: String, val needsKey: Boolean, val needsUrl: Boolean, val defaultModel: String) {
    ANTHROPIC("anthropic", "Claude (Anthropic)", AnthropicDialect, "", true, false, "claude-opus-5-5"),
    OPENAI("openai", "OpenAI", OpenAiDialect, "https://api.openai.com/v1", true, false, ""),
    GEMINI("gemini", "Gemini (Google)", GeminiDialect, "", true, false, ""),
    XAI("xai", "Grok (xAI)", OpenAiDialect, "https://api.x.ai/v1", true, false, ""),
    DEEPSEEK("deepseek", "DeepSeek", OpenAiDialect, "https://api.deepseek.com/v1", true, false, "deepseek-chat"),
    OLLAMA("ollama", "Ollama", OllamaDialect, "", false, true, ""),
    LM_STUDIO("lm_studio", "LM Studio", OpenAiDialect, "", false, true, ""),
    OPENAI_COMPATIBLE("openai_compatible", "OpenAI-compatible service", OpenAiDialect, "", false, true, ""),
    /** WM Keyboard's own server row: llama-server, vLLM, LocalAI. */
    TRANSLATE_SERVER("translate_server", "Your own server", OpenAiDialect, "", false, true, ""),
    ;

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id }
    }
}

/**
 * The optional second reader of quick add: a model the person set up, asked only when they
 * tap for it, its answer shown beside the on-phone reading and used only if they pick it.
 */
class AiParser(private val chat: ChatModel) {
    constructor(http: HttpTransport, service: AiService, apiKey: String, baseUrl: String, model: String) : this(
        HttpChatModel(http, AiConfig(service.dialect, baseUrl.ifBlank { service.root }, apiKey, model.ifBlank { service.defaultModel }, provider = service.id, openAiHost = service == AiService.OPENAI)),
    )

    suspend fun parse(text: String, now: LocalDateTime, zone: TimeZone, language: String): AiEvent {
        val system = """You read one line a person typed into a calendar app and turn it into an event.
Now is ${now.withSecond(0).withNano(0)} in $zone (${now.dayOfWeek}). The person's language is $language. Resolve relative dates against now.
Answer with one JSON object and nothing else:
{"title": string, "start": "yyyy-MM-ddTHH:mm" or "yyyy-MM-dd" or "", "end": same or "", "allDay": boolean, "location": string or "", "rrule": RFC 5545 RRULE value without "RRULE:" or "", "reminders": [minutes before start]}
The title leaves out the date, time, place and repeat words. Leave a field empty rather than guess."""
        val out = StringBuilder()
        try {
            chat.stream(ChatRequest(system, listOf(ChatMessage(ChatRole.USER, text)), maxTokens = 1024, effort = "low", feature = "quick_add")).collect { e ->
                when (e) {
                    is ChatEvent.Text -> out.append(e.delta)
                    is ChatEvent.Refused -> throw SyncProblem("The model declined to read this", SyncProblem.Kind.SERVER)
                    else -> {}
                }
            }
        } catch (e: HttpException) {
            throw SyncProblem(if (e.status == 401 || e.status == 403) "The key was not accepted" else "The AI service answered ${e.status}", if (e.status == 401 || e.status == 403) SyncProblem.Kind.AUTH else SyncProblem.Kind.SERVER)
        } catch (e: IOException) {
            throw SyncProblem(e.message ?: "No connection", SyncProblem.Kind.NETWORK)
        }
        return read(out.toString())
    }

    companion object {
        /** The model's answer read into an event; tolerant of a sentence or a code fence around the JSON. */
        fun read(answer: String): AiEvent {
            // Widest span first, then narrower ones: a brace in the words around the JSON must not spoil it. A few of each, so a long answer stays cheap.
            val starts = answer.indices.filter { answer[it] == '{' }.take(16)
            val ends = answer.indices.reversed().filter { answer[it] == '}' }.take(16)
            if (starts.isEmpty() || ends.none { it > starts.first() }) throw SyncProblem("The model did not answer with an event", SyncProblem.Kind.SERVER)
            val o = starts.firstNotNullOfOrNull { s ->
                ends.firstNotNullOfOrNull { e -> if (e <= s) null else runCatching { Json.parseToJsonElement(answer.substring(s, e + 1)) as? JsonObject }.getOrNull() }
            } ?: throw SyncProblem("The model's answer could not be read", SyncProblem.Kind.SERVER)
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
            fun time(k: String) = s(k)?.let { v -> Iso.localDateTime(v) ?: Iso.localDate(v)?.atStartOfDay() }
            return AiEvent(
                title = s("title").orEmpty(), start = time("start"), end = time("end"),
                allDay = (o["allDay"] as? JsonPrimitive)?.booleanOrNull == true || s("start")?.length == 10,
                location = s("location"), rrule = s("rrule")?.removePrefix("RRULE:"),
                reminders = (o["reminders"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }.orEmpty(),
            )
        }
    }
}
