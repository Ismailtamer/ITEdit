package dev.itedit.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One format yt-dlp lists for a page. Codec strings are "none" for a missing stream, blank when unknown. */
data class FormatInfo(
    val id: String,
    val ext: String,
    val vcodec: String,
    val acodec: String,
    val height: Int,
    val abr: Double,
    /** HLS/DASH manifest: downloadable by yt-dlp, but used only when no plain file exists. */
    val manifest: Boolean = false,
) {
    private val unknown get() = vcodec.isBlank() && acodec.isBlank()
    val hasVideo get() = unknown || (vcodec.isNotBlank() && vcodec != "none")
    val hasAudio get() = unknown || (acodec.isNotBlank() && acodec != "none")
    val isH264 get() = vcodec.startsWith("avc1") || vcodec.startsWith("h264")
}

/** What the on-device downloader fetches for a page. */
sealed interface YtDlpPlan {
    /** One format that already holds what is wanted. */
    data class Single(val formatId: String) : YtDlpPlan
    /** Best video-only and audio-only formats, joined with FFmpeg stream copy into a file with [ext]. */
    data class Merge(val videoId: String, val audioId: String, val ext: String) : YtDlpPlan
}

/** Reads yt-dlp's `--dump-single-json` and picks formats. Pure, so it is unit-tested. */
object YtDlpFormats {
    private val json = Json { ignoreUnknownKeys = true }

    class Page(val title: String, val formats: List<FormatInfo>)

    fun parse(body: String): Page {
        val o = runCatching { json.parseToJsonElement(body.trim().lines().last { it.isNotBlank() }).jsonObject }.getOrNull()
            ?: error("yt-dlp gave no page information.")
        fun str(e: JsonObject, k: String) = e[k]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }.orEmpty()
        fun num(e: JsonObject, k: String) = e[k]?.let { runCatching { it.jsonPrimitive.doubleOrNull }.getOrNull() } ?: 0.0
        val formats = (o["formats"] as? JsonArray).orEmpty().mapNotNull { f ->
            val e = f as? JsonObject ?: return@mapNotNull null
            val id = str(e, "format_id").ifEmpty { return@mapNotNull null }
            // Storyboards ("mhtml") are not media files.
            val ext = str(e, "ext")
            if (ext == "mhtml") return@mapNotNull null
            val proto = str(e, "protocol")
            FormatInfo(id, ext, str(e, "vcodec"), str(e, "acodec"), num(e, "height").toInt(), num(e, "abr"), proto.startsWith("m3u8") || proto.startsWith("http_dash_segments"))
        }
        return Page(str(o, "title").ifEmpty { "download" }, formats)
    }

    /** The plan for [formats], never above [maxHeight] pixels tall; null when nothing usable is listed. */
    fun plan(formats: List<FormatInfo>, mode: LinkMode, maxHeight: Int = 1080): YtDlpPlan? =
        plainPlan(formats.filter { !it.manifest }, mode, maxHeight) ?: plainPlan(formats.filter { it.manifest }, mode, maxHeight)

    private fun plainPlan(formats: List<FormatInfo>, mode: LinkMode, maxHeight: Int): YtDlpPlan? {
        val audioOnly = formats.filter { it.hasAudio && !it.hasVideo }
        val bestAudio = audioOnly.maxWithOrNull(compareBy<FormatInfo>({ it.ext == "m4a" }, { it.abr }))
        if (mode == LinkMode.AUDIO) {
            return (bestAudio ?: formats.firstOrNull { it.hasAudio })?.let { YtDlpPlan.Single(it.id) }
        }
        fun sizeKey() = compareBy<FormatInfo>({ it.height }, { it.isH264 }, { it.ext == "mp4" })
        val withinLimit = formats.filter { it.height <= maxHeight || it.height == 0 }
        val progressive = withinLimit.filter { it.hasVideo && it.hasAudio }.maxWithOrNull(sizeKey())
        val videoOnly = withinLimit.filter { it.hasVideo && !it.hasAudio }.maxWithOrNull(sizeKey())
        if (videoOnly != null && bestAudio != null && (progressive == null || videoOnly.height > progressive.height)) {
            // MP4 holds H.264 + AAC; anything else goes into MKV, which takes every codec.
            val ext = if (videoOnly.ext == "mp4" && bestAudio.ext == "m4a") "mp4" else "mkv"
            return YtDlpPlan.Merge(videoOnly.id, bestAudio.id, ext)
        }
        return progressive?.let { YtDlpPlan.Single(it.id) }
    }
}
