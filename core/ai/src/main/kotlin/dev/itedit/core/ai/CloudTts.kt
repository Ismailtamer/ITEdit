package dev.itedit.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/** Like [HttpTransport] but keeps the reply as bytes (Groq answers with a WAV file). */
fun interface HttpBytesTransport {
    fun post(call: HttpCall): Pair<Int, ByteArray>
}

class UrlConnectionBytesTransport(private val timeoutMs: Int = 120_000) : HttpBytesTransport {
    override fun post(call: HttpCall): Pair<Int, ByteArray> {
        val conn = URL(call.url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            call.headers.forEach(conn::setRequestProperty)
            conn.doOutput = true
            conn.outputStream.use { it.write(call.body.toByteArray()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            return code to (stream?.use { it.readBytes() } ?: ByteArray(0))
        } finally {
            conn.disconnect()
        }
    }
}

/** 16-bit PCM audio with its format. */
class Pcm(val sampleRate: Int, val channels: Int, val data: ByteArray)

/** Minimal WAV reading and writing for 16-bit PCM, enough to join the pieces a TTS engine returns. */
object Wav {
    fun encode(p: Pcm): ByteArray {
        val b = ByteBuffer.allocate(44 + p.data.size).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + p.data.size).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(p.channels.toShort()).putInt(p.sampleRate)
        b.putInt(p.sampleRate * p.channels * 2).putShort((p.channels * 2).toShort()).putShort(16)
        b.put("data".toByteArray()).putInt(p.data.size).put(p.data)
        return b.array()
    }

    /** Reads a 16-bit PCM WAV, tolerating a streamed file whose sizes are 0 or 0xFFFFFFFF. Null if it isn't one. */
    fun decode(wav: ByteArray): Pcm? {
        if (wav.size < 12 || String(wav, 0, 4) != "RIFF" || String(wav, 8, 4) != "WAVE") return null
        val b = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var rate = 0
        var channels = 0
        var bits = 0
        while (pos + 8 <= wav.size) {
            val id = String(wav, pos, 4)
            val size = b.getInt(pos + 4).toLong() and 0xFFFFFFFFL
            val body = pos + 8
            if (id == "fmt " && body + 16 <= wav.size) {
                channels = b.getShort(body + 2).toInt()
                rate = b.getInt(body + 4)
                bits = b.getShort(body + 14).toInt()
            } else if (id == "data") {
                val end = if (size == 0L || body + size > wav.size) wav.size else (body + size).toInt()
                if (bits != 16 || rate <= 0 || channels <= 0) return null
                return Pcm(rate, channels, wav.copyOfRange(body, end))
            }
            pos = (body + size + (size and 1)).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        return null
    }

    /** One WAV from several; null when the pieces don't share a format. */
    fun join(parts: List<ByteArray>): ByteArray? {
        val pcms = parts.map { decode(it) ?: return null }
        val first = pcms.firstOrNull() ?: return null
        if (pcms.any { it.sampleRate != first.sampleRate || it.channels != first.channels }) return null
        val out = ByteArrayOutputStream()
        pcms.forEach { out.write(it.data) }
        return encode(Pcm(first.sampleRate, first.channels, out.toByteArray()))
    }
}

/** One voice an online engine offers. [female] null when the engine doesn't say. */
data class CloudVoice(val id: String, val label: String, val female: Boolean?)

sealed interface TtsResult {
    data class Ok(val wav: ByteArray, val via: String) : TtsResult
    data class Failed(val message: String) : TtsResult
}

/**
 * Free online text to speech through the user's own keys: Gemini TTS (free tier) and Groq Orpheus Arabic (Saudi).
 * Pure request building and parsing, so it is unit tested. Neither engine promises an elderly voice: the Gemini
 * style line is only a prompt, and Groq has fixed voices.
 */
object CloudTts {
    val PROVIDERS = listOf(AiProvider.GEMINI, AiProvider.GROQ)

    /** Gemini TTS models in the order tried. Both are listed as free of charge on Google's pricing page; the 3.8 ones are not used by default. */
    val GEMINI_MODELS = listOf("gemini-3.1-flash-tts-preview", "gemini-2.5-flash-preview-tts")
    const val GROQ_MODEL = "canopylabs/orpheus-arabic-saudi"

    /** Voices by Google's own voice list; the tone word is Google's description. Any voice reads Arabic. */
    val GEMINI_VOICES = listOf(
        CloudVoice("Gacrux", "Gacrux (mature, woman)", true), CloudVoice("Charon", "Charon (informative, man)", false),
        CloudVoice("Algieba", "Algieba (smooth, man)", false), CloudVoice("Sulafat", "Sulafat (warm, woman)", true),
        CloudVoice("Vindemiatrix", "Vindemiatrix (gentle, woman)", true), CloudVoice("Rasalgethi", "Rasalgethi (informative, man)", false),
        CloudVoice("Orus", "Orus (firm, man)", false), CloudVoice("Kore", "Kore (firm, woman)", true),
        CloudVoice("Iapetus", "Iapetus (clear, man)", false), CloudVoice("Umbriel", "Umbriel (easy-going, man)", false),
        CloudVoice("Puck", "Puck (upbeat, man)", false), CloudVoice("Zephyr", "Zephyr (bright, woman)", true),
        CloudVoice("Fenrir", "Fenrir (man)", false), CloudVoice("Leda", "Leda (woman)", true),
        CloudVoice("Aoede", "Aoede (woman)", true), CloudVoice("Achird", "Achird (man)", false),
    )

    val GROQ_VOICES = listOf(
        CloudVoice("abdullah", "Abdullah (man)", false), CloudVoice("fahad", "Fahad (man)", false), CloudVoice("sultan", "Sultan (man)", false),
        CloudVoice("lulwa", "Lulwa (woman)", true), CloudVoice("noura", "Noura (woman)", true), CloudVoice("aisha", "Aisha (woman)", true),
    )

    fun voices(p: AiProvider): List<CloudVoice> = if (p == AiProvider.GROQ) GROQ_VOICES else GEMINI_VOICES

    /** Style lines for Gemini. A prompt only: the voice may not follow it. */
    val STYLES = listOf(
        "Old man" to "Say in the slow, warm, slightly husky voice of an elderly man",
        "Old woman" to "Say in the soft, slow, kind voice of an elderly woman",
        "Storyteller" to "Say like a calm storyteller, unhurried and expressive",
        "News" to "Say like a clear, confident news presenter",
    )

    /** Longest piece one request carries: Groq allows 200 characters, Gemini much more. */
    fun maxChars(p: AiProvider): Int = if (p == AiProvider.GROQ) 190 else 1200

    /** Splits [text] at sentence ends (Arabic and Latin), then spaces, into pieces of at most [max] characters. */
    fun chunks(text: String, max: Int): List<String> {
        val out = mutableListOf<String>()
        val sentences = Regex("[^.!?؟۔،؛\\n]+[.!?؟۔،؛]*\\s*").findAll(text.trim()).map { it.value.trim() }.filter { it.isNotEmpty() }
        var cur = ""
        fun flush() { if (cur.isNotBlank()) out += cur.trim(); cur = "" }
        for (s in sentences) {
            if (s.length > max) {
                flush()
                var rest = s
                while (rest.length > max) {
                    val cut = rest.lastIndexOf(' ', max).takeIf { it > max / 2 } ?: max
                    out += rest.substring(0, cut).trim()
                    rest = rest.substring(cut).trim()
                }
                cur = rest
            } else if (cur.isNotEmpty() && cur.length + 1 + s.length > max) {
                flush(); cur = s
            } else cur = if (cur.isEmpty()) s else "$cur $s"
        }
        flush()
        return out
    }

    fun build(config: ProviderConfig, model: String, voice: String, text: String, style: String): HttpCall {
        val base = config.baseUrl.trim().trimEnd('/')
        return when (config.provider) {
            AiProvider.GEMINI -> HttpCall(
                "$base/models/$model:generateContent",
                mapOf("x-goog-api-key" to config.apiKey.trim()),
                buildJsonObject {
                    putJsonArray("contents") {
                        addJsonObject { putJsonArray("parts") { addJsonObject { put("text", if (style.isBlank()) text else "${style.trim().trimEnd(':')}: $text") } } }
                    }
                    putJsonObject("generationConfig") {
                        putJsonArray("responseModalities") { add(kotlinx.serialization.json.JsonPrimitive("AUDIO")) }
                        putJsonObject("speechConfig") {
                            putJsonObject("voiceConfig") { putJsonObject("prebuiltVoiceConfig") { put("voiceName", voice) } }
                        }
                    }
                }.toString(),
            )
            AiProvider.GROQ -> HttpCall(
                "$base/audio/speech",
                ProviderCalls.bearer(config.apiKey),
                buildJsonObject { put("model", GROQ_MODEL); put("input", text); put("voice", voice); put("response_format", "wav") }.toString(),
            )
            else -> error("${config.provider} has no speech")
        }
    }

    /** Gemini's reply as a WAV: raw PCM (`audio/L16;rate=24000`) gets a header, a finished WAV passes through. */
    fun parseGemini(body: String): ByteArray? = runCatching {
        val inline = Json.parseToJsonElement(body).jsonObject["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("content")?.jsonObject?.get("parts")?.jsonArray
            ?.firstNotNullOfOrNull { (it as? kotlinx.serialization.json.JsonObject)?.let { o -> o["inlineData"] ?: o["inline_data"] } }
            ?.jsonObject ?: return null
        val data = Base64.getMimeDecoder().decode(inline["data"]?.jsonPrimitive?.contentOrNull ?: return null)
        if (data.isEmpty()) return null
        if (Wav.decode(data) != null) return data
        val mime = (inline["mimeType"] ?: inline["mime_type"])?.jsonPrimitive?.contentOrNull.orEmpty()
        val rate = Regex("rate=(\\d+)").find(mime)?.groupValues?.get(1)?.toIntOrNull() ?: 24000
        Wav.encode(Pcm(rate, 1, data))
    }.getOrNull()

    /** Speaks [text] with one engine, piece by piece, and returns one WAV. [style] is Gemini only. */
    fun generate(http: HttpBytesTransport, config: ProviderConfig, voice: String, text: String, style: String): TtsResult {
        if (config.provider !in PROVIDERS) return TtsResult.Failed("${config.name} can't speak")
        if (!config.usable) return TtsResult.Failed("Turn on ${config.name} and add its key in AI settings first")
        val pieces = chunks(text, maxChars(config.provider))
        if (pieces.isEmpty()) return TtsResult.Failed("Type some text first")
        val models = if (config.provider == AiProvider.GEMINI) GEMINI_MODELS else listOf(GROQ_MODEL)
        val errors = mutableListOf<String>()
        for (model in models) {
            val wavs = mutableListOf<ByteArray>()
            var failed: String? = null
            for (piece in pieces) {
                val (code, bytes) = try {
                    http.post(build(config, model, voice, piece, style))
                } catch (e: Exception) { failed = "can't connect (${e.javaClass.simpleName})"; break }
                if (code !in 200..299) { failed = ProviderCalls.failure(code) + providerHint(config.provider, code, bytes); break }
                val wav = if (config.provider == AiProvider.GEMINI) parseGemini(String(bytes)) else bytes.takeIf { Wav.decode(it) != null }
                if (wav == null) { failed = "no audio in the reply"; break }
                wavs += wav
            }
            if (failed == null) {
                val joined = Wav.join(wavs) ?: return TtsResult.Failed("${config.name}: the audio pieces didn't match")
                return TtsResult.Ok(joined, if (models.size > 1) "${config.name} · $model" else config.name)
            }
            errors += "${config.name} ($model): $failed"
        }
        return TtsResult.Failed(errors.joinToString("\n"))
    }

    private fun providerHint(p: AiProvider, code: Int, body: ByteArray): String {
        if (p == AiProvider.GROQ && (code == 400 || code == 403)) {
            val msg = String(body).take(300)
            if ("terms" in msg.lowercase()) return ". Groq asks you to accept the model's terms once at console.groq.com/playground"
        }
        return ""
    }
}
