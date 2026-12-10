package dev.itedit.core.ai

import dev.itedit.core.project.Transcripts
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.net.URI

/**
 * A caption or translation engine the user added from a GitHub link (P3-01f). ITEdit never runs code from a repo:
 * an engine is data the app already knows how to drive, either an OpenAI-compatible API or whisper.cpp model
 * files that run on the phone. The repo describes it in `itedit-engine.json` (docs/ENGINES.md).
 */
@Serializable
data class AddedEngine(
    /** Unique on the phone: owner-repo-id. Also the folder name for its files and the key's slot. */
    val id: String,
    val name: String,
    val kind: Kind,
    val runtime: Runtime,
    /** The link the user pasted. */
    val source: String,
    val baseUrl: String = "",
    val model: String = "",
    val needsKey: Boolean = false,
    val keyPage: String? = null,
    /** Speech engines only: can also translate speech to English. */
    val translateToEnglish: Boolean = false,
    val files: List<ModelFile> = emptyList(),
    val enabled: Boolean = true,
) {
    @Serializable
    enum class Kind { @SerialName("speech") SPEECH, @SerialName("translation") TRANSLATION }

    @Serializable
    enum class Runtime { @SerialName("openai-api") OPENAI_API, @SerialName("whisper.cpp") WHISPER_CPP }

    @Serializable
    data class ModelFile(val url: String, val sha256: String? = null, val sizeMb: Int = 0)

    val onPhone: Boolean get() = runtime == Runtime.WHISPER_CPP
    val approxMb: Int get() = files.sumOf { it.sizeMb }
    val canTranslate: Boolean get() = onPhone || translateToEnglish

    /** A text-provider config for the AI router (translation engines). */
    fun config(key: String) = ProviderConfig(AiProvider.ADDED, enabled, key, model, baseUrl, name)
}

object AddedEngines {

    const val MANIFEST = "itedit-engine.json"
    const val FORMAT_VERSION = 1

    /** Where to look for an engine: a repo, an optional branch or tag, and the manifest path in it. */
    data class Source(val owner: String, val repo: String, val ref: String = "HEAD", val path: String = MANIFEST) {
        val manifestUrl get() = "https://raw.githubusercontent.com/$owner/$repo/$ref/$path"
        val latestReleaseUrl get() = "https://api.github.com/repos/$owner/$repo/releases/latest"
        val link get() = "https://github.com/$owner/$repo"
    }

    private val NAME = Regex("[A-Za-z0-9_.-]{1,100}")

