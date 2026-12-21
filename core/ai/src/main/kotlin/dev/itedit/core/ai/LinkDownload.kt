package dev.itedit.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** One downloadable file a plugin found for a pasted link. */
data class ResolvedFile(val url: String, val fileName: String)

/** What to fetch from a page link. */
enum class LinkMode(val label: String) { VIDEO("Video"), AUDIO("Audio only") }

/** A setting a plugin needs from the user (instance address, key). [secret] values are stored encrypted. */
data class PluginField(val id: String, val label: String, val hint: String, val secret: Boolean = false)

/** The few network calls a plugin makes, so tests can fake them. */
interface LinkHttp {
    fun postJson(url: String, body: String, headers: Map<String, String>): String
}

/**
 * Plugin space for the link downloader. A plugin turns a pasted link into direct file URLs; ITEdit downloads and
 * imports them. Add an engine by implementing this and listing it in [LinkPlugins.all]. Everything runs only after
 * the user taps Download. ITEdit bundles no site extractors itself (they break weekly); the engines here are a
 * plain file link and any Cobalt instance the user points to (their own or a public one).
 */
interface LinkPlugin {
    val id: String
    val label: String
    val about: String
    val fields: List<PluginField> get() = emptyList()
    fun accepts(link: String): Boolean
    /** Blocking. Throws [IllegalStateException] with a plain-words message when the link can't be resolved. */
    fun resolve(link: String, mode: LinkMode, config: Map<String, String>, http: LinkHttp): List<ResolvedFile>
}

/** Apps that download on their own and save to the phone; ITEdit hands them the link, the user imports the result. */
data class HandoffApp(val label: String, val packageName: String)

object LinkPlugins {
    val direct: LinkPlugin = DirectLinkPlugin
    val cobalt: LinkPlugin = CobaltPlugin
    val all: List<LinkPlugin> = listOf(direct, cobalt)

    /** Companion apps that can take a link (Share) or a file. Detected at run time, only installed ones are shown. */
    val handoffDownloaders = listOf(
        HandoffApp("Seal", "com.junkfood.seal"),
        HandoffApp("YTDLnis", "com.deniscerri.ytdl"),
        HandoffApp("Snaptube", "com.snaptube.premium"),
        HandoffApp("Video Downloader", "videodownloader.downloadvideo.freevideodownloader"),
    )
    val editorApps = listOf(
        HandoffApp("Canva", "com.canva.editor"),
        HandoffApp("Adobe Express", "com.adobe.spark.post"),
        HandoffApp("Photoshop Express", "com.adobe.psmobile"),
        HandoffApp("CapCut", "com.lemon.lvoverseas"),
        HandoffApp("Snapseed", "com.niksoftware.snapseed"),
    )

    /** Direct file links always go to the direct engine; page links to [preferred] (an id), else the first that accepts. */
    fun pick(link: String, preferred: String?): LinkPlugin? =
        if (direct.accepts(link)) direct else all.firstOrNull { it.id == preferred && it.accepts(link) } ?: all.firstOrNull { it.accepts(link) }

    /** Pulls the first http(s) link out of shared text ("Watch this https://... via App"). */
    fun extractLink(text: String): String? =
        Regex("""https?://[^\s<>"']+""").find(text)?.value?.trimEnd('.', ',', ')', ']')

    /** A file name safe for app storage, with an extension guessed from [url] or [fallbackExt]. */
    fun safeName(name: String, fallbackExt: String): String {
        val cleaned = name.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_").trim().trim('.').take(100)
        val base = cleaned.ifEmpty { "download" }
        return if ('.' in base.drop(1)) base else "$base.$fallbackExt"
    }
}

/** A link straight to a media file: `.mp4`, `.mp3`, `.jpg` ... (recognised by extension). */
object DirectLinkPlugin : LinkPlugin {
    override val id = "direct"
    override val label = "Direct file link"
    override val about = "Links that point straight at a video, audio or image file."

