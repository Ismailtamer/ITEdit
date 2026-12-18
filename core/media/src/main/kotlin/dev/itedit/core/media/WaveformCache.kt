package dev.itedit.core.media

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import dev.itedit.core.project.MediaRef
import dev.itedit.core.project.PeakAccumulator
import dev.itedit.core.project.Waveform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap

/**
 * Audio peaks for the timeline. [get] never blocks: it returns null, decodes in the background
 * (MediaExtractor + MediaCodec to PCM, one file at a time), caches the result in memory and in the app cache
 * (keyed by media id and size, so a replaced file is decoded again), then calls [onLoaded].
 */
class WaveformCache(
    context: Context,
    private val resolveUri: (String) -> Uri = Uri::parse,
    private val onLoaded: () -> Unit,
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val dir = File(appContext.cacheDir, "waveforms")
    private val memory = ConcurrentHashMap<String, Waveform>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val failed = ConcurrentHashMap.newKeySet<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val permits = Semaphore(1)

    fun get(media: MediaRef): Waveform? {
        val key = "${media.id}-${media.sizeBytes}"
        memory[key]?.let { return it }
        if (key !in failed && inFlight.add(key)) {
            scope.launch {
                val wf = try {
                    permits.withPermit { loadOrDecode(key, media) }
                } catch (e: CancellationException) {
                    inFlight.remove(key)
                    throw e
                } catch (e: Exception) {
                    null
                }
                if (wf != null) memory[key] = wf else failed.add(key)
                inFlight.remove(key)
                if (wf != null && scope.isActive) mainHandler.post { if (scope.isActive) onLoaded() }
            }
        }
        return null
    }

    fun release() {
        scope.cancel()
        mainHandler.removeCallbacksAndMessages(null)
    }

    private suspend fun loadOrDecode(key: String, media: MediaRef): Waveform? {
        val file = File(dir, "$key.wf")
        if (file.exists()) Waveform.decode(file.readBytes())?.let { return it }
        val wf = decode(resolveUri(media.bundledPath ?: media.originalUri)) ?: return null
        dir.mkdirs()
        val tmp = File(dir, "$key.tmp")
        tmp.writeBytes(wf.encode())
        tmp.renameTo(file)
        return wf
    }

    private suspend fun decode(uri: Uri): Waveform? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(appContext, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()

            var acc: PeakAccumulator? = null
            var floatPcm = false
            val info = MediaCodec.BufferInfo()
            var shorts = ShortArray(0)
            var inputDone = false
            while (true) {
                currentCoroutineContext().ensureActive()
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inIndex >= 0) {
                        val buf = codec.getInputBuffer(inIndex)!!
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIndex = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val out = codec.outputFormat
                        floatPcm = out.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            out.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        // Keep peaks already gathered if buffers arrived before the format change.
                        if (acc == null) {
                            acc = PeakAccumulator(
                                out.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                                out.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                            )
                        }
                    }
                    outIndex >= 0 -> {
                        val buf = codec.getOutputBuffer(outIndex)!!.order(ByteOrder.nativeOrder())
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val a = acc ?: PeakAccumulator(
                            format.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                            format.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                        ).also { acc = it }
                        if (floatPcm) {
                            val floats = buf.asFloatBuffer()
                            val n = floats.remaining()
                            if (shorts.size < n) shorts = ShortArray(n)
                            for (i in 0 until n) shorts[i] = (floats.get(i).coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
                            a.add(shorts, n)
                        } else {
                            val pcm = buf.asShortBuffer()
                            val n = pcm.remaining()
                            if (shorts.size < n) shorts = ShortArray(n)
                            pcm.get(shorts, 0, n)
                            a.add(shorts, n)
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return a.finish()
                    }
                }
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    private companion object {
        const val TIMEOUT_US = 10_000L
    }
}
