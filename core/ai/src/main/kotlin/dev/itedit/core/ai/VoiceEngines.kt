package dev.itedit.core.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * A voice engine plugin: data describing one Gradio text-to-speech server and how to call it. ITEdit never runs
 * code from the engine's repo; it only sends the user's sample and text to the [server] the user picks.
 *
 * [inputs] lists the endpoint's arguments in order. Tokens: `text`, `ref_audio` (the uploaded sample), `ref_text`,
 * `lang` (from [langs] by dialect code), `style` (the voice description), `gender`, `age`, `pitch` (designed voices), `null`, `=literal text`,
 * `#number`, `?true` / `?false`.
 */
/** A ready-made delivery for an engine that makes a voice from a written description instead of a sample. */
@Serializable
data class VoiceStyle(val label: String, val caption: String)

@Serializable
data class VoiceEngine(
    val id: String,
    val name: String,
    /** Link to the original project (GitHub or Hugging Face), checked for new versions. */
    val repo: String,
    val license: String = "",
    val server: String,
    /** Gradio `api_name` without the slash. */
    val api: String,
    val inputs: List<String>,
    /** Optional second endpoint that makes a voice from gender, age and pitch with no sample. */
    val designApi: String? = null,
    val designInputs: List<String> = emptyList(),
    /** Dialect code (EGY, SAU...) to the value the engine expects. */
    val langs: Map<String, String> = emptyMap(),
    val langDefault: String = "",
    /** True when the engine can't read the sample's words itself. */
    val refTextRequired: Boolean = false,
    val maxChars: Int = 250,
    val note: String = "",
    /** Ready voices for an engine that takes a written description (`style` token) and needs no sample. */
    val styles: List<VoiceStyle> = emptyList(),
    val itedit: Int = 1,
) {
    /** True for engines that speak from a description alone, so no sample or consent is involved. */
    val noSample: Boolean get() = "ref_audio" !in inputs && "style" in inputs
}

object VoiceEngines {
    const val HABIBI = "habibi"
    const val LAHGTNA = "lahgtna"
    const val SILMA = "silma"
    const val ARAB3 = "arab3"

    val GENDERS = listOf("Male / ذكر", "Female / أنثى")
    val AGES = listOf("Child / طفل", "Teenager / مراهق", "Young Adult / شاب", "Middle-aged / منتصف العمر", "Elderly / كبير السن")
    val PITCHES = listOf(
        "Very Low Pitch / درجة صوت منخفضة جداً", "Low Pitch / درجة صوت منخفضة", "Moderate Pitch / درجة صوت معتدلة",
        "High Pitch / درجة صوت عالية", "Very High Pitch / درجة صوت عالية جداً",
    )

    private fun code(label: String) = label.substringBefore(" (")

