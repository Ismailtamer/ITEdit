package dev.itedit.core.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** One track from the free library, with what its licence needs (the credit line). */
@Serializable
data class LibraryTrack(
    val id: String,
    val title: String,
    val creator: String,
    val durationMs: Long,
    val url: String,
    val fileType: String,
    val license: String,
    val licenseVersion: String = "",
    val attribution: String = "",
    val pageUrl: String = "",
) {
    /** CC0 and public-domain tracks need no credit; every other CC licence does. */
    val needsCredit: Boolean get() = license !in setOf("cc0", "pdm")

    /** "CC BY 4.0", "CC0". */
    val licenseLabel: String
        get() = when (license) {
            "cc0" -> "CC0"
            "pdm" -> "Public domain"
            else -> "CC ${license.uppercase()} $licenseVersion".trim()
        }
}

/**
 * Free music and sound effects (N-08) from Openverse (WordPress.org's search over Jamendo, Freesound, Wikimedia
 * and others). No account or key; only licences that allow commercial use, so videos can be monetised.
 * Network runs only when the user searches; added tracks are cached on the phone for offline reuse.
 */
object MusicLibrary {

    enum class Kind(val label: String, val category: String) { MUSIC("Music", "music"), SFX("Sound effects", "sound_effect") }

    const val PAGE_SIZE = 20 // the most an anonymous client may ask for
    private const val BASE = "https://api.openverse.org/v1/audio/"
    private val json = Json { ignoreUnknownKeys = true }

    fun searchUrl(query: String, kind: Kind, page: Int = 1): String {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        return "$BASE?q=$q&category=${kind.category}&license_type=commercial&mature=false&page_size=$PAGE_SIZE&page=$page"
    }

    /** Tracks from one result page; items without a playable file are skipped. */
    fun parse(body: String): List<LibraryTrack> {
        val results = json.parseToJsonElement(body).jsonObject["results"]?.jsonArray ?: return emptyList()
        return results.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            fun str(k: String) = o[k]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }.orEmpty()
            val url = str("url").takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            LibraryTrack(
                id = str("id").ifEmpty { return@mapNotNull null },
                title = str("title").ifEmpty { "Untitled" },
                creator = str("creator"),
                durationMs = o["duration"]?.let { runCatching { it.jsonPrimitive.longOrNull }.getOrNull() } ?: 0L,
                url = url,
                fileType = str("filetype").ifEmpty { url.substringAfterLast('.', "mp3").substringBefore('?').take(4) },
                license = str("license").lowercase(),
                licenseVersion = str("license_version"),
                attribution = str("attribution"),
                pageUrl = str("foreign_landing_url"),
            )
        }
    }

    /** Cached file name for [t]; the id is a UUID, so it is safe as a name. */
    fun fileName(t: LibraryTrack): String = "${t.id.filter { it.isLetterOrDigit() || it == '-' }}.${t.fileType.filter(Char::isLetterOrDigit).ifEmpty { "mp3" }}"

    /** Blocking search; call off the main thread. */
    fun search(query: String, kind: Kind, page: Int = 1): List<LibraryTrack> {
        val conn = URL(searchUrl(query, kind, page)).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 20_000
        conn.setRequestProperty("User-Agent", "ITEdit (Android video editor)")
        try {
            val code = conn.responseCode
            if (code == 429) error("The music library is busy. Try again in a minute.")
            if (code !in 200..299) error("The music library answered $code")
            return parse(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }
}
