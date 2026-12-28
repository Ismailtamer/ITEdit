package dev.itedit.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.HttpURLConnection
import java.net.URL

/** One POST. [bytes], when set, is sent instead of [body] (multipart uploads); headers may set Content-Type. */
class HttpCall(val url: String, val headers: Map<String, String>, val body: String, val bytes: ByteArray? = null, val method: String = "POST")

data class HttpResponse(val code: Int, val body: String)

/** Sends one JSON POST. Swapped for a fake in tests. */
fun interface HttpTransport {
    fun post(call: HttpCall): HttpResponse
}

/** Plain JDK transport; works on Android and the JVM, no extra library. Call off the main thread. */
class UrlConnectionTransport(private val timeoutMs: Int = 120_000) : HttpTransport {
    override fun post(call: HttpCall): HttpResponse {
        val conn = URL(call.url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = call.method
            conn.connectTimeout = 15_000
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            call.headers.forEach(conn::setRequestProperty)
            if (call.method == "POST") {
                conn.doOutput = true
                conn.outputStream.use { it.write(call.bytes ?: call.body.toByteArray()) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            return HttpResponse(code, stream?.bufferedReader()?.use { it.readText() }.orEmpty())
        } finally {
            conn.disconnect()
        }
    }
}

/** Request building and reply parsing for each provider's HTTP API. Pure, so it is unit tested. */
object ProviderCalls {

    fun build(config: ProviderConfig, req: AiRequest): HttpCall {
        val base = config.baseUrl.trim().trimEnd('/')
        return when (config.provider) {
            AiProvider.GEMINI -> HttpCall(
                "$base/models/${config.model.trim()}:generateContent",
                mapOf("x-goog-api-key" to config.apiKey.trim()),
                buildJsonObject {
                    putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", req.system) } } }
                    putJsonArray("contents") {
                        addJsonObject {
                            put("role", "user")
                            putJsonArray("parts") { addJsonObject { put("text", req.prompt) } }
                        }
                    }
                }.toString(),
            )
            AiProvider.OPENROUTER -> HttpCall(
                "$base/chat/completions",
                mapOf("Authorization" to "Bearer ${config.apiKey.trim()}", "X-Title" to "ITEdit"),
                chatBody(config.model.trim(), req) {}.toString(),
            )
            AiProvider.GROQ, AiProvider.OPENAI, AiProvider.QWEN, AiProvider.XAI, AiProvider.DEEPSEEK, AiProvider.ADDED -> HttpCall(
                "$base/chat/completions",
                bearer(config.apiKey),
                chatBody(config.model.trim(), req) {}.toString(),
            )
            AiProvider.ANTHROPIC -> HttpCall(
                "$base/messages",
                mapOf("x-api-key" to config.apiKey.trim(), "anthropic-version" to "2023-06-01"),
                buildJsonObject {
                    put("model", config.model.trim())
                    put("max_tokens", 16000)
                    put("system", req.system)
                    putJsonArray("messages") { addJsonObject { put("role", "user"); put("content", req.prompt) } }
                }.toString(),
            )
            AiProvider.OLLAMA -> HttpCall(
                "$base/api/chat",
                emptyMap(),
                chatBody(config.model.trim(), req) { put("stream", false) }.toString(),
            )
            AiProvider.CLIPBOARD -> error("The clipboard bridge has no HTTP call")
            AiProvider.COHERE -> error("Cohere is used for speech only")
            AiProvider.TAVILY -> error("Tavily is used for web search only")
        }
    }

    /** Free-tier model that allows Grounding with Google Search (checked against the pricing page 2026-12-26). */
    const val LIVE_SEARCH_MODEL = "gemini-2.5-flash-lite"

    /** A Gemini call with Google Search grounding: the answer comes from a live web search. One request, no streaming. */
    fun geminiSearch(config: ProviderConfig, req: AiRequest, model: String = LIVE_SEARCH_MODEL): HttpCall {
        val base = config.baseUrl.trim().trimEnd('/')
        return HttpCall(
            "$base/models/$model:generateContent",
            mapOf("x-goog-api-key" to config.apiKey.trim()),
            buildJsonObject {
                putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", req.system) } } }
                putJsonArray("contents") { addJsonObject { put("role", "user"); putJsonArray("parts") { addJsonObject { put("text", req.prompt) } } } }
                putJsonArray("tools") { addJsonObject { putJsonObject("google_search") {} } }
            }.toString(),
        )
    }

    /** Web pages a grounded Gemini reply was based on (empty when it did not search). */
    fun groundingSources(body: String): List<String> = runCatching {
        Json.parseToJsonElement(body).jsonObject["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("groundingMetadata")?.jsonObject?.get("groundingChunks")?.jsonArray
            ?.mapNotNull { (it as? JsonObject)?.get("web")?.jsonObject?.get("title")?.jsonPrimitive?.contentOrNull }
            ?.distinct().orEmpty()
    }.getOrDefault(emptyList())

    /** Pages Gemini's search used (title, link), even when its reply declined to give the text. */
    fun groundingLinks(body: String): List<Pair<String, String>> = runCatching {
        Json.parseToJsonElement(body).jsonObject["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("groundingMetadata")?.jsonObject?.get("groundingChunks")?.jsonArray
            ?.mapNotNull {
                val w = (it as? JsonObject)?.get("web")?.jsonObject ?: return@mapNotNull null
                val uri = w["uri"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                (w["title"]?.jsonPrimitive?.contentOrNull ?: uri) to uri
            }?.distinctBy { it.second }.orEmpty()
    }.getOrDefault(emptyList())

    /** Authorization header for [key]; none when blank (self-hosted engines without a key). */
    fun bearer(key: String): Map<String, String> =
        if (key.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer ${key.trim()}")

    private fun chatBody(model: String, req: AiRequest, extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) =
        buildJsonObject {
            put("model", model)
            putJsonArray("messages") {
                addJsonObject { put("role", "system"); put("content", req.system) }
                addJsonObject { put("role", "user"); put("content", req.prompt) }
            }
            extra()
        }

    /** The reply text, or null when the body has none (blocked, empty or unexpected shape). */
    fun parse(provider: AiProvider, body: String): String? = runCatching {
        val root = Json.parseToJsonElement(body).jsonObject
        when (provider) {
            AiProvider.GEMINI -> root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("content")?.jsonObject?.get("parts")?.jsonArray
                ?.mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }
                ?.joinToString("")
            // Only text blocks count; a refusal has none and comes out as an empty reply.
            AiProvider.ANTHROPIC -> root["content"]?.jsonArray
                ?.mapNotNull { (it as? JsonObject)?.takeIf { b -> b["type"]?.jsonPrimitive?.contentOrNull == "text" }?.get("text")?.jsonPrimitive?.contentOrNull }
                ?.joinToString("")
            AiProvider.OPENROUTER, AiProvider.GROQ, AiProvider.OPENAI, AiProvider.QWEN, AiProvider.XAI, AiProvider.DEEPSEEK,
            AiProvider.ADDED -> root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
            AiProvider.OLLAMA -> root["message"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
            AiProvider.CLIPBOARD, AiProvider.COHERE, AiProvider.TAVILY -> null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /** A short reason for a failed call, in plain words. Never includes the key or the request. */
    fun failure(code: Int): String = when (code) {
        400 -> "request rejected (check the model name)"
        401, 403 -> "key rejected"
        404 -> "model or address not found"
        429 -> "free limit reached, try again later"
        in 500..599 -> "service error ($code)"
        else -> "HTTP $code"
    }
}

/** Text the user copies into the Claude app; the reply is pasted back and checked like any other reply. */
object ClipboardBridge {
    fun prompt(req: AiRequest): String = "${req.system}\n\n${req.prompt}"
}

/**
 * BYOK router (P3-02): tries each usable provider in order and returns the first reply. A failing provider
 * (bad key, free limit, offline) falls through to the next. The clipboard bridge ends the chain when enabled.
 */
class AiRouter(private val http: HttpTransport) {

    /**
     * [only], when set, limits the chain to that provider (the user picked one engine for this job). [order], when set,
     * tries providers in that order instead of the settings order (e.g. [BEST_FOR_ARABIC]); providers not in it are
     * skipped.
     */
    fun complete(configs: List<ProviderConfig>, req: AiRequest, only: AiProvider? = null, order: List<AiProvider>? = null): AiResult {
        val usable = configs.filter { it.usable && it.provider.chat && (only == null || it.provider == only) }
            .let { list -> if (order == null) list else list.filter { it.provider in order }.sortedBy { order.indexOf(it.provider) } }
        if (usable.isEmpty()) return AiResult.Failed(only?.let { "Turn on ${it.label} in AI settings first" } ?: "Turn on an AI provider in AI settings first")
        val errors = mutableListOf<String>()
        for (c in usable) {
            if (c.provider == AiProvider.CLIPBOARD) return AiResult.Clipboard(ClipboardBridge.prompt(req))
            c.problem()?.let { errors += "${c.name}: $it"; continue }
            val reply = try {
                http.post(ProviderCalls.build(c, req))
            } catch (e: Exception) {
                errors += "${c.name}: can't connect (${e.javaClass.simpleName})"
                continue
            }
            if (reply.code !in 200..299) {
                errors += "${c.name}: ${ProviderCalls.failure(reply.code)}"
                continue
            }
            val text = ProviderCalls.parse(c.provider, reply.body)
            if (text == null) errors += "${c.name}: empty reply" else return AiResult.Ok(text, c.provider, c.name)
        }
        return AiResult.Failed(errors.joinToString("\n"))
    }

    companion object {
        /**
         * "Best for Arabic": strongest Arabic and dialect translators first, free before paid where they are close.
         * Gemini (free) leads; Claude, OpenAI and Grok are the strongest paid ones; Qwen and DeepSeek next; Jais on
         * Ollama is the best free open model for dialects; the rest are fallbacks. Paid ones only run if turned on.
         */
        val BEST_FOR_ARABIC = listOf(
            AiProvider.GEMINI, AiProvider.ANTHROPIC, AiProvider.OPENAI, AiProvider.XAI, AiProvider.QWEN, AiProvider.DEEPSEEK,
            AiProvider.OLLAMA, AiProvider.ADDED, AiProvider.OPENROUTER, AiProvider.GROQ, AiProvider.CLIPBOARD,
        )
    }
}
