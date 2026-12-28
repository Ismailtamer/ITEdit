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
data class MyVoiceBook(
    val server: String = Habibi.PUBLIC_SPACE,
    val voices: List<MyVoice> = emptyList(),
    /** Which engine speaks: [MyVoiceIndex.HABIBI], [MyVoiceIndex.LAHGTNA] or [MyVoiceIndex.SILMA]. */
    val engine: String = MyVoiceIndex.HABIBI,
    val lahgtnaServer: String = Lahgtna.PUBLIC_SPACE,
    val silmaServer: String = Silma.PUBLIC_SPACE,
) {
    val activeServer: String get() = when (engine) { MyVoiceIndex.LAHGTNA -> lahgtnaServer; MyVoiceIndex.SILMA -> silmaServer; else -> server }
}

object MyVoiceIndex {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    fun encode(book: MyVoiceBook): String = json.encodeToString(MyVoiceBook.serializer(), book)
    fun decode(text: String?): MyVoiceBook = runCatching { json.decodeFromString(MyVoiceBook.serializer(), text.orEmpty()) }.getOrDefault(MyVoiceBook())

    /** A voice can be saved only with a name, an exact transcript of the sample and the consent box ticked. */
    const val HABIBI = "habibi"
    const val LAHGTNA = "lahgtna"
    const val SILMA = "silma"

    /** [needsText]: Habibi needs the sample's words; Lahgtna and SILMA can transcribe the sample themselves. */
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
        if (voice.refText.isBlank()) return TtsResult.Failed("Habibi needs the words of the sample. Delete this voice and add it again with the text, or switch to Lahgtna.")
        return GradioRun.run(http, normalizeServer(server), API, text, 250, "Habibi · ${voice.name}", sample) { path, piece ->
            requestBody(voice.dialect, path, voice.refText, piece)
        }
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
                when (val e = Habibi.parseEvents(http.getText("$base/gradio_api/call/$api/$id"))) {
                    is Habibi.Event.Done -> http.getBytes(Habibi.audioUrl(base, e.data.firstOrNull()) ?: return TtsResult.Failed("$name: no audio in the reply"))
                    is Habibi.Event.Error -> return TtsResult.Failed("$name: ${e.message}")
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

/**
 * Lahgtna OmniVoice (Arabic dialect fine-tune of k2-fsa OmniVoice, 13 dialects) through the demo Space or your own server.
 * Two modes: copy a sample (`_clone_fn`; the sample's words are optional, the model transcribes it itself when blank) or
 * design a voice from gender, age (including "Elderly") and pitch (`_design_fn`, no sample). Licence: the GitHub code is
 * Apache 2.0; the model page declares none, so nothing is bundled: the user picks the server.
 */
object Lahgtna {
    const val PUBLIC_SPACE = "https://oddadmix-lahgtna-omnivoice-demo.hf.space"
    val GENDERS = listOf("Male / ذكر", "Female / أنثى")
    val AGES = listOf("Child / طفل", "Teenager / مراهق", "Young Adult / شاب", "Middle-aged / منتصف العمر", "Elderly / كبير السن")
    val PITCHES = listOf(
        "Very Low Pitch / درجة صوت منخفضة جداً", "Low Pitch / درجة صوت منخفضة", "Moderate Pitch / درجة صوت معتدلة",
        "High Pitch / درجة صوت عالية", "Very High Pitch / درجة صوت عالية جداً",
    )

    /** The dialect a voice's Habibi dialect label maps to; "Auto" when Lahgtna has no such dialect (MSA, Emirati, Omani). */
    fun lang(habibiDialect: String): String = when (habibiDialect.substringBefore(" (")) {
        "EGY" -> "Egyptian Lahgtna"; "SAU" -> "Saudi Lahgtna"; "MAR" -> "Moroccan Lahgtna"; "IRQ" -> "Iraqi Lahgtna"
        "LEV" -> "Lebanese Lahgtna"; "TUN" -> "Tunisian Lahgtna"; "ALG" -> "Algerian Lahgtna"; "LBY" -> "Libyan Lahgtna"
        "SDN" -> "Sudanese Lahgtna"; else -> "Auto"
    }

    private fun kotlinx.serialization.json.JsonArrayBuilder.common() {
        add(JsonPrimitive(32)); add(JsonPrimitive(2.0)); add(JsonPrimitive(true)); add(JsonPrimitive(1.0))
        add(JsonNull) // duration: left empty so the model picks it (untested against the live Space)
        add(JsonPrimitive(true)); add(JsonPrimitive(true))
    }

    fun cloneBody(lang: String, serverPath: String, refText: String, text: String): String = buildJsonObject {
        put("data", buildJsonArray {
            add(JsonPrimitive(text)); add(JsonPrimitive(lang))
            add(buildJsonObject { put("path", serverPath); put("meta", buildJsonObject { put("_type", "gradio.FileData") }) })
            add(JsonPrimitive(refText)); add(JsonPrimitive("")); common()
        })
    }.toString()

    fun designBody(lang: String, text: String, gender: String, age: String, pitch: String): String = buildJsonObject {
        put("data", buildJsonArray {
            add(JsonPrimitive(text)); add(JsonPrimitive(lang)); common()
            add(JsonPrimitive(gender)); add(JsonPrimitive(age)); add(JsonPrimitive(pitch))
            add(JsonPrimitive("Auto")); add(JsonPrimitive("Auto")); add(JsonPrimitive("Auto"))
        })
    }.toString()

    fun clone(http: GradioHttp, server: String, voice: MyVoice, sample: ByteArray, text: String): TtsResult =
        GradioRun.run(http, Habibi.normalizeServer(server), "_clone_fn", text, 250, "Lahgtna · ${voice.name}", sample) { path, piece ->
            cloneBody(lang(voice.dialect), path, voice.refText, piece)
        }

    /** A designed voice has no sample, so long text is cut in bigger pieces to keep the voice from changing too often. */
    fun design(http: GradioHttp, server: String, dialect: String, gender: String, age: String, pitch: String, text: String): TtsResult =
        GradioRun.run(http, Habibi.normalizeServer(server), "_design_fn", text, 500, "Lahgtna · ${age.substringBefore(" /")} ${gender.substringBefore(" /").lowercase()}", null) { _, piece ->
            designBody(lang(dialect), piece, gender, age, pitch)
        }
}

/**
 * SILMA TTS v1 (150M, Modern Standard Arabic and English, handles text with or without diacritics) through its public
 * Space `silma-ai/silma-tts-v1-demo` (`/do_inference`) or your own `silma-tts-app`. Weights Apache 2.0, code MIT. Its
 * built-in demo reference voice is demo-only, so ITEdit always sends the user's own sample. Works best with a clip under
 * about 8 seconds; the sample's words may be left blank (the model transcribes them).
 */
object Silma {
    const val PUBLIC_SPACE = "https://silma-ai-silma-tts-v1-demo.hf.space"

    fun body(serverPath: String, refText: String, text: String): String = buildJsonObject {
        put("data", buildJsonArray {
            add(buildJsonObject { put("path", serverPath); put("meta", buildJsonObject { put("_type", "gradio.FileData") }) })
            add(JsonPrimitive(refText)); add(JsonPrimitive(text))
        })
    }.toString()

    fun generate(http: GradioHttp, server: String, voice: MyVoice, sample: ByteArray, text: String): TtsResult =
        GradioRun.run(http, Habibi.normalizeServer(server), "do_inference", text, 250, "SILMA · ${voice.name}", sample) { path, piece ->
            body(path, voice.refText, piece)
        }
}