    val EXTENSIONS = setOf(
        "mp4", "m4v", "mov", "webm", "mkv", "3gp", "avi", "mp3", "m4a", "aac", "wav", "ogg", "opus", "flac",
        "jpg", "jpeg", "png", "webp", "gif", "heic", "avif",
    )

    private fun uri(link: String) = runCatching { URI(link.trim()) }.getOrNull()
    private fun ext(link: String) = uri(link)?.path.orEmpty().substringAfterLast('.', "").lowercase()

    override fun accepts(link: String): Boolean {
        val u = uri(link) ?: return false
        return (u.scheme == "http" || u.scheme == "https") && !u.host.isNullOrEmpty() && ext(link) in EXTENSIONS
    }

    override fun resolve(link: String, mode: LinkMode, config: Map<String, String>, http: LinkHttp): List<ResolvedFile> {
        val name = uri(link)?.path.orEmpty().substringAfterLast('/')
        return listOf(ResolvedFile(link.trim(), LinkPlugins.safeName(name, "mp4")))
    }
}

/**
 * Cobalt (cobalt.tools, open source) API. The user sets an instance address; public instances usually need an API
 * key, a self-hosted one may not. Response format: https://github.com/imputnet/cobalt/blob/main/docs/api.md
 */
object CobaltPlugin : LinkPlugin {
    override val id = "cobalt"
    override val label = "Cobalt"
    override val about = "Pages from YouTube, TikTok, Instagram, X, Reddit, SoundCloud and many more, through a Cobalt server you choose."
    const val INSTANCE = "instance"
    const val KEY = "key"
    override val fields = listOf(
        PluginField(INSTANCE, "Instance address", "https://your-cobalt.example"),
        PluginField(KEY, "API key (if the instance needs one)", "optional", secret = true),
    )

    private val json = Json { ignoreUnknownKeys = true }

    override fun accepts(link: String): Boolean {
        val u = runCatching { URI(link.trim()) }.getOrNull() ?: return false
        return (u.scheme == "http" || u.scheme == "https") && !u.host.isNullOrEmpty()
    }

    fun requestBody(link: String, mode: LinkMode): String = buildJsonObject {
        put("url", link.trim())
        put("downloadMode", if (mode == LinkMode.AUDIO) "audio" else "auto")
        put("videoQuality", "1080")
        put("filenameStyle", "basic")
    }.toString()

    fun headers(key: String): Map<String, String> = buildMap {
        put("Accept", "application/json")
        put("Content-Type", "application/json")
        if (key.isNotBlank()) put("Authorization", "Api-Key ${key.trim()}")
    }

    /** "https://host" or "https://host/" -> the API root ending in a slash. */
    fun endpoint(instance: String): String {
        val t = instance.trim()
        require(t.startsWith("https://") || t.startsWith("http://")) { "Set the Cobalt instance address first (it starts with https://)." }
        return t.trimEnd('/') + "/"
    }

