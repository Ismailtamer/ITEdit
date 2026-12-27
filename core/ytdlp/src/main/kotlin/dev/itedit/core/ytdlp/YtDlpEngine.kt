package dev.itedit.core.ytdlp

import android.content.Context
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import dev.itedit.core.ai.LinkMode
import dev.itedit.core.ai.LinkPlugins
import dev.itedit.core.ai.YtDlpFormats
import dev.itedit.core.ai.YtDlpPlan
import dev.itedit.core.ffmpeg.Ffmpeg
import java.io.File
import java.io.IOException

/**
 * Downloads from page links (YouTube, TikTok, Instagram, X, Facebook, Vimeo, ...) on the phone itself with yt-dlp,
 * no server or key. Sites change often, so yt-dlp updates itself from its own releases: by hand with [update] and
 * automatically once (then retrying) when a download fails and the last update is older than [STALE_MS].
 * All calls block: run them off the main thread.
 */
object YtDlpEngine {
    private const val PREFS = "ytdlp"
    private const val LAST_UPDATE = "last_update"
    private const val STALE_MS = 12 * 3_600_000L
    private val lock = Any()
    private var ready = false

    private fun init(c: Context) = synchronized(lock) {
        if (!ready) {
            try {
                YoutubeDL.getInstance().init(c.applicationContext)
            } catch (e: YoutubeDLException) {
                throw IOException("The on-device downloader couldn't start: ${e.message}", e)
            }
            ready = true
        }
    }

    /** Installed yt-dlp version, e.g. "2026.12.01". */
    fun version(c: Context): String {
        init(c)
        return YoutubeDL.getInstance().versionName(c.applicationContext).orEmpty().ifBlank { "unknown" }
    }

    /** Fetches the newest yt-dlp release; returns a one-line result for the user. */
    fun update(c: Context): String {
        init(c)
        val status = try {
            YoutubeDL.getInstance().updateYoutubeDL(c.applicationContext, YoutubeDL.UpdateChannel.STABLE)
        } catch (e: YoutubeDLException) {
            throw IOException("Couldn't update: ${plainError(e)}", e)
        }
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(LAST_UPDATE, System.currentTimeMillis()).apply()
        val v = version(c)
        return if (status == YoutubeDL.UpdateStatus.DONE) "Updated to $v" else "Already the newest ($v)"
    }

    /**
     * Downloads [link] into [outDir] and returns the files. Video mode joins the best video and audio streams
     * (up to 1080p) when the site serves them apart. Reports plain-words steps through [onStatus].
     */
    suspend fun fetch(c: Context, link: String, mode: LinkMode, outDir: File, onStatus: (String) -> Unit): List<File> {
        init(c)
        outDir.mkdirs()
        onStatus("Looking up the link...")
        val page = withAutoUpdate(c) { YtDlpFormats.parse(run(YoutubeDLRequest(link).addOption("--dump-single-json").addOption("--no-playlist").addOption("--no-warnings")) {}) }
        val plan = YtDlpFormats.plan(page.formats, mode) ?: throw IOException("Nothing downloadable was found on that page.")
        // "%" would be read as an output-template field by yt-dlp.
        val stem = LinkPlugins.safeName(page.title + ".x", "x").removeSuffix(".x").replace("%", "").take(80).ifBlank { "download" }
        fun get(formatId: String, name: String): File {
            onStatus("Downloading...")
            withAutoUpdate(c) {
                run(
                    YoutubeDLRequest(link).addOption("-f", formatId).addOption("-o", "${outDir.absolutePath}/$name.%(ext)s")
                        .addOption("--no-playlist").addOption("--no-mtime").addOption("--no-warnings"),
                ) { pct -> onStatus("Downloading ${pct.toInt()}%") }
            }
            return outDir.listFiles { f -> f.name.startsWith("$name.") && !f.name.endsWith(".part") && !f.name.endsWith(".ytdl") }
                .orEmpty().maxByOrNull { it.lastModified() } ?: throw IOException("The download finished but no file was saved.")
        }
        return when (plan) {
            is YtDlpPlan.Single -> listOf(get(plan.formatId, stem))
            is YtDlpPlan.Merge -> {
                val out = File(outDir, "$stem.${plan.ext}").let { if (it.exists()) File(outDir, "$stem-${System.currentTimeMillis() % 100000}.${plan.ext}") else it }
                var video: File? = null
                var audio: File? = null
                try {
                    video = get(plan.videoId, "$stem-video")
                    audio = get(plan.audioId, "$stem-audio")
                    onStatus("Joining video and audio...")
                    Ffmpeg.run(listOf("-y", "-i", video.absolutePath, "-i", audio.absolutePath, "-map", "0:v:0", "-map", "1:a:0", "-c", "copy", out.absolutePath), 1L)
                } finally {
                    video?.delete(); audio?.delete()
                }
                if (!out.isFile || out.length() == 0L) throw IOException("Joining video and audio failed.")
                listOf(out)
            }
        }
    }

    private fun run(request: YoutubeDLRequest, onPercent: (Float) -> Unit): String =
        YoutubeDL.getInstance().execute(request, null) { progress, _, _ -> onPercent(progress) }.out

    private fun <T> withAutoUpdate(c: Context, block: () -> T): T = try {
        block()
    } catch (e: YoutubeDLException) {
        val last = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(LAST_UPDATE, 0L)
        if (System.currentTimeMillis() - last < STALE_MS) throw IOException(plainError(e), e)
        runCatching { update(c) }
        try { block() } catch (e2: YoutubeDLException) { throw IOException(plainError(e2), e2) }
    }

    /** The last "ERROR:" line yt-dlp printed, without its prefix. */
    private fun plainError(e: Exception): String {
        val text = e.message.orEmpty()
        val line = text.lines().lastOrNull { it.contains("ERROR:") }?.substringAfter("ERROR:")?.trim()
        val msg = line ?: text.lines().lastOrNull { it.isNotBlank() }.orEmpty()
        return when {
            msg.contains("Sign in", true) || msg.contains("login", true) || msg.contains("cookies", true) ->
                "This post needs a login (private, age-limited or Instagram). It can't be downloaded without one."
            msg.contains("Unsupported URL", true) -> "This link isn't supported."
            msg.isBlank() -> "The download failed."
            else -> msg.take(200)
        }
    }
}
