package dev.itedit.core.ai

import dev.itedit.core.project.Transcripts
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.math.roundToInt

/**
 * Caption engines (P3-01c). Whisper on the phone is the default; Gemini and Groq are free-tier cloud options with
 * the user's own key, used only after an explicit tap. Each returns [Transcripts.Segment]s timed from the start of
 * the audio sent, so they plug into the same caption pipeline as offline Whisper.
 */
enum class SpeechEngine(val label: String, val provider: AiProvider?, val canTranslate: Boolean = true) {
    WHISPER_LOCAL("Whisper · on this phone", null),
    /** Android's own Google speech model through ML Kit GenAI: no key, no upload; needs a chosen language. */
    GOOGLE_LOCAL("Google · on this phone", null, canTranslate = false),
    GROQ("Whisper · online (Groq, free)", AiProvider.GROQ),
    COHERE("Transcribe 2.0 Nano · online (Cohere, free trial)", AiProvider.COHERE, canTranslate = false),
    GEMINI("Gemini · online (free tier)", AiProvider.GEMINI),
}

object SpeechToText {

    /** Encoded audio upload payload (e.g. compressed AAC/M4A or fallback 16-bit mono WAV). */
    data class AudioPayload(val bytes: ByteArray, val mimeType: String, val filename: String) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is AudioPayload) return false
            return bytes.contentEquals(other.bytes) && mimeType == other.mimeType && filename == other.filename
        }

        override fun hashCode(): Int {
            var result = bytes.contentHashCode()
            result = 31 * result + mimeType.hashCode()
            result = 31 * result + filename.hashCode()
            return result
        }
    }

    /** Seconds of audio per cloud request: 16 kHz mono WAV stays under the services' upload limits. */
    const val CLOUD_WINDOW_S = 240

    const val GROQ_MODEL = "whisper-large-v3-turbo"

    /** Turbo can't translate; the full model can. */
    const val GROQ_TRANSLATE_MODEL = "whisper-large-v3"

    /** True when [pcm] holds at least half a second of audio; skips silent/empty windows before encoding or upload. */
    fun hasEnoughSpeech(pcm: FloatArray, sampleRate: Int = Transcripts.WHISPER_RATE): Boolean =
        sampleRate > 0 && pcm.size >= sampleRate / 2

    /** 16-bit PCM WAV of mono [pcm] samples in -1..1. */
    fun wav(pcm: FloatArray, sampleRate: Int = Transcripts.WHISPER_RATE): ByteArray {
        val data = pcm.size * 2
        val buf = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray()).putInt(36 + data).put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(sampleRate).putInt(sampleRate * 2)
            .putShort(2).putShort(16)
        buf.put("data".toByteArray()).putInt(data)
        for (s in pcm) buf.putShort((s.coerceIn(-1f, 1f) * Short.MAX_VALUE).roundToInt().toShort())
        return buf.array()
    }

    // ---- Groq (OpenAI-compatible transcription) ------------------------------------------------------------

    /**
     * OpenAI-style transcription upload: Groq Whisper, or Cohere Transcribe when [config] is Cohere's (its model
     * comes from the settings, defaulting to Transcribe 2.0 Nano, and it takes "auto" as a language).
     */
    fun groqCall(config: ProviderConfig, wav: ByteArray, language: String, translate: Boolean, prompt: String? = null): HttpCall =
        groqCall(config, AudioPayload(wav, "audio/wav", "audio.wav"), language, translate, prompt)

    fun groqCall(config: ProviderConfig, payload: AudioPayload, language: String, translate: Boolean, prompt: String? = null): HttpCall {
        val cohere = config.provider == AiProvider.COHERE
        val fields = buildList {
            add("model" to if (cohere) config.model.trim() else if (translate) GROQ_TRANSLATE_MODEL else GROQ_MODEL)
            add("response_format" to "verbose_json")
            if (!translate) {
                if (!cohere) add("timestamp_granularities[]" to "segment")
                add("timestamp_granularities[]" to "word")
                if (cohere) add("language" to language.ifBlank { "auto" })
                else if (language != "auto" && language.isNotBlank()) add("language" to language)
            }
            if (!prompt.isNullOrBlank() && !cohere) add("prompt" to prompt)
        }
        val path = if (translate) "audio/translations" else "audio/transcriptions"
        return upload("${config.baseUrl.trim().trimEnd('/')}/$path", ProviderCalls.bearer(config.apiKey), fields, payload)
    }

    /** One multipart POST of [fields] plus audio bytes as "file": the OpenAI-style transcription upload. */
    fun upload(
        url: String,
        headers: Map<String, String>,
        fields: List<Pair<String, String>>,
        wav: ByteArray,
        filename: String = "audio.wav",
        mimeType: String = "audio/wav",
    ): HttpCall {
        val boundary = "itedit-${System.nanoTime()}"
        val out = ByteArrayOutputStream()
        fun w(s: String) = out.write(s.toByteArray())
        for ((k, v) in fields) w("--$boundary\r\nContent-Disposition: form-data; name=\"$k\"\r\n\r\n$v\r\n")
        w("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$filename\"\r\nContent-Type: $mimeType\r\n\r\n")
        out.write(wav)
        w("\r\n--$boundary--\r\n")
        return HttpCall(url, headers + ("Content-Type" to "multipart/form-data; boundary=$boundary"), "", out.toByteArray())
    }

    fun upload(url: String, headers: Map<String, String>, fields: List<Pair<String, String>>, payload: AudioPayload): HttpCall =
        upload(url, headers, fields, payload.bytes, payload.filename, payload.mimeType)

    /** verbose_json: segments with start/end seconds; top-level words, attached to the segment they fall in. */
    fun parseGroq(body: String): List<Transcripts.Segment>? = runCatching {
        val root = Json.parseToJsonElement(body).jsonObject
        val language = root["language"]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
        val words = (root["words"] as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val text = o["word"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            // Leading space like whisper.cpp words: captions join words as they are.
            if (text.isEmpty()) null else Transcripts.Word(ms(o["start"]), ms(o["end"]), " $text")
        }
        val segments = (root["segments"] as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val start = ms(o["start"])
            val end = maxOf(start, ms(o["end"]))
            val text = o["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (text.isEmpty()) null
            else Transcripts.Segment(start, end, text, words.filter { it.startMs >= start && it.startMs < end }, language)
        }
        // Services that send words but no segments: one segment; captions split it at sentence ends anyway.
        if (segments.isNotEmpty() || words.isEmpty()) segments
        else listOf(Transcripts.Segment(words.first().startMs, words.last().endMs, words.joinToString("") { it.text }.trim(), words, language))
    }.getOrNull()

    // ---- Gemini (audio understanding, JSON reply) ----------------------------------------------------------

    fun geminiCall(config: ProviderConfig, wav: ByteArray, language: String, translate: Boolean, speakers: Boolean = false, instructions: String? = null): HttpCall =
        geminiCall(config, AudioPayload(wav, "audio/wav", "audio.wav"), language, translate, speakers, instructions)

    fun geminiCall(config: ProviderConfig, payload: AudioPayload, language: String, translate: Boolean, speakers: Boolean = false, instructions: String? = null): HttpCall {
        val lang = when {
            translate -> "Translate the speech into English."
            language == "auto" || language.isBlank() ->
                "The speech may switch between languages: write each phrase in the language it is spoken in, never translate."
            else -> "The speech is in language code \"$language\"; write it in that language."
        }
        val fields = "\"start\": seconds, \"end\": seconds, \"text\": string, \"language\": ISO 639-1 code" +
            if (speakers) ", \"speaker\": number" else ""
        val who = if (speakers) " Number the speakers 1, 2, 3 in order of first speaking; the same voice keeps its number." else ""
        val prompt = "Transcribe the speech in this audio as captions. $lang Return a JSON array of objects " +
            "{$fields}, one per spoken phrase of at most two short lines and one speaker, in time order, timed from " +
            "the start of the audio.$who Return [] if nobody speaks." + (instructions?.let { " $it" } ?: "")
        val body = buildJsonObject {
            putJsonArray("contents") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        addJsonObject {
                            putJsonObject("inline_data") {
                                put("mime_type", payload.mimeType)
                                put("data", Base64.getEncoder().encodeToString(payload.bytes))
                            }
                        }
                        addJsonObject { put("text", prompt) }
                    }
                }
            }
            putJsonObject("generationConfig") {
                put("responseMimeType", "application/json")
                put("temperature", 0)
            }
        }.toString()
        return HttpCall(
            "${config.baseUrl.trim().trimEnd('/')}/models/${config.model.trim()}:generateContent",
            mapOf("x-goog-api-key" to config.apiKey.trim()),
            body,
        )
    }

    fun parseGemini(body: String, windowMs: Long): List<Transcripts.Segment>? {
        val text = ProviderCalls.parse(AiProvider.GEMINI, body) ?: return null
        return runCatching {
            val json = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            Json.parseToJsonElement(json).jsonArray.mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                val start = ms(o["start"]).coerceIn(0, windowMs)
                val end = ms(o["end"]).coerceIn(start, windowMs)
                val t = o["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val lang = o["language"]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
                val who = o["speaker"]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
                    ?.let { if (it.all(Char::isDigit)) "Speaker $it" else it }
                if (t.isEmpty() || end <= start) null else Transcripts.Segment(start, end, t, emptyList(), lang, who)
            }.sortedBy { it.startMs }
        }.getOrNull()
    }

    /**
     * Sends one window to [engine]. Returns segments, or throws [IllegalStateException] with a plain reason.
     * [windowMs] is the audio length, used to clamp times from engines that estimate them.
     */
    fun transcribe(
        http: HttpTransport,
        engine: SpeechEngine,
        config: ProviderConfig,
        pcm: FloatArray,
        language: String,
        translate: Boolean,
        prompt: String? = null,
        speakers: Boolean = false,
        /** The user's saved notes for engines that follow instructions (Gemini); see [Instructions.forSpeechAi]. */
        instructions: String? = null,
        /** Optional pre-encoded audio (e.g. AAC/M4A); defaults to 16-bit mono WAV of [pcm] when null. */
        payload: AudioPayload? = null,
    ): List<Transcripts.Segment> {
        if (config.apiKey.isBlank()) throw IllegalStateException("Add a ${config.provider.label} key in AI tools first")
        val audio = payload ?: AudioPayload(wav(pcm), "audio/wav", "audio.wav")
        val windowMs = pcm.size * 1000L / Transcripts.WHISPER_RATE
        val call = when (engine) {
            SpeechEngine.GROQ, SpeechEngine.COHERE -> groqCall(config, audio, language, translate && engine.canTranslate, prompt)
            SpeechEngine.GEMINI -> geminiCall(config, audio, language, translate, speakers, instructions)
            SpeechEngine.WHISPER_LOCAL, SpeechEngine.GOOGLE_LOCAL -> error("${engine.label} runs on the phone")
        }
        val reply = http.post(call)
        if (reply.code !in 200..299) throw IllegalStateException("${engine.label}: ${ProviderCalls.failure(reply.code)}")
        val segments = when (engine) {
            SpeechEngine.GROQ, SpeechEngine.COHERE -> parseGroq(reply.body)
            else -> parseGemini(reply.body, windowMs)
        }
        return segments ?: throw IllegalStateException("${engine.label} sent a reply ITEdit can't read")
    }

    private fun ms(e: kotlinx.serialization.json.JsonElement?): Long =
        ((e as? kotlinx.serialization.json.JsonPrimitive)?.doubleOrNull ?: 0.0).times(1000).toLong().coerceAtLeast(0)
}
