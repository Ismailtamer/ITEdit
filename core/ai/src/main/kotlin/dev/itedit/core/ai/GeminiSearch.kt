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
    class Result(val response: HttpResponse?, val model: String, val tried: List<String>) {
        val ok: HttpResponse? get() = response?.takeIf { it.code in 200..299 }

        /** Plain words for the user: which engine and model failed, and what to do. */
        fun failure(): String {
            val r = response ?: return "Gemini: no connection. Check the internet and try again."
            val why = when (r.code) {
                401, 403 -> "the key was rejected. Re-enter it in AI > Engines (a key from aistudio.google.com/apikey)"
                429 -> "the free limit is reached. Try again later"
                404, 400 -> "no model this key can use for web search was found (tried ${tried.joinToString()}). Open AI > Engines > Gemini and pick another model"
                else -> ProviderCalls.failure(r.code)
            }
            return "Gemini ($model): $why."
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

    /** Searches with [first], then on 404/400 with models the key lists (at most three more). */
    fun run(transport: HttpTransport, config: ProviderConfig, req: AiRequest, first: String = ProviderCalls.LIVE_SEARCH_MODEL): Result {
        val tried = mutableListOf<String>()
        fun attempt(model: String): HttpResponse? {
            tried += model
            return runCatching { transport.post(ProviderCalls.geminiSearch(config, req, model)) }.getOrNull()
        }
        var model = first
        var res = attempt(model)
        if (res != null && res.code !in setOf(404, 400)) return Result(res, model, tried)
        val listing = runCatching {
            transport.post(HttpCall("${config.baseUrl.trim().trimEnd('/')}/models?pageSize=200", mapOf("x-goog-api-key" to config.apiKey.trim()), "", method = "GET"))
        }.getOrNull()?.takeIf { it.code in 200..299 }?.let { candidates(it.body) }.orEmpty()
        for (m in listing.filter { it !in tried }.take(3)) {
            model = m
            res = attempt(m)
            if (res != null && res.code !in setOf(404, 400)) return Result(res, m, tried)
        }
        return Result(res, model, tried)
    }
}
