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
        CLIPBOARD("the Gemini app, pasted by you", false),
    }

    class Hit<T>(val value: T, val via: Via)

    /** [req] with the instruction to answer without searching and only if the model truly remembers it. */
    fun memoryOf(req: AiRequest) = AiRequest(
        req.system + " You cannot search the web now: answer only from what you truly remember. If you do not remember the song's " +
            "lyrics word for word, reply found=false instead of guessing.",
        req.prompt,
    )

    /** The provider's own error message from a failed reply body (Gemini and OpenAI-style), shortened; empty when none. */
    fun errorText(body: String): String = runCatching {
        val e = Json.parseToJsonElement(body).jsonObject["error"]
        (e as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull ?: e?.jsonPrimitive?.contentOrNull
    }.getOrNull()?.replace(Regex("\\s+"), " ")?.take(240).orEmpty()

    /** One sentence for the user and the next step; the per-route [notes] go behind a Details tap. */
    fun plainMiss(listenOffered: Boolean): String =
        "I couldn't find these lyrics with the free web routes." +
            (if (listenOffered) " Let Gemini listen to the clip, or ask in the Gemini app." else " Try \"Ask in Gemini app\", or paste the lyrics yourself.")

    /** A ready-made question to paste into the Gemini app (for a Google AI plan), with what is known about the clip. */
    fun appQuestion(hint: String, heard: String): String =
        "Find the published lyrics of the song in my video and reply with only the lyrics, one sung line per line, in the original " +
            "language and spelling, without commentary or translation. If you are not sure which song it is, say so instead of guessing." +
            listOfNotNull(
                hint.trim().takeIf { it.isNotEmpty() }?.let { "\nWhat I know: $it" },
                heard.trim().takeIf { it.isNotEmpty() }?.let { "\nSpeech recognition heard this (may be wrong): ${it.take(600)}" },
            ).joinToString("")

    /** Groq's browser search: server-side web search on a gpt-oss model, one request. */
    fun groqSearch(config: ProviderConfig, req: AiRequest, minimal: Boolean = false): HttpCall {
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
                if (!minimal) { put("tool_choice", "required"); put("reasoning_effort", "low") }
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
            var res = runCatching { transport.post(groqSearch(groq, req)) }.getOrNull()
            // A 400 may be the optional fields (tool_choice, reasoning_effort): retry once with the bare tool request.
            if (res?.code == 400) res = runCatching { transport.post(groqSearch(groq, req, minimal = true)) }.getOrNull() ?: res
            val text = res?.takeIf { it.code in 200..299 }?.let { ProviderCalls.parse(AiProvider.GROQ, it.body) }
            val hit = text?.let { parse(it, emptyList()) }
            if (hit != null) return Hit(hit, Via.GROQ_SEARCH) to notes
            notes += "Groq web search (${groq.model}): " + (res?.let {
                if (it.code in 200..299) "found no song" else "HTTP ${it.code} ${errorText(it.body)}".trim()
            } ?: "no connection")
        }
        between?.invoke()?.let { return it to notes }
        if (memory && gemini != null) {
            val res = GeminiSearch.plain(transport, gemini, memoryOf(req))
            val text = res?.takeIf { it.code in 200..299 }?.let { ProviderCalls.parse(AiProvider.GEMINI, it.body) }
            text?.let { parse(it, emptyList()) }?.let { return Hit(it, Via.MEMORY) to notes }
            notes += "Gemini from memory: " + (res?.let { if (it.code in 200..299) "does not remember it" else "HTTP ${it.code} ${errorText(it.body)}".trim() } ?: "no connection")
        }
        return null to notes
    }

    /**
     * LRCLIB (free, no key): looks at up to ten search hits and keeps the one whose lyrics fit [clues] (see [LyricsMatch]); an
     * entry with the right title but another song's text is rejected. Null on any failure or when nothing fits.
     */
    fun lrclib(transport: HttpTransport, query: String, clues: List<String> = emptyList()): LyricsLookup.Found? = runCatching {
        val q = URLEncoder.encode(query.trim().take(120), "UTF-8")
        val res = transport.post(HttpCall("https://lrclib.net/api/search?q=$q", mapOf("User-Agent" to "ITEdit (Android video editor)"), "", method = "GET"))
        if (res.code !in 200..299) return@runCatching null
        val found = (Json.parseToJsonElement(res.body) as JsonArray).map { it as JsonObject }.take(10).mapNotNull { o ->
            val lyrics = o["plainLyrics"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (lyrics.isEmpty()) null else LyricsLookup.Found(
                o["trackName"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty(), lyrics,
            )
        }
        LyricsMatch.best(clues, found)
    }.getOrNull()
}
