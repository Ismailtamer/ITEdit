package dev.itedit.core.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** A voice made from a short sample. [file] is the sample inside app storage; [consent] records that it is the user's own voice or the speaker agreed. */
@Serializable
data class MyVoice(
    val id: String,
    val name: String,
    /** Habibi dialect choice, one of [Habibi.DIALECTS]'s values. */
    val dialect: String,
    /** What is said in the sample, word for word. Habibi needs it to copy the voice. */
    val refText: String,
    val file: String,
    val consent: Boolean,
)

@Serializable
data class MyVoiceBook(val server: String = Habibi.PUBLIC_SPACE, val voices: List<MyVoice> = emptyList())

object MyVoiceIndex {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    fun encode(book: MyVoiceBook): String = json.encodeToString(MyVoiceBook.serializer(), book)
    fun decode(text: String?): MyVoiceBook = runCatching { json.decodeFromString(MyVoiceBook.serializer(), text.orEmpty()) }.getOrDefault(MyVoiceBook())

    /** A voice can be saved only with a name, an exact transcript of the sample and the consent box ticked. */
    fun problem(name: String, refText: String, consent: Boolean, hasSample: Boolean): String? = when {
        !hasSample -> "Pick a clean 10 to 30 second sample first"
        name.isBlank() -> "Give the voice a name"
        refText.isBlank() -> "Type exactly what is said in the sample"
        !consent -> "Only use your own voice, or a speaker who agreed to it"
        else -> null
    }

    fun newId(): String = UUID.randomUUID().toString()
}

/** The few web calls Gradio needs. Swapped for a fake in tests. */
interface GradioHttp {
    /** Uploads a file; returns the server-side path. */
    fun upload(base: String, name: String, bytes: ByteArray): String
    fun postJson(url: String, body: String): String
    fun getText(url: String): String
    fun getBytes(url: String): ByteArray
}

class UrlGradioHttp : GradioHttp {
    private fun <T> call(url: String, setup: HttpURLConnection.() -> Unit, read: (java.io.InputStream) -> T): T {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 300_000 // a shared Space may queue the job for minutes
            c.setup()
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
            return c.inputStream.use(read)
        } finally { c.disconnect() }
    }

    override fun upload(base: String, name: String, bytes: ByteArray): String {
        val boundary = "itedit" + UUID.randomUUID().toString().replace("-", "")
        val body = ByteArrayOutputStream().apply {
            write("--$boundary\r\nContent-Disposition: form-data; name=\"files\"; filename=\"$name\"\r\nContent-Type: application/octet-stream\r\n\r\n".toByteArray())
            write(bytes)
            write("\r\n--$boundary--\r\n".toByteArray())
        }.toByteArray()
        val reply = call("$base/gradio_api/upload", {
            requestMethod = "POST"; doOutput = true
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            outputStream.use { it.write(body) }
        }) { it.readBytes().decodeToString() }
        return Json.parseToJsonElement(reply).jsonArray.first().jsonPrimitive.content
    }

    override fun postJson(url: String, body: String): String = call(url, {
        requestMethod = "POST"; doOutput = true
        setRequestProperty("Content-Type", "application/json")
        outputStream.use { it.write(body.toByteArray()) }
    }) { it.readBytes().decodeToString() }

    override fun getText(url: String): String = call(url, { requestMethod = "GET" }) { it.readBytes().decodeToString() }
    override fun getBytes(url: String): ByteArray = call(url, { requestMethod = "GET" }) { it.readBytes() }
}

/**
 * Habibi-TTS (open Arabic voice-copying model, 12 dialects) through a Gradio server: the public Hugging Face Space, or
 * your own copy on a PC or Colab (the address is editable). Free, but a shared Space can queue or be slow, and the
 * Space's names can change. The sample and text go to that server, so My voices says so before saving.
 */
object Habibi {
    const val PUBLIC_SPACE = "https://chenxie95-habibi-tts.hf.space"
    private const val API = "basic_tts"

