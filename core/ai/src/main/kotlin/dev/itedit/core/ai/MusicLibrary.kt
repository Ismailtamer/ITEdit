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
    val source: String = "openverse",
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

    /** Where tracks come from. Keyed sources need the user's own free key (no cost, and no shared quota). */
    enum class Source(val label: String, val keyPage: String?) {
        OPENVERSE("Openverse", null),
        JAMENDO("Jamendo", "https://devportal.jamendo.com/"),
        FREESOUND("Freesound", "https://freesound.org/apiv2/apply/"),
        EARSHOT("Earshot", null),
    }

    /** Licences that let a track be used in a monetised video: no NonCommercial, no NoDerivatives. */
    fun commercialOk(license: String) = license in setOf("cc0", "pdm", "by", "by-sa")

    /** "by-sa", "4.0" from a creativecommons.org link; "cc0"/"pdm" for the public-domain tools; null otherwise. */
    fun licenseFromUrl(url: String): Pair<String, String>? {
        val m = Regex("""creativecommons\.org/(licenses|publicdomain)/([a-z-]+)/?([0-9.]*)""").find(url.lowercase()) ?: return null
        val kind = m.groupValues[2]
        return when {
            m.groupValues[1] == "publicdomain" -> (if (kind == "mark") "pdm" else "cc0") to ""
            else -> kind to m.groupValues[3]
        }
    }

    private fun credit(title: String, creator: String, label: String, page: String) =
        "\"$title\" by ${creator.ifEmpty { "Unknown" }} (${label})" + if (page.isNotEmpty()) " $page" else ""

    private fun track(source: String, rawId: String, title: String, creator: String, ms: Long, url: String, license: String, version: String, page: String): LibraryTrack? {
        if (!commercialOk(license) || !url.startsWith("https://") || rawId.isEmpty()) return null
        val last = url.substringBefore('?').substringAfterLast('/')
        val ext = last.substringAfterLast('.', "").lowercase().takeIf { it in setOf("mp3", "ogg", "wav", "flac", "m4a", "opus", "aac") } ?: "mp3"
        val t = LibraryTrack("$source-$rawId", title.ifEmpty { "Untitled" }, creator, ms, url, ext, license, version, "", page, source)
        return t.copy(attribution = credit(t.title, creator, t.licenseLabel, page))
    }

    fun jamendoUrl(query: String, key: String, page: Int = 1): String =
        "https://api.jamendo.com/v3.0/tracks/?client_id=${URLEncoder.encode(key.trim(), "UTF-8")}&format=json&limit=$PAGE_SIZE" +
            "&offset=${(page - 1) * PAGE_SIZE}&audiodownload_allowed=true&include=licenses&order=popularity_total" +
            "&search=${URLEncoder.encode(query.trim(), "UTF-8")}"

    fun parseJamendo(body: String): List<LibraryTrack> {
        val root = json.parseToJsonElement(body).jsonObject
        if (root["headers"]?.jsonObject?.get("status")?.jsonPrimitive?.contentOrNull == "failed") error("Jamendo refused the key. Change it with Change key.")
        val results = root["results"]?.jsonArray ?: return emptyList()
        return results.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            fun str(k: String) = o[k]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }.orEmpty()
            val (lic, ver) = licenseFromUrl(str("license_ccurl")) ?: return@mapNotNull null
            track("jamendo", str("id"), str("name"), str("artist_name"), (o["duration"]?.let { runCatching { it.jsonPrimitive.longOrNull }.getOrNull() } ?: 0L) * 1000,
                str("audiodownload").ifEmpty { str("audio") }, lic, ver, str("shareurl"))?.copy(fileType = "mp3")
        }
    }

    /** Earshot (github.com/Leonxlnx/earshot, MIT) designs rendered monthly by CI onto this branch; sounds download one by one. */
    const val EARSHOT_BASE = "https://raw.githubusercontent.com/Ismailtamer/ITEdit/earshot-pack/"

    /** `index.json`: [{id, desc, ms}]. Every sound is CC0-derived; the credits file sits next to the index. */
    fun parseEarshot(body: String): List<LibraryTrack> =
        json.parseToJsonElement(body).jsonArray.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            fun str(k: String) = o[k]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }.orEmpty()
            val id = str("id").takeIf { it.isNotEmpty() && it.all { c -> c.isLetterOrDigit() || c in "/_-" } } ?: return@mapNotNull null
            LibraryTrack(
                id = "earshot-" + id.replace("/", "__"), title = id + (str("desc").takeIf { it.isNotEmpty() }?.let { " · $it" } ?: ""),
                creator = "Earshot", durationMs = o["ms"]?.let { runCatching { it.jsonPrimitive.longOrNull }.getOrNull() } ?: 0L,
                url = EARSHOT_BASE + "s/" + id.replace("/", "__") + ".ogg", fileType = "ogg", license = "cc0",
                pageUrl = "https://github.com/Leonxlnx/earshot", source = "earshot",
            )
        }

    /** Words in [query] must all appear in the title (id and description); blank returns the first [PAGE_SIZE]. */
    fun filterEarshot(tracks: List<LibraryTrack>, query: String): List<LibraryTrack> {
        val words = query.lowercase().split(Regex("\\W+")).filter { it.isNotEmpty() }
        return tracks.filter { t -> val h = t.title.lowercase(); words.all { it in h } }
    }

    fun freesoundUrl(query: String, key: String, page: Int = 1): String =
        "https://freesound.org/apiv2/search/text/?query=${URLEncoder.encode(query.trim(), "UTF-8")}&token=${URLEncoder.encode(key.trim(), "UTF-8")}" +
            "&page_size=$PAGE_SIZE&page=$page&fields=id,name,username,license,duration,previews,url" +
            "&filter=" + URLEncoder.encode("license:(\"Creative Commons 0\" OR \"Attribution\")", "UTF-8")

    fun parseFreesound(body: String): List<LibraryTrack> {
        val results = json.parseToJsonElement(body).jsonObject["results"]?.jsonArray ?: return emptyList()
        return results.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            fun str(k: String) = o[k]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }.orEmpty()
            val (lic, ver) = licenseFromUrl(str("license")) ?: return@mapNotNull null
            val preview = runCatching { o["previews"]!!.jsonObject["preview-hq-mp3"]!!.jsonPrimitive.content }.getOrNull() ?: return@mapNotNull null
            val seconds = o["duration"]?.let { runCatching { it.jsonPrimitive.content.toDouble() }.getOrNull() } ?: 0.0
            track("freesound", str("id"), str("name"), str("username"), (seconds * 1000).toLong(), preview, lic, ver, str("url"))?.copy(fileType = "mp3")
        }
    }

    /**
     * A catalog added from a GitHub link: `itedit-music.json` in the repo, either an array of tracks or
     * `{"name": "...", "tracks": [...]}`. Each track: id, title, creator, url (https), license (cc0, pdm, by, by-sa),
     * and optionally licenseVersion, durationMs, pageUrl, tags. NC/ND tracks are dropped. ITEdit never runs repo code.
     */
    const val CATALOG_FILE = "itedit-music.json"

    fun parseCatalog(body: String, catalogId: String): List<LibraryTrack> {
        val root = json.parseToJsonElement(body)
        val items = (root as? JsonObject)?.get("tracks")?.jsonArray ?: root.jsonArray
        return items.mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            fun str(k: String) = o[k]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }.orEmpty()
            val id = str("id").filter { it.isLetterOrDigit() || it == '-' }
            track(catalogId, id, str("title"), str("creator"), o["durationMs"]?.let { runCatching { it.jsonPrimitive.longOrNull }.getOrNull() } ?: 0L,
                str("url"), str("license").lowercase().removePrefix("cc-").removePrefix("cc "), str("licenseVersion"), str("pageUrl"))
                ?.let { it.copy(attribution = str("attribution").ifEmpty { it.attribution }) }
        }.distinctBy { it.id }
    }

    /** Catalog tracks that match [query] in title or creator (blank matches all). */
    fun filterCatalog(tracks: List<LibraryTrack>, query: String): List<LibraryTrack> {
        val q = query.trim().lowercase()
        return if (q.isEmpty()) tracks else tracks.filter { q in it.title.lowercase() || q in it.creator.lowercase() }
    }

    private fun get(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 20_000
        conn.setRequestProperty("User-Agent", "ITEdit (Android video editor)")
        try {
            val code = conn.responseCode
            if (code == 429) error("The music library is busy. Try again in a minute.")
            if (code == 401 || code == 403) error("The library refused the key. Change it with Change key.")
            if (code !in 200..299) error("The music library answered $code")
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            if (text.length > 2_000_000) error("The answer is too large")
            return text
        } finally {
            conn.disconnect()
        }
    }

    /** Blocking search; call off the main thread. [key] is the user's key for keyed sources. */
    fun search(query: String, kind: Kind, page: Int = 1, source: Source = Source.OPENVERSE, key: String = ""): List<LibraryTrack> = when (source) {
        Source.OPENVERSE -> parse(get(searchUrl(query, kind, page)))
        Source.JAMENDO -> parseJamendo(get(jamendoUrl(query, key, page)))
        Source.FREESOUND -> parseFreesound(get(freesoundUrl(query, key, page)))
        Source.EARSHOT -> filterEarshot(parseEarshot(get(EARSHOT_BASE + "index.json")), query).drop((page - 1) * PAGE_SIZE).take(PAGE_SIZE)
    }

    /** Blocking: loads a catalog repo link; null link means it isn't a GitHub link. */
    fun loadCatalog(link: String): Pair<String, List<LibraryTrack>>? {
        val src = AddedEngines.parseLink(link)?.let { if (it.path == AddedEngines.MANIFEST) it.copy(path = CATALOG_FILE) else it } ?: return null
        val id = "cat" + (src.owner + "/" + src.repo).hashCode().toUInt().toString(16)
        val tracks = runCatching { parseCatalog(get(src.manifestUrl), id) }
            .getOrElse { error("$CATALOG_FILE isn't a valid catalog (${it.message?.take(60)})") }
        return src.link to tracks
    }
}