    val BUILT_IN = listOf(
        VoiceEngine(
            HABIBI, "Habibi", "https://github.com/SWivid/Habibi-TTS",
            "Code MIT. Some models Apache 2.0, the unified, SAU and UAE ones CC-BY-NC-SA.",
            "https://chenxie95-habibi-tts.hf.space", "basic_tts",
            listOf("lang", "=Unified", "ref_audio", "ref_text", "text", "?true", "#0"),
            langs = Gradio.DIALECTS.associateBy(::code), langDefault = Gradio.DIALECTS.first(), refTextRequired = true,
            note = "12 dialects. Needs the words of the sample.",
        ),
        VoiceEngine(
            LAHGTNA, "Lahgtna OmniVoice", "https://github.com/Oddadmix/Lahgtna-OmniVoice",
            "Code Apache 2.0. The model page declares no licence.",
            "https://oddadmix-lahgtna-omnivoice-demo.hf.space", "_clone_fn",
            listOf("text", "lang", "ref_audio", "ref_text", "=", "#32", "#2.0", "?true", "#1.0", "null", "?true", "?true"),
            designApi = "_design_fn",
            designInputs = listOf("text", "lang", "#32", "#2.0", "?true", "#1.0", "null", "?true", "?true", "gender", "age", "pitch", "=Auto", "=Auto", "=Auto"),
            langs = mapOf(
                "EGY" to "Egyptian Lahgtna", "SAU" to "Saudi Lahgtna", "MAR" to "Moroccan Lahgtna", "IRQ" to "Iraqi Lahgtna",
                "LEV" to "Lebanese Lahgtna", "TUN" to "Tunisian Lahgtna", "ALG" to "Algerian Lahgtna", "LBY" to "Libyan Lahgtna", "SDN" to "Sudanese Lahgtna",
            ),
            langDefault = "Auto", maxChars = 250,
            note = "13 dialects. Can also design a voice (Elderly, gender, pitch) with no sample. Sample words optional.",
        ),
        VoiceEngine(
            SILMA, "SILMA TTS v1", "https://github.com/SILMA-AI/silma-tts",
            "Weights Apache 2.0, code MIT.",
            "https://silma-ai-silma-tts-v1-demo.hf.space", "do_inference",
            listOf("ref_audio", "ref_text", "text"),
            note = "Formal Arabic and English. Best with a sample under about 8 seconds. Sample words optional.",
        ),
        VoiceEngine(
            ARAB3, "3arab voices (MSA)", "https://huggingface.co/sherif1313/3arab-TTS-500M-v2-VoiceDesign",
            "Apache 2.0.",
            "https://sherif1313-3arab-tts-voicedesign-v2.hf.space", "gradio_inference",
            listOf(
                "text", "style", "#40", "#1", "=7", "=", "#1.0", "=linear", "#-1.0", "=independent", "#3.0", "#4.0", "=", "#0.5", "#1.0", "?true",
                "=", "=", "=", "=", "=",
            ),
            maxChars = 200,
            note = "Arabic only, strongest in formal Arabic (MSA). No sample needed: pick a ready voice or describe one in Arabic. The seed is fixed so long text keeps the same voice.",
            styles = listOf(
                VoiceStyle("News anchor", "مثل المذيع، فهو يتحدث بوضوح وواقعية"),
                VoiceStyle("Calm narrator", "تحدث بنبرة جادة و صوت ثابت ، مثل الراوي"),
                VoiceStyle("Slow and low", "هادئ ومنخفض النبرة. يتحدث ببطء، ويفصل بين كل كلمة"),
                VoiceStyle("Deep and solemn", "صوت عميق . قراءة ببطء وجدية في جو مهيب"),
                VoiceStyle("Clear and fast", "نغمة سريعة بعض الشيء وصوت واضح"),
                VoiceStyle("Storyteller", "أسلوب يشبه السرد يتم من خلاله سرد القصة ببطء"),
                VoiceStyle("Sermon style", "بنبرة واضحة. صوت جاد وحازم مثل الخطبة"),
                VoiceStyle("Gentle and kind", "صوت هادئ ولطيف. تحدث وبامتنان. جو هادئ تحدث بأدب"),
                VoiceStyle("Sad, whispered", "عاطفي،حزين,مناجاة،همس،قراءة الشعر"),
                VoiceStyle("Woman, calm (untested)", "صوت أنثى هادئ وواضح. تتحدث بلطف وبنبرة ثابتة"),
                VoiceStyle("Woman, news (untested)", "صوت أنثى مثل المذيعة، تتحدث بوضوح وواقعية"),
            ),
        ),
    )

    /** What the arguments of one call are filled with. */
    class Fill(
        val text: String, val path: String = "", val refText: String = "", val lang: String = "",
        val gender: String = "", val age: String = "", val pitch: String = "", val style: String = "",
    )

    private fun arg(token: String, f: Fill): JsonElement = when {
        token == "text" -> JsonPrimitive(f.text)
        token == "ref_audio" -> buildJsonObject { put("path", f.path); put("meta", buildJsonObject { put("_type", "gradio.FileData") }) }
        token == "ref_text" -> JsonPrimitive(f.refText)
        token == "lang" -> JsonPrimitive(f.lang)
        token == "style" -> JsonPrimitive(f.style)
        token == "gender" -> JsonPrimitive(f.gender)
        token == "age" -> JsonPrimitive(f.age)
        token == "pitch" -> JsonPrimitive(f.pitch)
        token.startsWith("=") -> JsonPrimitive(token.drop(1))
        token.startsWith("#") -> token.drop(1).let { n -> n.toLongOrNull()?.let(::JsonPrimitive) ?: n.toDoubleOrNull()?.let(::JsonPrimitive) ?: JsonNull }
        token.startsWith("?") -> JsonPrimitive(token.drop(1) == "true")
        else -> JsonNull
    }

    fun body(inputs: List<String>, f: Fill): String =
        buildJsonObject { put("data", buildJsonArray { inputs.forEach { add(arg(it, f)) } }) }.toString()

    /** The engine's value for a voice's dialect label, e.g. "EGY (Egyptian...)" gives "Egyptian Lahgtna". */
    fun lang(e: VoiceEngine, dialect: String): String = e.langs[code(dialect)] ?: e.langDefault

    fun generate(http: GradioHttp, e: VoiceEngine, server: String, voice: MyVoice, sample: ByteArray, text: String): TtsResult {
        if (e.refTextRequired && voice.refText.isBlank()) {
            return TtsResult.Failed("${e.name} needs the words of the sample. Delete this voice and add it again with the text, or pick another engine.")
        }
        return GradioRun.run(http, Gradio.normalizeServer(server), e.api, text, e.maxChars, "${e.name} · ${voice.name}", sample) { path, piece ->
            body(e.inputs, Fill(piece, path, voice.refText, lang(e, voice.dialect)))
        }
    }