    /** Label to the exact value the Space expects. */
    val DIALECTS = listOf(
        "MSA (Modern Standard Arabic)", "SAU (Najdi, Hijazi, Gulf, etc.)", "UAE (Emirati)", "EGY (Egyptian, Saidi, etc.)",
        "LEV (Levantine)", "IRQ (Mesopotamian & North Mesopotamian)", "MAR (Moroccan or Darija)", "ALG (Algerian & Algerian Saharan)",
        "TUN (Tunisian)", "LBY (Libyan)", "SDN (Sudanese)", "OMN (Omani, Dhofari, etc.)", "UNK (Unknown)",
    )

    fun normalizeServer(url: String): String = url.trim().trimEnd('/').let { if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it" }

    /** The JSON for the call: the uploaded sample's server path plus the sample's text and the text to speak. */
    fun requestBody(dialect: String, serverPath: String, refText: String, text: String): String = buildJsonObject {
        put("data", buildJsonArray {
            add(JsonPrimitive(dialect)); add(JsonPrimitive("Unified"))
            add(buildJsonObject { put("path", serverPath); put("meta", buildJsonObject { put("_type", "gradio.FileData") }) })
            add(JsonPrimitive(refText)); add(JsonPrimitive(text)); add(JsonPrimitive(true)); add(JsonPrimitive(0))
        })
    }.toString()

    sealed interface Event { data class Done(val data: JsonArray) : Event; data class Error(val message: String) : Event }

    /** Reads a Gradio event stream: the last `complete` or `error` event wins. Null while neither has arrived. */
    fun parseEvents(stream: String): Event? {
        var kind: String? = null
        var result: Event? = null
        for (line in stream.lineSequence()) {
            if (line.startsWith("event:")) kind = line.removePrefix("event:").trim()
            else if (line.startsWith("data:")) {
                val data = line.removePrefix("data:").trim()
                when (kind) {
                    "complete" -> result = runCatching { Event.Done(Json.parseToJsonElement(data).jsonArray) }.getOrNull() ?: Event.Error("unreadable reply")
                    "error" -> result = Event.Error(data.takeIf { it != "null" }?.trim('"') ?: "the server reported an error (it may be busy or out of GPU time)")
                }
            }
        }
        return result
    }

    /** Where to download the audio the server made: its own URL, or built from the path. */
    fun audioUrl(base: String, first: kotlinx.serialization.json.JsonElement?): String? {
        val o = first as? JsonObject ?: return null
        o["url"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("http") }?.let { return it }
        return o["path"]?.jsonPrimitive?.contentOrNull?.let { "$base/gradio_api/file=$it" }
    }

    /** Speaks [text] in [voice] (its [sample] bytes), piece by piece. Returns one WAV, or the audio as the server sent it when it isn't a WAV. */
    fun generate(http: GradioHttp, server: String, voice: MyVoice, sample: ByteArray, text: String): TtsResult {
        val base = normalizeServer(server)
        val pieces = CloudTts.chunks(text, 250)
        if (pieces.isEmpty()) return TtsResult.Failed("Type some text first")
        return try {
            val path = http.upload(base, "sample.wav", sample)
            val outputs = pieces.map { piece ->
                val id = Json.parseToJsonElement(http.postJson("$base/gradio_api/call/$API", requestBody(voice.dialect, path, voice.refText, piece)))
                    .jsonObject["event_id"]?.jsonPrimitive?.contentOrNull ?: return TtsResult.Failed("Habibi: no job id from the server")
                when (val e = parseEvents(http.getText("$base/gradio_api/call/$API/$id"))) {
                    is Event.Done -> http.getBytes(audioUrl(base, e.data.firstOrNull()) ?: return TtsResult.Failed("Habibi: no audio in the reply"))
                    is Event.Error -> return TtsResult.Failed("Habibi: ${e.message}")
                    null -> return TtsResult.Failed("Habibi: the server ended without an answer")
                }
            }
            val wav = if (outputs.size == 1) outputs[0] else Wav.join(outputs) ?: return TtsResult.Failed("Habibi: the audio pieces didn't match")
            TtsResult.Ok(wav, "Habibi · ${voice.name}")
        } catch (e: Exception) {
            TtsResult.Failed("Habibi: can't reach $base (${e.message ?: e.javaClass.simpleName})")
        }
    }
}
