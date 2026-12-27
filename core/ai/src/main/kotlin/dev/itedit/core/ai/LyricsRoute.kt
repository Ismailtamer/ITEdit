package dev.itedit.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.URLEncoder

/**
 * The $0 routes to a song's lyrics, tried in order: Gemini web search (free only on 2.5 models), Groq's built-in
 * browser search (gpt-oss models; free-plan access unverified), then anything the caller adds (LRCLIB, lyrics printed in
 * the video), and last the model's own memory, which is labelled as not from the web.
 */
object LyricsRoute {
    enum class Via(val label: String, val fromWeb: Boolean) {
        GEMINI_SEARCH("Google Search via Gemini", true),
        GROQ_SEARCH("web search via Groq", true),
        LRCLIB("the LRCLIB lyrics database", true),
        PRINTED("lyrics printed in the video", false),
        MEMORY("the AI's memory, not a web source: check every line", false),
    }

    class Hit<T>(val value: T, val via: Via)

    /** [req] with the instruction to answer without searching and only if the model truly remembers it. */
    fun memoryOf(req: AiRequest) = AiRequest(
        req.system + " You cannot search the web now: answer only from what you truly remember. If you do not remember the song's " +
            "lyrics word for word, reply found=false instead of guessing.",
        req.prompt,
    )

    /** Groq's browser search: server-side web search on a gpt-oss model, one request. */
    fun groqSearch(config: ProviderConfig, req: AiRequest): HttpCall {
        val model = config.model.trim().takeIf { "gpt-oss" in it } ?: "openai/gpt-oss-120b"
        return HttpCall(
            "${config.baseUrl.trim().trimEnd('/')}/chat/completions",
            ProviderCalls.bearer(config.apiKey),
            buildJsonObject {
                put("model", model)
                putJsonArray("messages") {
                    addJsonObject { put("role", "system"); put("content", req.system) }
                    addJsonObject { put("role", "user"); put("content", req.prompt) }
                }
                putJsonArray("tools") { addJsonObject { put("type", "browser_search") } }
                put("tool_choice", "required")
                put("reasoning_effort", "low")
            }.toString(),
        )
    }

    /**
     * Runs the routes. [parse] turns a reply into a result (null = not usable, try the next route); [between] runs after the
     * web searches and before memory. Second value: short notes on what failed, for the user.
     */
    fun <T : Any> search(
        transport: HttpTransport,
        gemini: ProviderConfig?,
        groq: ProviderConfig?,
        req: AiRequest,
        between: (() -> Hit<T>?)? = null,
        memory: Boolean = true,
        parse: (text: String, sources: List<String>) -> T?,
    ): Pair<Hit<T>?, List<String>> {
        val notes = mutableListOf<String>()
        if (gemini != null) {
            val r = GeminiSearch.run(transport, gemini, req)
            val text = r.ok?.let { ProviderCalls.parse(AiProvider.GEMINI, it.body) }
            val hit = text?.let { parse(it, ProviderCalls.groundingSources(r.ok!!.body)) }
            if (hit != null) return Hit(hit, Via.GEMINI_SEARCH) to notes
            notes += if (r.ok == null) r.failure() else "Gemini searched but found no song."
        }
        if (groq != null) {
            val res = runCatching { transport.post(groqSearch(groq, req)) }.getOrNull()
            val text = res?.takeIf { it.code in 200..299 }?.let { ProviderCalls.parse(AiProvider.GROQ, it.body) }
            val hit = text?.let { parse(it, emptyList()) }
            if (hit != null) return Hit(hit, Via.GROQ_SEARCH) to notes
            notes += "Groq web search (${groq.model}): " + (res?.let { if (it.code in 200..299) "found no song" else ProviderCalls.failure(it.code) } ?: "no connection")
        }
        between?.invoke()?.let { return it to notes }
        if (memory && gemini != null) {
            val res = runCatching { transport.post(ProviderCalls.build(gemini, memoryOf(req))) }.getOrNull()
            val text = res?.takeIf { it.code in 200..299 }?.let { ProviderCalls.parse(AiProvider.GEMINI, it.body) }
            text?.let { parse(it, emptyList()) }?.let { return Hit(it, Via.MEMORY) to notes }
            notes += "Gemini (${gemini.model}) from memory: " + (res?.let { if (it.code in 200..299) "does not remember it" else ProviderCalls.failure(it.code) } ?: "no connection")
        }
        return null to notes
    }

    /** LRCLIB (free, no key): the first search hit that has plain lyrics. Null on any failure. */
    fun lrclib(transport: HttpTransport, query: String): LyricsLookup.Found? = runCatching {
        val q = URLEncoder.encode(query.trim().take(120), "UTF-8")
        val res = transport.post(HttpCall("https://lrclib.net/api/search?q=$q", mapOf("User-Agent" to "ITEdit (Android video editor)"), "", method = "GET"))
        if (res.code !in 200..299) return@runCatching null
        val hit = (Json.parseToJsonElement(res.body) as JsonArray).map { it as JsonObject }
            .firstOrNull { it["plainLyrics"]?.jsonPrimitive?.contentOrNull?.isNotBlank() == true } ?: return@runCatching null
        LyricsLookup.Found(
            hit["trackName"]?.jsonPrimitive?.contentOrNull.orEmpty(), hit["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            hit["plainLyrics"]!!.jsonPrimitive.content.trim(),
        )
    }.getOrNull()
}
