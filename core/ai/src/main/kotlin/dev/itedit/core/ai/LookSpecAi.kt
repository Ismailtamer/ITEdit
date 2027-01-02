package dev.itedit.core.ai

import dev.itedit.core.project.PopularLooks
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Base64

/**
 * Describes the look of a video from a few of its frames with the user's own Gemini key (free tier), using only the
 * effects and transitions ITEdit has ([PopularLooks.fromSpec] checks the answer). Anything the video does that ITEdit
 * cannot do yet comes back under "missing" so it can be requested. Pure request building; frames are sent, nothing is stored.
 */
object LookSpecAi {
    private val PROMPT = "These are frames from one video, in order. Describe its visual style so a video editor can recreate it. " +
        "Reply with JSON only: {\"name\": short style name, \"color\": {\"brightness\",\"contrast\",\"saturation\",\"temperature\",\"highlights\",\"shadows\": -1..1, \"vignette\": 0..1}, " +
        "\"effects\": up to 5 of {\"kind\", \"intensity\": 0..1} where kind is one of: ${PopularLooks.effectNames.joinToString()}, " +
        "\"transition\": one of ${PopularLooks.transitionNames.joinToString()} or omitted, " +
        "\"missing\": short plain phrases for things in the video that none of those can do (for example \"animated glowing calligraphy\", \"split-screen stack of two videos\")}. " +
        "Use only the listed names. Do not describe the people."

    fun build(config: ProviderConfig, jpegs: List<ByteArray>): HttpCall = HttpCall(
        "${config.baseUrl.trim().trimEnd('/')}/models/${config.model.trim()}:generateContent",
        mapOf("x-goog-api-key" to config.apiKey.trim()),
        buildJsonObject {
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        jpegs.forEach { j ->
                            addJsonObject { putJsonObject("inline_data") { put("mime_type", "image/jpeg"); put("data", Base64.getEncoder().encodeToString(j)) } }
                        }
                        addJsonObject { put("text", PROMPT) }
                    }
                }
            }
            putJsonObject("generationConfig") { put("responseMimeType", "application/json"); put("temperature", 0) }
        }.toString(),
    )

    /** The model's JSON text, or null. Feed it to [PopularLooks.fromSpec] and [PopularLooks.missing]. */
    fun parse(body: String): String? = ProviderCalls.parse(AiProvider.GEMINI, body)

    fun describe(http: HttpTransport, configs: List<ProviderConfig>, jpegs: List<ByteArray>): String {
        val config = configs.firstOrNull { it.provider == AiProvider.GEMINI && it.apiKey.isNotBlank() }
            ?: throw IllegalStateException("Add a Gemini key in AI tools to describe the video")
        val reply = http.post(build(config, jpegs))
        if (reply.code !in 200..299) throw IllegalStateException("Gemini answered ${reply.code}")
        return parse(reply.body) ?: throw IllegalStateException("Gemini's answer could not be read")
    }
}