    /**
     * Reads a pasted link: `github.com/owner/repo`, with `.git`, `/tree/<branch>` or `/blob/<branch>/<path>.json`,
     * or a raw.githubusercontent.com link to the manifest. Null when it isn't a GitHub repo link.
     */
    fun parseLink(link: String): Source? {
        var text = link.trim().removeSuffix("/")
        if (!text.contains("://")) text = "https://$text"
        val uri = runCatching { URI(text) }.getOrNull() ?: return null
        if (uri.scheme != "https" && uri.scheme != "http") return null
        val parts = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
        val host = uri.host?.lowercase()?.removePrefix("www.")
        if (parts.size < 2 || !NAME.matches(parts[0])) return null
        val owner = parts[0]
        val repo = parts[1].removeSuffix(".git").takeIf { NAME.matches(it) } ?: return null
        return when (host) {
            "github.com" -> when {
                parts.size == 2 -> Source(owner, repo)
                parts[2] == "tree" && parts.size == 4 -> Source(owner, repo, parts[3])
                parts[2] == "blob" && parts.size >= 5 && parts.last().endsWith(".json") ->
                    Source(owner, repo, parts[3], parts.drop(4).joinToString("/"))
                else -> null
            }
            "raw.githubusercontent.com" ->
                if (parts.size >= 4 && parts.last().endsWith(".json")) Source(owner, repo, parts[2], parts.drop(3).joinToString("/")) else null
            else -> null
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val listSerializer = ListSerializer(AddedEngine.serializer())

    /** The phone's list of added engines, as stored. */
    fun encode(engines: List<AddedEngine>): String = json.encodeToString(listSerializer, engines)

    fun decode(stored: String?): List<AddedEngine> =
        stored?.let { runCatching { json.decodeFromString(listSerializer, it) }.getOrNull() }.orEmpty()

    /** Engines described by a manifest: one object, or an array of them. Throws [IllegalArgumentException] with a plain reason. */
    fun fromManifest(body: String, source: Source): List<AddedEngine> {
        val root = runCatching { Json.parseToJsonElement(body) }.getOrNull()
            ?: throw IllegalArgumentException("$MANIFEST isn't valid JSON")
        val items = when (root) {
            is JsonArray -> root.toList()
            is JsonObject -> listOf(root)
            else -> emptyList()
        }
        require(items.isNotEmpty()) { "$MANIFEST lists no engines" }
        return items.map { e ->
            val o = e as? JsonObject ?: throw IllegalArgumentException("$MANIFEST: each engine must be an object")
            val version = o["itedit"]?.jsonPrimitive?.longOrNull ?: FORMAT_VERSION.toLong()
            require(version <= FORMAT_VERSION) { "This engine needs a newer ITEdit" }
            val m = runCatching { json.decodeFromJsonElement(Manifest.serializer(), o) }.getOrElse {
                throw IllegalArgumentException("$MANIFEST: ${it.message?.lineSequence()?.firstOrNull() ?: "unreadable"}")
            }
            validate(m.toEngine(source))
        }.also { list -> require(list.map { it.id }.toSet().size == list.size) { "$MANIFEST: two engines share an id" } }
    }

    /**
     * No manifest: offers each whisper.cpp model (`ggml-*.bin`) attached to the repo's latest release, from the
     * GitHub API reply [body]. Empty when there are none.
     */
    fun fromRelease(body: String, source: Source): List<AddedEngine> = runCatching {
        val assets = Json.parseToJsonElement(body).jsonObject["assets"] as? JsonArray ?: return emptyList()
        assets.mapNotNull { a ->
            val o = a as? JsonObject ?: return@mapNotNull null
            val name = o["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val url = o["browser_download_url"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            if (!name.startsWith("ggml") || !name.endsWith(".bin")) return@mapNotNull null
            val bytes = o["size"]?.jsonPrimitive?.longOrNull ?: 0
            runCatching {
                validate(
                    AddedEngine(
                        id = id(source, name.removeSuffix(".bin")),
                        name = "${source.repo} · ${name.removePrefix("ggml-").removeSuffix(".bin")}",
                        kind = AddedEngine.Kind.SPEECH,
                        runtime = AddedEngine.Runtime.WHISPER_CPP,
                        source = source.link,
                        files = listOf(AddedEngine.ModelFile(url, sizeMb = (bytes / 1_000_000).toInt())),
                    ),
                )
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    /** Checks an engine before it is offered; throws [IllegalArgumentException] with a plain reason. */
    fun validate(e: AddedEngine): AddedEngine {
        require(e.name.isNotBlank()) { "Engine has no name" }
        e.keyPage?.let { require(it.startsWith("https://")) { "${e.name}: keyPage must start with https://" } }
        when (e.runtime) {
            AddedEngine.Runtime.OPENAI_API -> {
                ProviderConfig.addressProblem(e.baseUrl, "baseUrl must start with https://")?.let { throw IllegalArgumentException("${e.name}: $it") }
                require(e.model.isNotBlank()) { "${e.name}: model is missing" }
            }
            AddedEngine.Runtime.WHISPER_CPP -> {
                require(e.kind == AddedEngine.Kind.SPEECH) { "${e.name}: whisper.cpp engines are for speech" }
                require(e.files.size == 1) { "${e.name}: whisper.cpp engines need exactly one model file" }
                val f = e.files.single()
                require(f.url.startsWith("https://")) { "${e.name}: model file must be an https link" }
                f.sha256?.let { require(it.length == 64 && it.all { c -> c in "0123456789abcdefABCDEF" }) { "${e.name}: sha256 must be 64 hex digits" } }
            }
        }
        return e
    }

    /** owner-repo-local, lowercase letters, digits and dashes only. */
    fun id(source: Source, local: String): String =
        "${source.owner}-${source.repo}-$local".lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(80)

    // ---- Speech through an OpenAI-compatible API ----------------------------------------------------------

    fun speechCall(e: AddedEngine, key: String, wav: ByteArray, language: String, translate: Boolean, prompt: String? = null): HttpCall {
        val fields = buildList {
            add("model" to e.model.trim())
            add("response_format" to "verbose_json")
            if (!translate) {
                add("timestamp_granularities[]" to "segment")
                add("timestamp_granularities[]" to "word")
                if (language != "auto" && language.isNotBlank()) add("language" to language)
            }
            if (!prompt.isNullOrBlank()) add("prompt" to prompt)
        }
        val path = if (translate) "audio/translations" else "audio/transcriptions"
        return SpeechToText.upload("${e.baseUrl.trim().trimEnd('/')}/$path", ProviderCalls.bearer(key), fields, wav)
    }

    /** Sends one window to an API speech engine. Throws [IllegalStateException] with a plain reason. */
    fun transcribe(
        http: HttpTransport,
        e: AddedEngine,
        key: String,
        pcm: FloatArray,
        language: String,
        translate: Boolean,
        prompt: String? = null,
    ): List<Transcripts.Segment> {
        if (e.needsKey && key.isBlank()) throw IllegalStateException("Add a key for ${e.name} in AI tools first")
        val reply = http.post(speechCall(e, key, SpeechToText.wav(pcm), language, translate && e.canTranslate, prompt))
        if (reply.code !in 200..299) throw IllegalStateException("${e.name}: ${ProviderCalls.failure(reply.code)}")
        return SpeechToText.parseGroq(reply.body) ?: throw IllegalStateException("${e.name} sent a reply ITEdit can't read")
    }

    /** The manifest as written in a repo; turned into an [AddedEngine] with a phone-unique id. */
    @Serializable
    private data class Manifest(
        val id: String = "engine",
        val name: String = "",
        val kind: AddedEngine.Kind,
        val runtime: AddedEngine.Runtime,
        val baseUrl: String = "",
        val model: String = "",
        val needsKey: Boolean = false,
        val keyPage: String? = null,
        val translateToEnglish: Boolean = false,
        val files: List<AddedEngine.ModelFile> = emptyList(),
    ) {
        fun toEngine(source: Source) = AddedEngine(
            id = AddedEngines.id(source, id), name = name.trim().ifEmpty { source.repo }.take(60), kind = kind, runtime = runtime,
            source = source.link, baseUrl = baseUrl.trim(), model = model.trim(), needsKey = needsKey, keyPage = keyPage,
            translateToEnglish = translateToEnglish, files = files,
        )
    }
}
