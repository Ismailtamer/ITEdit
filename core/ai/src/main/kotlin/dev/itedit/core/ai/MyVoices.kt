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
    /** Dialect label from [Gradio.DIALECTS]; each engine maps it to its own value. */
    val dialect: String,
    /** What is said in the sample, word for word. Some engines need it to copy the voice. */
    val refText: String,
    val file: String,
    val consent: Boolean,
)

@Serializable
data class MyVoiceBook(
    val voices: List<MyVoice> = emptyList(),
    /** Id of the engine that speaks. */
    val engine: String = VoiceEngines.HABIBI,
    /** Server address the user set per engine id; the engine's own default otherwise. */
    val servers: Map<String, String> = emptyMap(),
    /** Engines added from a repo link. */
    val custom: List<VoiceEngine> = emptyList(),
    /** Newest upstream date the user has looked at, per engine id. */
    val seen: Map<String, String> = emptyMap(),
) {
    val engines: List<VoiceEngine> get() = VoiceEngines.BUILT_IN + custom
    val active: VoiceEngine get() = engines.firstOrNull { it.id == engine } ?: VoiceEngines.BUILT_IN.first()
    fun serverFor(e: VoiceEngine): String = servers[e.id]?.takeIf { it.isNotBlank() } ?: e.server
    val activeServer: String get() = serverFor(active)
}

object MyVoiceIndex {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    fun encode(book: MyVoiceBook): String = json.encodeToString(MyVoiceBook.serializer(), book)
    fun decode(text: String?): MyVoiceBook = runCatching { json.decodeFromString(MyVoiceBook.serializer(), text.orEmpty()) }.getOrDefault(MyVoiceBook())

    /** A voice can be saved only with a name, an exact transcript of the sample and the consent box ticked. */
    /** [needsText]: some engines need the sample's words; others transcribe the sample themselves. */
    fun problem(name: String, refText: String, consent: Boolean, hasSample: Boolean, needsText: Boolean = true): String? = when {
        !hasSample -> "Pick a clean 10 to 30 second sample first"
        name.isBlank() -> "Give the voice a name"
        needsText && refText.isBlank() -> "Type exactly what is said in the sample"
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
 * Gradio helpers shared by the voice engines (see [VoiceEngines]): event-stream parsing and the dialect list. Voices
 * stay on a Gradio server the user picks (a public Space, or their own PC or Colab); a shared Space can queue or be slow.
 */
object Gradio {
    /** Label to the exact value the Space expects. */
    val DIALECTS = listOf(
        "MSA (Modern Standard Arabic)", "SAU (Najdi, Hijazi, Gulf, etc.)", "UAE (Emirati)", "EGY (Egyptian, Saidi, etc.)",
        "LEV (Levantine)", "IRQ (Mesopotamian & North Mesopotamian)", "MAR (Moroccan or Darija)", "ALG (Algerian & Algerian Saharan)",
        "TUN (Tunisian)", "LBY (Libyan)", "SDN (Sudanese)", "OMN (Omani, Dhofari, etc.)", "UNK (Unknown)",
    )

    fun normalizeServer(url: String): String = url.trim().trimEnd('/').let { if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it" }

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

}

/** Calls a Gradio endpoint once per text piece and joins the audio. */
internal object GradioRun {
    /** [sample] is uploaded once when given; [body] builds the JSON for one piece from the uploaded path. */
    fun run(
        http: GradioHttp, base: String, api: String, text: String, maxChars: Int, via: String,
        sample: ByteArray?, body: (path: String, piece: String) -> String,
    ): TtsResult {
        val pieces = CloudTts.chunks(text, maxChars)
        if (pieces.isEmpty()) return TtsResult.Failed("Type some text first")
        val name = via.substringBefore(" ·")
        return try {
            val path = sample?.let { http.upload(base, "sample.wav", it) }.orEmpty()
            val outputs = pieces.map { piece ->
                val id = Json.parseToJsonElement(http.postJson("$base/gradio_api/call/$api", body(path, piece)))
                    .jsonObject["event_id"]?.jsonPrimitive?.contentOrNull ?: return TtsResult.Failed("$name: no job id from the server")
                when (val e = Gradio.parseEvents(http.getText("$base/gradio_api/call/$api/$id"))) {
                    is Gradio.Event.Done -> http.getBytes(Gradio.audioUrl(base, e.data.firstOrNull()) ?: return TtsResult.Failed("$name: no audio in the reply"))
                    is Gradio.Event.Error -> return TtsResult.Failed("$name: ${e.message}")
                    null -> return TtsResult.Failed("$name: the server ended without an answer")
                }
            }
            val wav = if (outputs.size == 1) outputs[0] else Wav.join(outputs) ?: return TtsResult.Failed("$name: the audio pieces didn't match")
            TtsResult.Ok(wav, via)
        } catch (e: Exception) {
            TtsResult.Failed("$name: can't reach $base (${e.message ?: e.javaClass.simpleName})")
        }
    }
}
