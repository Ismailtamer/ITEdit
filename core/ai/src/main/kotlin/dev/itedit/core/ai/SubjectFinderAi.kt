package dev.itedit.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Base64

/**
 * Names the people and objects in a picture with the user's own Gemini key (free tier), so they can be offered as
 * tappable candidates in the subject picker. Gemini only returns a rough box per thing; the on-device
 * [dev.itedit.core.project.ObjectSelect] turns it into a precise outline. Pure request building and parsing.
 */
object SubjectFinderAi {
    /** A thing found in the picture: [label] and its rough box, 0..1 of the picture, y down. */
    data class Candidate(val label: String, val x0: Float, val y0: Float, val x1: Float, val y1: Float)

    private const val PROMPT = "Detect the distinct people and the main objects in this picture that someone might want to cut out. " +
        "Return a JSON array of at most 8 items {\"label\": short name, \"box_2d\": [ymin, xmin, ymax, xmax]} with " +
        "coordinates from 0 to 1000. Return [] if there is nothing clear."

    fun build(config: ProviderConfig, jpeg: ByteArray, instructions: String? = null): HttpCall = HttpCall(
        "${config.baseUrl.trim().trimEnd('/')}/models/${config.model.trim()}:generateContent",
        mapOf("x-goog-api-key" to config.apiKey.trim()),
        buildJsonObject {
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        addJsonObject {
                            putJsonObject("inline_data") {
                                put("mime_type", "image/jpeg")
                                put("data", Base64.getEncoder().encodeToString(jpeg))
                            }
                        }
                        addJsonObject { put("text", PROMPT + (instructions?.let { " $it" } ?: "")) }
                    }
                }
            }
            putJsonObject("generationConfig") {
                put("responseMimeType", "application/json")
                put("temperature", 0)
            }
        }.toString(),
    )

    fun parse(body: String): List<Candidate>? {
        val text = ProviderCalls.parse(AiProvider.GEMINI, body) ?: return null
        return runCatching {
            val json = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            Json.parseToJsonElement(json).jsonArray.mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                val b = o["box_2d"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull?.toFloatOrNull() }
                if (b == null || b.size != 4) return@mapNotNull null
                val (y0, x0, y1, x1) = b.map { (it / 1000f).coerceIn(0f, 1f) }
                if (x1 - x0 < 0.03f || y1 - y0 < 0.03f) return@mapNotNull null
                Candidate(o["label"]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null } ?: "Object", minOf(x0, x1), minOf(y0, y1), maxOf(x0, x1), maxOf(y0, y1))
            }.take(8)
        }.getOrNull()
    }

    /** Asks Gemini (the first enabled Gemini config with a key). Throws with a plain reason. */
    fun find(http: HttpTransport, configs: List<ProviderConfig>, jpeg: ByteArray): List<Candidate> {
        val config = configs.firstOrNull { it.provider == AiProvider.GEMINI && it.apiKey.isNotBlank() }
            ?: throw IllegalStateException("Add a Gemini key in AI tools to find things automatically")
        val reply = http.post(build(config, jpeg))
        if (reply.code !in 200..299) throw IllegalStateException("Gemini answered ${reply.code}")
        return parse(reply.body) ?: throw IllegalStateException("Gemini's answer could not be read")
    }
}
