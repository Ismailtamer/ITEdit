package dev.itedit.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Gemini calls with Google Search that survive model renames: a hard-coded model id can answer 404 for a new key
 * (Google limits retired models to accounts that used them), so on 404/400 the key's own model list is asked and
 * the best Flash-Lite or Flash that can generate is tried instead.
 */
object GeminiSearch {
    /**
     * Free web search exists only on Gemini 2.5 Flash and Flash-Lite (500 a day shared, pricing page 2026-12-27); Gemini 3 models
     * list it as "Not available" on the free tier and charge after 5,000 a month on a billed key. Google also limits the
     * 2.5 models to accounts that used them before, so a new key can get a 404 on them.
     */
    val FREE_SEARCH_MODELS = listOf("gemini-2.5-flash-lite", "gemini-2.5-flash")

    class Result(val response: HttpResponse?, val model: String, val tried: List<String>, val skipped: Boolean = false) {
        val ok: HttpResponse? get() = response?.takeIf { it.code in 200..299 }

        /** Plain words for the user: which engine and models failed, and what to do. */
        fun failure(): String {
            if (skipped) return "Gemini web search skipped: it failed a moment ago for this key (it is tried again later)."
            val r = response ?: return "Gemini: no connection. Check the internet and try again."
            if (r.code == 429) return "Gemini web search: the key's free limit is reached for now (tried ${tried.joinToString()})."
            if (r.code == 401) return "Gemini: the key was rejected. Re-enter it in AI > Engines (a key from aistudio.google.com/apikey)."
            return "Gemini web search failed on every model this key offers (tried ${tried.joinToString()}; last answer: ${ProviderCalls.failure(r.code)}). " +
                "Google gives free web search only on Gemini 2.5 models, which newer keys often can't use; Gemini 3 models need billing turned on in Google AI Studio. " +
                "You can still paste the lyrics yourself."
        }
    }

    /** The key's models that can generate text, best first for a cheap grounded search: newest Flash-Lite, then newest Flash. */
    fun candidates(modelsBody: String): List<String> = runCatching {
        val names = Json.parseToJsonElement(modelsBody).jsonObject["models"]!!.jsonArray.mapNotNull { m ->
            val o = m.jsonObject
            val methods = o["supportedGenerationMethods"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            o["name"]?.jsonPrimitive?.contentOrNull?.removePrefix("models/")?.takeIf { "generateContent" in methods }
        }
        val text = names.filter { n -> n.startsWith("gemini") && listOf("image", "tts", "live", "audio", "embedding", "robotics", "computer", "preview", "exp", "thinking", "latest").none { it in n } }
        fun version(n: String) = Regex("""gemini-(\d+)(?:\.(\d+))?""").find(n)?.destructured?.let { (a, b) -> a.toInt() * 100 + (b.ifEmpty { "0" }.toInt()) } ?: 0
        text.filter { "flash-lite" in it }.sortedByDescending(::version) + text.filter { "flash" in it && "lite" !in it }.sortedByDescending(::version)
    }.getOrDefault(emptyList())

    private val RETRY = setOf(400, 403, 404, 429)

    /** Keys whose web search failed on every model, and until when (ms) not to try again: saves five failing calls per search. */
    private val blockedUntil = java.util.concurrent.ConcurrentHashMap<Int, Long>()
    var clock: () -> Long = System::currentTimeMillis

    internal fun resetBlocks() = blockedUntil.clear()

    /** Searches with the free 2.5 models, then the key's own newest Flash-Lite and Flash (at most [maxTries] calls in all). */
    fun run(transport: HttpTransport, config: ProviderConfig, req: AiRequest, maxTries: Int = 5): Result {
        val id = config.apiKey.trim().hashCode()
        if ((blockedUntil[id] ?: 0L) > clock()) return Result(null, FREE_SEARCH_MODELS.first(), emptyList(), skipped = true)
        val tried = mutableListOf<String>()
        var last: HttpResponse? = null
        var model = FREE_SEARCH_MODELS.first()
        fun attempt(m: String): Boolean {
            tried += m; model = m
            last = runCatching { transport.post(ProviderCalls.geminiSearch(config, req, m)) }.getOrNull()
            return last == null || last!!.code !in RETRY
        }
        for (m in FREE_SEARCH_MODELS) if (attempt(m)) return Result(last, model, tried)
        val listing = runCatching {
            transport.post(HttpCall("${config.baseUrl.trim().trimEnd('/')}/models?pageSize=200", mapOf("x-goog-api-key" to config.apiKey.trim()), "", method = "GET"))
        }.getOrNull()?.takeIf { it.code in 200..299 }?.let { candidates(it.body) }.orEmpty()
        for (m in listing.filter { it !in tried }.take(maxTries - tried.size)) if (attempt(m)) return Result(last, model, tried)
        // Everything failed: a quota answer clears soon, anything else (no access, no free search) is stable for hours.
        if (last != null) blockedUntil[id] = clock() + if (last!!.code == 429) 10 * 60_000L else 6 * 3_600_000L
        return Result(last, model, tried)
    }

    /**
     * A plain (no search) reply from the key's own models: [config]'s model first, then up to two it lists. A 5xx is retried
     * once after a short wait. Null when nothing answered.
     */
    fun plain(transport: HttpTransport, config: ProviderConfig, req: AiRequest, wait: (Long) -> Unit = Thread::sleep): HttpResponse? {
        var res: HttpResponse? = null
        fun ask(model: String): Boolean {
            repeat(2) { n ->
                res = runCatching { transport.post(ProviderCalls.build(config.copy(model = model), req)) }.getOrNull()
                val code = res?.code ?: return false
                if (code in 200..299) return true
                if (code < 500) return false
                if (n == 0) wait(1_500)
            }
            return false
        }
        if (ask(config.model)) return res
        val listing = runCatching {
            transport.post(HttpCall("${config.baseUrl.trim().trimEnd('/')}/models?pageSize=200", mapOf("x-goog-api-key" to config.apiKey.trim()), "", method = "GET"))
        }.getOrNull()?.takeIf { it.code in 200..299 }?.let { candidates(it.body) }.orEmpty()
        for (m in listing.filter { it != config.model }.take(2)) if (ask(m)) return res
        return res
    }
}
