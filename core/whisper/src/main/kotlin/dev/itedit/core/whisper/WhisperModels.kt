package dev.itedit.core.whisper

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Speech models (P3-01). Not bundled: downloaded once on an explicit tap from the whisper.cpp model repository on
 * Hugging Face into app storage, then used offline. Multilingual (Arabic included).
 */
object WhisperModels {

    /**
     * 5-bit quantized models: a third of the full-size files' download and memory, and faster on phones, with
     * nearly the same accuracy. [oldFile] is the full-size file earlier versions downloaded, deleted on upgrade.
     */
    enum class Model(val label: String, val file: String, val approxMb: Int, val oldFile: String) {
        TINY("Tiny (fastest)", "ggml-tiny-q5_1.bin", 31, "ggml-tiny.bin"),
        BASE("Base (balanced)", "ggml-base-q5_1.bin", 57, "ggml-base.bin"),
        SMALL("Small (best, slower)", "ggml-small-q5_1.bin", 181, "ggml-small.bin"),
    }

    private const val BASE_URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/"

    fun dir(context: Context): File = File(context.filesDir, "whisper")

    fun file(context: Context, model: Model): File = File(dir(context), model.file)

    fun installed(context: Context): List<Model> = Model.entries.filter { file(context, it).length() > MIN_BYTES }

    /** Frees the space of a downloaded [model]; it downloads again when next used. */
    fun delete(context: Context, model: Model) = file(context, model).delete().also { File(dir(context), model.oldFile).delete() }

    /** Downloads [model] (resumable is not needed: a failed download is simply retried). */
    suspend fun download(context: Context, model: Model, onProgress: (Int) -> Unit) {
        fetch(BASE_URL + model.file, file(context, model), MIN_BYTES, onProgress)
        File(dir(context), model.oldFile).delete()
    }

    /** Downloads a whisper.cpp model from [url] (an engine added from a GitHub link) to [target]. */
    suspend fun downloadTo(url: String, target: File, onProgress: (Int) -> Unit) = fetch(url, target, MIN_BYTES, onProgress)

    /** Same, for a smaller file: fails when fewer than [minBytes] arrive. */
    suspend fun downloadTo(url: String, target: File, minBytes: Long, onProgress: (Int) -> Unit) = fetch(url, target, minBytes, onProgress)

    /** Downloads [url] to [target] through a `.part` file; fails when fewer than [minBytes] arrive. */
    internal suspend fun fetch(url: String, target: File, minBytes: Long, onProgress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, target.name + ".part")
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 20_000
        conn.readTimeout = 30_000
        try {
            if (conn.responseCode !in 200..299) error("Download failed (HTTP ${conn.responseCode})")
            val total = conn.contentLengthLong
            var done = 0L
            var shown = -1
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val pct = if (total > 0) (done * 100 / total).toInt() else -1
                        if (pct != shown) { shown = pct; onProgress(pct) }
                    }
                }
            }
            if (done < minBytes || (total > 0 && done != total)) error("Download was incomplete. Try again.")
            if (!part.renameTo(target)) error("Couldn't save the model")
        } finally {
            conn.disconnect()
            part.delete()
        }
    }

    private const val MIN_BYTES = 10L * 1024 * 1024
}
