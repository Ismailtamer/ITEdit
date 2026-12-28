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
        TAVILY("Tavily web search, read by a free AI engine", true),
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

    class Page(val title: String, val url: String, val text: String)

    /** One Tavily search: up to five pages with their text (docs.tavily.com; 1 credit per basic search). */
    fun tavilySearch(config: ProviderConfig, query: String): HttpCall = HttpCall(
        "${config.baseUrl.trim().trimEnd('/')}/search",
        mapOf("Authorization" to "Bearer ${config.apiKey.trim()}"),
        buildJsonObject {
            put("query", query.trim().take(300))
            put("search_depth", "basic")
            put("max_results", 5)
            put("include_raw_content", true)
        }.toString(),
    )

    fun parseTavily(body: String): List<Page> = runCatching {
        Json.parseToJsonElement(body).jsonObject["results"]!!.jsonArray.mapNotNull { r ->
            val o = r as? JsonObject ?: return@mapNotNull null
            fun f(k: String) = o[k]?.jsonPrimitive?.contentOrNull.orEmpty()
            val text = f("raw_content").ifBlank { f("content") }.trim()
            if (text.isEmpty()) null else Page(f("title"), f("url"), text.take(6_000))
        }
    }.getOrDefault(emptyList())

    /** The task for the reading engine: [req] plus the pages as the only allowed source. */
    fun readerRequest(req: AiRequest, pages: List<Page>) = AiRequest(
        req.system + " Use ONLY the web pages below as your source: copy the text from the page that is the right one, and say found=false " +
            "if none of them contains it.",
        req.prompt + "\n\nPAGES:\n" + pages.mapIndexed { i, p -> "[${i + 1}] ${p.title} (${p.url})\n${p.text}" }.joinToString("\n\n"),
    )

    /** One sentence for the user and the next step; the per-route [notes] go behind a Details tap. */
    fun plainMiss(listenOffered: Boolean): String =
        "I couldn't find these lyrics with the free web routes." +
            (if (listenOffered) " Let Gemini listen to the clip, or ask in the Gemini app." else " Try \"Ask in Gemini app\", or paste the lyrics yourself.")

    /** A ready-made question to paste into the Gemini app (for a Google AI plan), with what is known about the clip. */
    fun appQuestion(hint: String, heard: String, speech: Boolean = false): String =
        (if (speech) "Find the published transcript of the speech in my video and reply with only the text, one sentence per line, in the original "
        else "Find the published lyrics of the song in my video and reply with only the lyrics, one sung line per line, in the original ") +
            "language and spelling, without commentary or translation. If you are not sure which one it is, say so instead of guessing." +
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
        tavily: ProviderConfig? = null,
        readers: List<ProviderConfig> = emptyList(),
        query: String = "",
        links: MutableList<Pair<String, String>>? = null,
        budgetMs: Long = 45_000,
        onStep: (String) -> Unit = {},
        parse: (text: String, sources: List<String>) -> T?,
    ): Pair<Hit<T>?, List<String>> {
        val notes = mutableListOf<String>()
        val end = System.currentTimeMillis() + budgetMs
        var late = false
        /** True once the time budget is spent: no new route starts, and the notes say so once. */
        fun out(): Boolean {
            if (!late && System.currentTimeMillis() > end) { late = true; notes += "Stopped after ${budgetMs / 1000} s: the remaining routes were skipped." }
            return late
        }
        if (gemini != null) {
            onStep("Gemini web search")
            val r = GeminiSearch.run(transport, gemini, req, maxTries = 3)
            r.ok?.let { links?.addAll(ProviderCalls.groundingLinks(it.body)) }
            val text = r.ok?.let { ProviderCalls.parse(AiProvider.GEMINI, it.body) }
            val hit = text?.let { parse(it, ProviderCalls.groundingSources(r.ok!!.body)) }
            if (hit != null) return Hit(hit, Via.GEMINI_SEARCH) to notes
            notes += if (r.ok == null) r.failure() else "Gemini searched but found no song."
        }
        if (groq != null && !out()) {
            onStep("Groq web search")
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
        if (tavily != null && readers.isNotEmpty() && query.isNotBlank() && !out()) {
            onStep("Tavily web search")
            val res = runCatching { transport.post(tavilySearch(tavily, query)) }.getOrNull()
            val pages = res?.takeIf { it.code in 200..299 }?.let { parseTavily(it.body) }.orEmpty()
            links?.addAll(pages.filter { it.url.isNotBlank() }.map { it.title.ifBlank { it.url } to it.url })
            if (pages.isEmpty()) {
                notes += "Tavily search: " + (res?.let { if (it.code in 200..299) "no pages found" else "HTTP ${it.code} ${errorText(it.body)}".trim() } ?: "no connection")
            } else {
                // The first free engine that answers reads the pages; the clipboard bridge can't, so it is left out.
                val read = AiRouter(transport).complete(readers.filter { it.provider != AiProvider.CLIPBOARD }, readerRequest(req, pages))
                val hit = (read as? AiResult.Ok)?.let { parse(it.text, pages.map { p -> p.url }) }
                if (hit != null) return Hit(hit, Via.TAVILY) to notes
                notes += "Tavily pages read by an AI engine: " + ((read as? AiResult.Failed)?.message?.lineSequence()?.firstOrNull() ?: "no match in the pages")
            }
        }
        if (!out()) onStep("Lyrics database")
        if (!late) between?.invoke()?.let { return it to notes }
        if (memory && gemini != null && !out()) {
            onStep("Gemini from memory")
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
    fun lrclib(transport: HttpTransport, query: String, clues: List<String> = emptyList()): LyricsLookup.Found? {
        val all = lrclibAll(transport, query)
        val best = LyricsMatch.best(clues, all) ?: return null
        return best.copy(others = LyricsMatch.others(clues, all, best))
    }

    /** Every usable LRCLIB entry for [query] (up to ten); empty on any failure. */
    fun lrclibAll(transport: HttpTransport, query: String): List<LyricsLookup.Found> = runCatching {
        val q = URLEncoder.encode(query.trim().take(120), "UTF-8")
        val res = transport.post(HttpCall("https://lrclib.net/api/search?q=$q", mapOf("User-Agent" to "ITEdit (Android video editor)"), "", method = "GET"))
        if (res.code !in 200..299) return@runCatching emptyList()
        (Json.parseToJsonElement(res.body) as JsonArray).map { it as JsonObject }.take(10).mapNotNull { o ->
            val lyrics = o["plainLyrics"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (lyrics.isEmpty()) null else LyricsLookup.Found(
                o["trackName"]?.jsonPrimitive?.contentOrNull.orEmpty(), o["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty(), lyrics,
            )
        }
    }.getOrDefault(emptyList())
}
