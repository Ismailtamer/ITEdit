package dev.itedit.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder

/**
 * Free stock video (B-roll) from Pexels and Pixabay with the user's own free key. Both licences allow commercial use
 * without credit; Pexels asks for a visible link to Pexels and Pixabay for showing where results come from, which the
 * sheet does. Limits: Pexels 200 requests/hour, Pixabay 100/minute and responses cached for 24 hours (the sheet does).
 */
object StockClips {

    enum class Provider(val label: String, val keyPage: String, val site: String, val steps: String) {
        PEXELS(
            "Pexels", "https://www.pexels.com/api/new/", "https://www.pexels.com",
            "1. Open the link and sign up (free). 2. Describe your project in one line, for example \"personal video editor\". 3. Copy the key it shows and paste it here.",
        ),
        PIXABAY(
            "Pixabay", "https://pixabay.com/api/docs/", "https://pixabay.com",
            "1. Open the link and sign up (free). 2. Come back to the same page: your key is shown in the text of the \"Search Images\" section. 3. Copy it and paste it here.",
        ),
    }

    enum class Shape(val label: String) { ANY("Any"), PORTRAIT("Vertical"), LANDSCAPE("Wide") }

    data class Clip(
        val id: String,
        val provider: Provider,
        val thumbUrl: String,
        val previewUrl: String,
        val fileUrl: String,
        val width: Int,
        val height: Int,
        val durationMs: Long,
        val creator: String,
        val pageUrl: String,
    ) {
        val credit: String get() = "Video by ${creator.ifBlank { "unknown" }} on ${provider.label}"
        val fileName: String get() = "${provider.name.lowercase()}-${id.filter { it.isLetterOrDigit() }}.mp4"
    }

    private const val PAGE_SIZE = 20
    private val json = Json { ignoreUnknownKeys = true }

    /** The key goes in a header for Pexels and in the URL for Pixabay (its only way); never log or cache this URL. */
    fun searchUrl(p: Provider, query: String, key: String, shape: Shape = Shape.ANY, page: Int = 1): String {
        val q = URLEncoder.encode(query.trim().take(100), "UTF-8")
        return when (p) {
            Provider.PEXELS -> "https://api.pexels.com/v1/videos/search?query=$q&per_page=$PAGE_SIZE&page=$page" +
                when (shape) { Shape.ANY -> ""; Shape.PORTRAIT -> "&orientation=portrait"; Shape.LANDSCAPE -> "&orientation=landscape" }
            Provider.PIXABAY -> "https://pixabay.com/api/videos/?key=${URLEncoder.encode(key.trim(), "UTF-8")}&q=$q&per_page=$PAGE_SIZE&page=$page&safesearch=true"
        }
    }

    /** Cache key for a response: the search without the key, so the key never lands in a file name. */
    fun cacheKey(p: Provider, query: String, shape: Shape, page: Int): String =
        "${p.name}|${query.trim().lowercase()}|${shape.name}|$page"

    private fun JsonObject.str(k: String) = this[k]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }.orEmpty()
    private fun JsonObject.int(k: String) = this[k]?.let { runCatching { it.jsonPrimitive.intOrNull }.getOrNull() } ?: 0

    fun parsePexels(body: String): List<Clip> {
        val videos = json.parseToJsonElement(body).jsonObject["videos"]?.jsonArray ?: return emptyList()
        return videos.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val files = o["video_files"]?.jsonArray?.mapNotNull { f -> (f as? JsonObject)?.takeIf { it.str("file_type") == "video/mp4" && it.str("link").startsWith("https://") } }.orEmpty()
            // Best file: the largest up to Full HD (a phone edits 4K slowly); if all are bigger, the smallest of them.
            val file = files.filter { maxOf(it.int("width"), it.int("height")) <= 1920 }.maxByOrNull { it.int("width") * it.int("height") }
                ?: files.minByOrNull { it.int("width") * it.int("height") } ?: return@mapNotNull null
            val preview = files.minByOrNull { it.int("width") * it.int("height") } ?: file
            val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            Clip(
                id, Provider.PEXELS, o.str("image"), preview.str("link"), file.str("link"), file.int("width"), file.int("height"),
                (o["duration"]?.jsonPrimitive?.doubleOrNull ?: 0.0).times(1000).toLong(),
                o["user"]?.jsonObject?.str("name").orEmpty(), o.str("url"),
            )
        }
    }

    fun parsePixabay(body: String): List<Clip> {
        val hits = json.parseToJsonElement(body).jsonObject["hits"]?.jsonArray ?: return emptyList()
        return hits.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val v = o["videos"]?.jsonObject ?: return@mapNotNull null
            fun size(name: String) = v[name]?.jsonObject?.takeIf { it.int("size") > 0 && it.str("url").startsWith("https://") }
            val file = size("medium") ?: size("small") ?: size("tiny") ?: return@mapNotNull null
            val preview = size("tiny") ?: size("small") ?: file
            val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            Clip(
                id, Provider.PIXABAY, preview.str("thumbnail"), preview.str("url"), file.str("url"), file.int("width"), file.int("height"),
                o.int("duration") * 1000L, o.str("user"), o.str("pageURL"),
            )
        }
    }

    /** Pexels filters by shape itself; Pixabay has no such filter, so it is applied to the results. */
    fun matches(c: Clip, shape: Shape) = when (shape) {
        Shape.ANY -> true
        Shape.PORTRAIT -> c.height > c.width
        Shape.LANDSCAPE -> c.width >= c.height
    }

    /** Neither service searches Arabic (Pexels' locales and Pixabay's `lang` have no `ar`), so those words go through the AI first. */
    fun needsTranslation(query: String) = query.any { it.code > 0x24F && it.isLetter() }

    fun translationRequest(query: String) = AiRequest(
        "You turn a video script line, in any language, into stock-footage search words. Reply with 2 to 4 English keywords separated by spaces. Only the keywords: no quotes, no punctuation, no explanation.",
        query.trim().take(300),
    )

    /** The keywords from a translation reply, or null when it isn't a short plain English phrase. */
    fun cleanTranslation(reply: String): String? =
        reply.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
            .replace(Regex("""[^A-Za-z0-9 \-]"""), " ").trim().replace(Regex(" +"), " ")
            .takeIf { it.isNotEmpty() && it.split(' ').size <= 8 }
}