    fun parse(body: String): List<ResolvedFile> {
        val o = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: error("The Cobalt server sent something unexpected.")
        fun str(e: JsonObject, k: String) = e[k]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }.orEmpty()
        return when (str(o, "status")) {
            "tunnel", "redirect" -> {
                val url = str(o, "url").ifEmpty { error("The Cobalt server returned no file.") }
                listOf(ResolvedFile(url, LinkPlugins.safeName(str(o, "filename"), "mp4")))
            }
            "picker" -> {
                val items = (o["picker"] as? JsonArray).orEmpty().mapIndexedNotNull { i, e ->
                    val p = e as? JsonObject ?: return@mapIndexedNotNull null
                    val url = str(p, "url").ifEmpty { return@mapIndexedNotNull null }
                    val ext = when (str(p, "type")) { "photo" -> "jpg"; "gif" -> "gif"; else -> "mp4" }
                    ResolvedFile(url, "cobalt-${i + 1}.$ext")
                }
                val audio = str(o, "audio").takeIf { it.isNotEmpty() }?.let { listOf(ResolvedFile(it, LinkPlugins.safeName(str(o, "audioFilename"), "mp3"))) }.orEmpty()
                (items + audio).ifEmpty { error("Nothing to download on that page.") }
            }
            "error" -> {
                val code = (o["error"] as? JsonObject)?.let { str(it, "code") }.orEmpty()
                error(errorText(code))
            }
            else -> error("The Cobalt server can't process this link (it asked for local processing).")
        }
    }

    fun errorText(code: String): String = when {
        code.contains("auth") -> "This Cobalt instance needs an API key. Add one in the plugin settings."
        code.contains("rate") -> "The Cobalt instance is busy. Try again in a minute."
        code.contains("unsupported") || code.contains("link.invalid") -> "Cobalt doesn't support this link."
        code.contains("content.video.unavailable") || code.contains("fetch.empty") -> "Nothing downloadable was found there."
        code.isEmpty() -> "The Cobalt server refused the link."
        else -> "Cobalt said: $code"
    }

    override fun resolve(link: String, mode: LinkMode, config: Map<String, String>, http: LinkHttp): List<ResolvedFile> {
        val url = endpoint(config[INSTANCE].orEmpty())
        return parse(http.postJson(url, requestBody(link, mode), headers(config[KEY].orEmpty())))
    }
}

/** [LinkHttp] on plain `HttpURLConnection` (no extra dependency). */
object JavaLinkHttp : LinkHttp {
    private const val AGENT = "ITEdit (Android video editor)"

    override fun postJson(url: String, body: String, headers: Map<String, String>): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.doOutput = true
            c.setRequestProperty("User-Agent", AGENT)
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(body.toByteArray()) }
            // Cobalt answers errors with a 4xx and a JSON body that says why.
            val stream = if (c.responseCode in 200..299) c.inputStream else c.errorStream
            return stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        } finally {
            c.disconnect()
        }
    }
}

/** A site the user can search in the in-app browser, then send the page they land on to the downloader. */
data class MediaProvider(val label: String, private val searchTemplate: String, val home: String) {
    /** The provider's own search page for [query]; its home page when [query] is blank. */
    fun searchUrl(query: String): String {
        val q = query.trim()
        return if (q.isEmpty()) home else searchTemplate.replace("%s", java.net.URLEncoder.encode(q, "UTF-8"))
    }
}

object MediaProviders {
    val all = listOf(
        MediaProvider("YouTube", "https://m.youtube.com/results?search_query=%s", "https://m.youtube.com/"),
        MediaProvider("Google", "https://www.google.com/search?tbm=vid&q=%s", "https://www.google.com/"),
        MediaProvider("TikTok", "https://www.tiktok.com/search?q=%s", "https://www.tiktok.com/"),
        MediaProvider("Instagram", "https://www.instagram.com/explore/search/keyword/?q=%s", "https://www.instagram.com/"),
        MediaProvider("Facebook", "https://m.facebook.com/search/videos/?q=%s", "https://m.facebook.com/watch/"),
        MediaProvider("X", "https://x.com/search?f=video&q=%s", "https://x.com/explore"),
        MediaProvider("Vimeo", "https://vimeo.com/search?q=%s", "https://vimeo.com/"),
        MediaProvider("Dailymotion", "https://www.dailymotion.com/search/%s/videos", "https://www.dailymotion.com/"),
        MediaProvider("Reddit", "https://www.reddit.com/search/?q=%s&type=media", "https://www.reddit.com/"),
        MediaProvider("Pinterest", "https://www.pinterest.com/search/pins/?q=%s", "https://www.pinterest.com/"),
        MediaProvider("SoundCloud", "https://m.soundcloud.com/search?q=%s", "https://m.soundcloud.com/"),
    )
}
