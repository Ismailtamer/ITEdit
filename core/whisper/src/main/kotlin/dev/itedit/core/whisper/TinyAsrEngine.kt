package dev.itedit.core.whisper

import dev.itedit.core.project.Transcripts
import org.json.JSONArray
import java.io.Closeable
import java.io.File

/**
 * One loaded TinyASR model (Rust library with a C API, built by CMake). Not thread-safe: one transcription at a
 * time. Everything runs on the device. It needs one chosen language: TinyASR never guesses it.
 */
class TinyAsrEngine private constructor(private var handle: Long) : Closeable {

    fun interface ProgressListener {
        fun onProgress(percent: Int)
    }

    /** Language codes this model file names, such as "en", "es". */
    val languages: List<String> get() = nativeLanguages(handle).lines().filter { it.isNotBlank() }

    /** Transcribes 16 kHz mono [samples] in [language]. Returns segments timed from the start, or null when aborted. */
    fun transcribe(samples: FloatArray, language: String, listener: ProgressListener? = null): List<Transcripts.Segment>? {
        check(handle != 0L) { "Model is closed" }
        val bytes = nativeTranscribe(handle, samples, language, CpuInfo.fastCores, listener) ?: return null
        val lines = String(bytes, Charsets.UTF_8).lines().filter { it.isNotBlank() }
        lines.firstOrNull { it.startsWith("E") }?.let { throw IllegalStateException("TinyASR: ${it.drop(1)}") }
        return lines.filter { it.startsWith("[") }.mapNotNull { piece ->
            val words = JSONArray(piece).let { arr ->
                (0 until arr.length()).map { arr.getJSONObject(it) }
            }.mapNotNull { w ->
                val text = w.optString("text").trim().ifEmpty { return@mapNotNull null }
                val start = (w.optDouble("start") * 1000).toLong()
                Transcripts.Word(start, maxOf(start, (w.optDouble("end") * 1000).toLong()), (if (w.optBoolean("join")) "" else " ") + text)
            }
            if (words.isEmpty()) null
            else Transcripts.Segment(words.first().startMs, words.last().endMs, words.joinToString("") { it.text }.trim(), words, language)
        }
    }

    /** Stops a running [transcribe] from another thread; it then returns null. */
    fun abort() {
        if (handle != 0L) nativeAbort(handle)
    }

    override fun close() {
        if (handle != 0L) nativeFree(handle)
        handle = 0
    }

    companion object {
        init {
            System.loadLibrary("ittinyasr")
        }

        /** Loads a model file (`.tzf`) and the Silero VAD file. Throws with the library's reason when they are not usable. */
        fun load(model: File, vad: File): TinyAsrEngine {
            val error = arrayOfNulls<String>(1)
            val h = nativeInit(model.absolutePath, vad.absolutePath, error)
            if (h == 0L) throw IllegalStateException("Couldn't load the TinyASR model: ${error[0] ?: "unknown reason"}. Try downloading it again.")
            return TinyAsrEngine(h)
        }

        @JvmStatic private external fun nativeInit(modelPath: String, vadPath: String, error: Array<String?>): Long
        @JvmStatic private external fun nativeFree(handle: Long)
        @JvmStatic private external fun nativeAbort(handle: Long)
        @JvmStatic private external fun nativeLanguages(handle: Long): String
        @JvmStatic private external fun nativeTranscribe(
            handle: Long, samples: FloatArray, language: String, threads: Int, listener: ProgressListener?,
        ): ByteArray?
    }
}
