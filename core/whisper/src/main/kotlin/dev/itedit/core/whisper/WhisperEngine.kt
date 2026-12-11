package dev.itedit.core.whisper

import dev.itedit.core.project.Transcripts
import java.io.Closeable
import java.io.File

/**
 * One loaded whisper.cpp model (P3-01). Not thread-safe: one transcription at a time per engine. Everything runs
 * on the device; nothing is sent anywhere.
 */
class WhisperEngine private constructor(private var handle: Long) : Closeable {

    fun interface ProgressListener {
        fun onProgress(percent: Int)
    }

    /**
     * Transcribes 16 kHz mono [samples]. [language] is an ISO code such as "en" or "ar", or "auto". Returns
     * segments timed from the start of [samples], or null when [abort] was called. [prompt] primes the model's
     * style, e.g. to keep filler words.
     */
    fun transcribe(
        samples: FloatArray,
        language: String,
        translate: Boolean = false,
        listener: ProgressListener? = null,
        prompt: String? = null,
    ): List<Transcripts.Segment>? {
        check(handle != 0L) { "Model is closed" }
        val threads = CpuInfo.fastCores
        val bytes = nativeTranscribe(handle, samples, language, threads, translate, prompt, listener) ?: return null
        return Transcripts.parse(String(bytes, Charsets.UTF_8))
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
            // ARMv8.2 phones get the build with dot product and half-precision maths; older ones the plain build.
            System.loadLibrary(if (CpuInfo.hasFastMath) "itwhisper_fast" else "itwhisper")
        }

        /** Loads a ggml model file. Throws when the file is not a usable model. */
        fun load(model: File): WhisperEngine {
            val h = nativeInit(model.absolutePath)
            if (h == 0L) throw IllegalStateException("Couldn't load the speech model. Try downloading it again.")
            return WhisperEngine(h)
        }

        @JvmStatic private external fun nativeInit(modelPath: String): Long
        @JvmStatic private external fun nativeFree(handle: Long)
        @JvmStatic private external fun nativeAbort(handle: Long)
        @JvmStatic private external fun nativeTranscribe(
            handle: Long, samples: FloatArray, language: String, threads: Int, translate: Boolean, prompt: String?, listener: ProgressListener?,
        ): ByteArray?
    }
}