    /** A designed voice has no sample, so long text is cut in bigger pieces to keep the voice from changing too often. */
    fun design(http: GradioHttp, e: VoiceEngine, server: String, dialect: String, gender: String, age: String, pitch: String, text: String): TtsResult {
        val api = e.designApi ?: return TtsResult.Failed("${e.name} can't design a voice")
        return GradioRun.run(http, Gradio.normalizeServer(server), api, text, e.maxChars * 2, "${e.name} · ${age.substringBefore(" /")} ${gender.substringBefore(" /").lowercase()}", null) { _, piece ->
            body(e.designInputs, Fill(piece, lang = lang(e, dialect), gender = gender, age = age, pitch = pitch))
        }
    }

    /** Speaks [text] from a written voice description. For engines with [VoiceEngine.noSample]. */
    fun speakStyled(http: GradioHttp, e: VoiceEngine, server: String, caption: String, text: String): TtsResult {
        if (!e.noSample) return TtsResult.Failed("${e.name} needs a sample")
        val label = e.styles.firstOrNull { it.caption == caption }?.label ?: "custom"
        return GradioRun.run(http, Gradio.normalizeServer(server), e.api, text, e.maxChars, "${e.name} · $label", null) { _, piece ->
            body(e.inputs, Fill(piece, style = caption))
        }
    }

    // ---- Adding an engine from a repo link, and checking the original for updates ----

    private val json = Json { ignoreUnknownKeys = true }
    private val githubRepo = Regex("^https://github\\.com/([\\w.-]+)/([\\w.-]+?)(?:\\.git)?(?:/.*)?$")
    private val hfRepo = Regex("^https://huggingface\\.co/(spaces/)?([\\w.-]+/[\\w.-]+)(?:/.*)?$")

    /** `itedit-voice.json` at the repo's default branch, for a GitHub link. Null for any other link. */
    fun descriptorUrl(link: String): String? = githubRepo.matchEntire(link.trim().trimEnd('/'))?.let { "https://raw.githubusercontent.com/${it.groupValues[1]}/${it.groupValues[2]}/HEAD/itedit-voice.json" }

    fun decode(body: String): List<VoiceEngine> = runCatching {
        val root = json.parseToJsonElement(body)
        val items = if (root is kotlinx.serialization.json.JsonArray) root else kotlinx.serialization.json.JsonArray(listOf(root))
        items.map { json.decodeFromJsonElement(VoiceEngine.serializer(), it) }
    }.getOrDefault(emptyList())

    private fun lan(host: String) = host == "localhost" || host.startsWith("192.168.") || host.startsWith("10.") ||
        Regex("^172\\.(1[6-9]|2\\d|3[01])\\.").containsMatchIn(host)

    /** Why [e] can't be added, or null. A custom engine may not reuse a built-in id. */
    fun problem(e: VoiceEngine, taken: Set<String>): String? {
        val host = e.server.substringAfter("://").substringBefore('/').substringBefore(':')
        return when {
            e.itedit > 1 -> "${e.name} needs a newer ITEdit"
            e.id.isBlank() || !e.id.all { it.isLetterOrDigit() || it == '-' || it == '_' } -> "The engine id must be letters, digits, - or _"
            e.id in taken -> "An engine with the id ${e.id} already exists"
            e.name.isBlank() -> "The engine needs a name"
            !(e.server.startsWith("https://") || (e.server.startsWith("http://") && lan(host))) -> "The server must be https, or http on your own network"
            !Regex("[\\w.-]+").matches(e.api) -> "Bad endpoint name"
            "text" !in e.inputs -> "The inputs must include text"
            e.designApi != null && "text" !in e.designInputs -> "The design inputs must include text"
            githubRepo.matches(e.repo.trimEnd('/')).not() && hfRepo.matches(e.repo.trimEnd('/')).not() -> "The repo link must be GitHub or Hugging Face"
            else -> null
        }
    }

    /** API address that says when the original project last changed. */
    fun updateUrl(repo: String): String? {
        val r = repo.trim().trimEnd('/')
        githubRepo.matchEntire(r)?.let { return "https://api.github.com/repos/${it.groupValues[1]}/${it.groupValues[2]}/commits?per_page=1" }
        hfRepo.matchEntire(r)?.let { return "https://huggingface.co/api/${if (it.groupValues[1].isEmpty()) "models" else "spaces"}/${it.groupValues[2]}" }
        return null
    }

    /** The date (yyyy-mm-dd) of the original's newest change, or null. */
    fun parseUpdated(body: String): String? = runCatching {
        val root = json.parseToJsonElement(body)
        val raw = if (root is kotlinx.serialization.json.JsonArray) {
            root.firstOrNull()?.jsonObject?.get("commit")?.jsonObject?.get("committer")?.jsonObject?.get("date")?.jsonPrimitive?.contentOrNull
        } else root.jsonObject["lastModified"]?.jsonPrimitive?.contentOrNull
        raw?.take(10)?.takeIf { Regex("\\d{4}-\\d{2}-\\d{2}").matches(it) }
    }.getOrNull()
}
