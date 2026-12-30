package dev.itedit.feature.editor

import android.content.Context
import dev.itedit.core.ai.AddedEngine
import dev.itedit.core.ai.AddedEngines
import dev.itedit.core.whisper.WhisperModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Engines from a GitHub link (P3-01f): reads the repo's `itedit-engine.json`, or the whisper.cpp models in its
 * latest release. Network only on the user's tap. On-phone model files download the first time they are used.
 */
internal object EngineFinder {

    /** Engines the link offers. Throws [IllegalStateException] or [IllegalArgumentException] with a plain reason. */
    suspend fun find(link: String): List<AddedEngine> = withContext(Dispatchers.IO) {
        val source = AddedEngines.parseLink(link) ?: error("Paste a GitHub repo link, like github.com/owner/repo")
        val manifest = get(source.manifestUrl)
        if (manifest != null) return@withContext AddedEngines.fromManifest(manifest, source)
        val release = get(source.latestReleaseUrl)
        val found = release?.let { AddedEngines.fromRelease(it, source) }.orEmpty()
        found.ifEmpty {
            error(
                "No engine found there. A link only adds engines ITEdit can drive without running the repo's code: " +
                    "an ${AddedEngines.MANIFEST} file (online API or Whisper model) or Whisper models (ggml-*.bin) in the latest release. " +
                    "A code library such as a Rust or C engine can't be added by link; ask for it to be built into ITEdit instead.",
            )
        }
    }

    fun dir(context: Context, e: AddedEngine): File = File(context.filesDir, "engines/${e.id}")

    fun modelFile(context: Context, e: AddedEngine): File = File(dir(context, e), "model.bin")

    /** Downloads the engine's model file if it isn't on the phone yet, and checks its sha256 when given. */
    suspend fun ensureModel(context: Context, e: AddedEngine, onProgress: (Int) -> Unit): File {
        val target = modelFile(context, e)
        if (target.exists()) return target
        val file = e.files.single()
        WhisperModels.downloadTo(file.url, target, onProgress)
        val want = file.sha256?.lowercase() ?: return target
        if (withContext(Dispatchers.IO) { sha256(target) } != want) {
            target.delete()
            error("${e.name}: the downloaded model doesn't match its sha256, so it was deleted")
        }
        return target
    }

    /** Deletes the engine's downloaded files. */
    fun deleteFiles(context: Context, e: AddedEngine) {
        dir(context, e).deleteRecursively()
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** GET [url] as text; null on 404. Small replies only (manifests, release lists). */
    private fun get(url: String): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("User-Agent", "ITEdit")
            conn.setRequestProperty("Accept", "application/json, text/plain")
            val code = conn.responseCode
            if (code == 404) return null
            if (code !in 200..299) error("GitHub answered HTTP $code. Try again later.")
            val out = java.io.ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_BYTES) error("That file is too big to be an engine description")
                }
            }
            return out.toString("UTF-8")
        } catch (e: FileNotFoundException) {
            return null
        } finally {
            conn.disconnect()
        }
    }

    private const val MAX_BYTES = 512 * 1024
}
