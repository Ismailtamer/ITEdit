package dev.itedit.core.whisper

import dev.itedit.core.project.Transcripts
import java.io.Closeable
import java.io.File
import java.util.concurrent.locks.ReentrantReadWriteLock

/**
 * Serializes access to a native C++ pointer across concurrent [withHandle]/[abort] readers and an exclusive [close]
 * writer. Both [withHandle] and [abort] take the shared read lock so [abort] can interrupt a running transcription
 * without deadlocking, while [close] takes the exclusive write lock and zeroes the handle before freeing so neither
 * operation can ever observe a freed pointer.
 */
internal class NativeHandleGate(
    initialHandle: Long,
    private val onAbort: (Long) -> Unit,
    private val onFree: (Long) -> Unit,
) {
    private val lock = ReentrantReadWriteLock()
    private var handle: Long = initialHandle

    fun <T> withHandle(block: (Long) -> T): T {
        val rl = lock.readLock()
        rl.lock()
        try {
            val h = handle
            check(h != 0L) { "Model is closed" }
            return block(h)
        } finally {
            rl.unlock()
        }
    }

    fun abort() {
        val rl = lock.readLock()
        rl.lock()
        try {
            val h = handle
            if (h != 0L) onAbort(h)
        } finally {
            rl.unlock()
        }
    }

    fun close() {
        val wl = lock.writeLock()
        wl.lock()
        try {
            val h = handle
            handle = 0L
            if (h != 0L) onFree(h)
        } finally {
            wl.unlock()
        }
    }
}

/**
 * One loaded whisper.cpp model (P3-01). Not thread-safe: one transcription at a time per engine. Everything runs
 * on the device; nothing is sent anywhere.
 */
class WhisperEngine private constructor(handle: Long) : Closeable {

    private val gate = NativeHandleGate(
        initialHandle = handle,
        onAbort = { nativeAbort(it) },
        onFree = { nativeFree(it) },
    )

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
        val bytes = gate.withHandle { h ->
            nativeTranscribe(h, samples, language, CpuInfo.fastCores, translate, prompt, listener)
        } ?: return null
        return Transcripts.parse(String(bytes, Charsets.UTF_8))
    }

    /** Stops a running [transcribe] from another thread; it then returns null. */
    fun abort() {
        gate.abort()
    }

    override fun close() {
        gate.close()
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
