package dev.itedit.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.ArrayDeque
import java.util.Base64

/** What an image engine sent back: the picture itself, or a link to download it from. */
sealed interface ImageReply {
    class Bytes(val data: ByteArray) : ImageReply
    data class Link(val url: String) : ImageReply
}

sealed interface ImageResult {
    data class Ok(val reply: ImageReply, val via: String) : ImageResult
    data class Failed(val message: String) : ImageResult
}

/**
 * AI image and sticker generation. Uses the engines already set up in AI settings that can draw: Gemini (free tier),
 * OpenRouter (free models only), OpenAI-compatible image endpoints (your own key, or an added engine). Pure request
 * building and parsing, so it is unit tested.
 */
object ImageGenAi {

    /** Engines that can draw, in the order they are tried. */
    val PROVIDERS = listOf(AiProvider.GEMINI, AiProvider.OPENROUTER, AiProvider.OPENAI, AiProvider.ADDED)

    /** The image model each engine uses unless the user types another one. OpenRouter has none: free image models change. */
    fun defaultModel(p: AiProvider): String = when (p) {
        AiProvider.GEMINI -> "gemini-2.5-flash-image"
        AiProvider.OPENAI -> "gpt-image-1-mini"
        else -> ""
    }

    /** The prompt sent to the engine. A sticker is one bold subject on plain white so the white can be cut away. */
    fun prompt(user: String, sticker: Boolean): String = user.trim().let {
        if (sticker) "Die-cut sticker illustration of: $it. One centered subject, bold clean outline, flat vivid colors, " +
            "a plain pure white background, no text, no shadow."
        else it
    }

    fun build(config: ProviderConfig, model: String, prompt: String): HttpCall {
        val base = config.baseUrl.trim().trimEnd('/')
        val m = model.trim()
        return when (config.provider) {
            AiProvider.GEMINI -> HttpCall(
                "$base/models/$m:generateContent",
                mapOf("x-goog-api-key" to config.apiKey.trim()),
                buildJsonObject {
                    putJsonArray("contents") {
                        addJsonObject { putJsonArray("parts") { addJsonObject { put("text", prompt) } } }
                    }
                    putJsonObject("generationConfig") { putJsonArray("responseModalities") { add(JsonPrimitive("IMAGE")); add(JsonPrimitive("TEXT")) } }
                }.toString(),
            )
            AiProvider.OPENROUTER -> HttpCall(
                "$base/chat/completions",
                mapOf("Authorization" to "Bearer ${config.apiKey.trim()}", "X-Title" to "ITEdit"),
                buildJsonObject {
                    put("model", m)
                    putJsonArray("modalities") { add(JsonPrimitive("image")); add(JsonPrimitive("text")) }
                    putJsonArray("messages") { addJsonObject { put("role", "user"); put("content", prompt) } }
                }.toString(),
            )
            AiProvider.OPENAI, AiProvider.ADDED -> HttpCall(
                "$base/images/generations",
                ProviderCalls.bearer(config.apiKey),
                buildJsonObject { put("model", m); put("prompt", prompt); put("n", 1); put("size", "1024x1024") }.toString(),
            )
            else -> error("${config.provider} can't draw images")
        }
    }

    fun parse(provider: AiProvider, body: String): ImageReply? = runCatching {
        val root = Json.parseToJsonElement(body).jsonObject
        when (provider) {
            AiProvider.GEMINI -> root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("content")?.jsonObject?.get("parts")?.jsonArray
                ?.firstNotNullOfOrNull { p ->
                    val o = p as? JsonObject
                    (o?.get("inlineData") ?: o?.get("inline_data"))?.jsonObject?.get("data")?.jsonPrimitive?.contentOrNull
                }?.let { ImageReply.Bytes(decode(it)) }
            AiProvider.OPENROUTER -> root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("message")?.jsonObject?.get("images")?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("image_url")?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull?.let(::fromUrl)
            AiProvider.OPENAI, AiProvider.ADDED -> root["data"]?.jsonArray?.firstOrNull()?.jsonObject?.let { d ->
                d["b64_json"]?.jsonPrimitive?.contentOrNull?.let { ImageReply.Bytes(decode(it)) }
                    ?: d["url"]?.jsonPrimitive?.contentOrNull?.let(::fromUrl)
            }
            else -> null
        }
    }.getOrNull()

    private fun fromUrl(url: String): ImageReply? =
        if (url.startsWith("data:")) ImageReply.Bytes(decode(url.substringAfter("base64,")))
        else if (url.startsWith("https://")) ImageReply.Link(url) else null

    private fun decode(b64: String): ByteArray = Base64.getMimeDecoder().decode(b64.trim()).also { require(it.isNotEmpty()) }

    /** Tries each usable engine that can draw until one returns a picture. [models] overrides an engine's image model. */
    fun generate(
        http: HttpTransport, configs: List<ProviderConfig>, prompt: String,
        models: Map<AiProvider, String> = emptyMap(), only: AiProvider? = null,
    ): ImageResult {
        val usable = configs.filter { it.usable && it.provider in PROVIDERS && (only == null || it.provider == only) }
            .sortedBy { PROVIDERS.indexOf(it.provider) }
        if (usable.isEmpty()) return ImageResult.Failed("Turn on Gemini, OpenRouter, OpenAI or an added engine in AI settings first")
        val errors = mutableListOf<String>()
        for (c in usable) {
            val model = models[c.provider]?.takeIf { it.isNotBlank() } ?: c.model.takeIf { c.provider == AiProvider.ADDED && it.isNotBlank() }
                ?: defaultModel(c.provider)
            if (model.isBlank()) { errors += "${c.name}: type an image model name first"; continue }
            if (c.provider == AiProvider.OPENROUTER && !model.endsWith(":free")) { errors += "${c.name}: image model must end in :free"; continue }
            if (c.provider == AiProvider.ADDED) c.problem()?.let { errors += "${c.name}: $it"; continue }
            val reply = try {
                http.post(build(c, model, prompt))
            } catch (e: Exception) {
                errors += "${c.name}: can't connect (${e.javaClass.simpleName})"
                continue
            }
            if (reply.code !in 200..299) { errors += "${c.name}: ${ProviderCalls.failure(reply.code)}"; continue }
            val image = parse(c.provider, reply.body)
            if (image == null) errors += "${c.name}: no picture in the reply" else return ImageResult.Ok(image, c.name)
        }
        return ImageResult.Failed(errors.joinToString("\n"))
    }

    /**
     * Makes the plain background of a sticker transparent: every near-white pixel connected to the picture's edge
     * becomes clear (white inside the subject stays). [argb] is row-major; returns a new array.
     */
    fun removeWhiteBackground(argb: IntArray, w: Int, h: Int, tolerance: Int = 36): IntArray {
        val out = argb.copyOf()
        val seen = BooleanArray(w * h)
        val queue = ArrayDeque<Int>()
        fun near(p: Int) = ((p ushr 16) and 255) >= 255 - tolerance && ((p ushr 8) and 255) >= 255 - tolerance && (p and 255) >= 255 - tolerance
        fun push(i: Int) { if (!seen[i] && near(argb[i])) { seen[i] = true; queue.add(i) } }
        for (x in 0 until w) { push(x); push((h - 1) * w + x) }
        for (y in 0 until h) { push(y * w); push(y * w + w - 1) }
        while (queue.isNotEmpty()) {
            val i = queue.poll()
            out[i] = 0
            val x = i % w
            val y = i / w
            if (x > 0) push(i - 1)
            if (x < w - 1) push(i + 1)
            if (y > 0) push(i - w)
            if (y < h - 1) push(i + w)
        }
        return out
    }
}
