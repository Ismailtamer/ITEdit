package dev.itedit.core.media

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import dev.itedit.core.project.SpectrumAnalyzer
import dev.itedit.core.project.SpectrumTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap

/**
 * Spectrum data of the audio behind audio visualizer layers, analysed once per file (MediaExtractor + MediaCodec to
 * PCM, then [SpectrumAnalyzer]) and kept in memory and in the app cache. The editor preview and the export both read
 * [track]; the export calls [ensure] first so every frame has data.
 */
object SpectrumStore {
    private val memory = ConcurrentHashMap<String, SpectrumTrack>()
    private val failed = ConcurrentHashMap.newKeySet<String>()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _version = MutableStateFlow(0)

    /** Bumped when a file finishes, so previews redraw. */
    val version: StateFlow<Int> = _version

    fun track(key: String): SpectrumTrack? = memory[key]

    /** Starts analysing in the background unless done or running. */
    fun prepare(context: Context, key: String, uri: String) {
        if (key.isEmpty() || memory.containsKey(key) || key in failed || !inFlight.add(key)) return
        scope.launch {
            try { ensure(context, key, uri) } catch (e: Exception) { failed.add(key) } finally { inFlight.remove(key) }
        }
    }

    /** Analyses (or loads) the audio and returns whether data is available. */
    suspend fun ensure(context: Context, key: String, uri: String): Boolean = withContext(Dispatchers.IO) {
        if (key.isEmpty()) return@withContext false
        memory[key]?.let { return@withContext true }
        lock.withLock {
            memory[key]?.let { return@withLock true }
            val app = context.applicationContext
            val dir = File(app.cacheDir, "spectra")
            val file = File(dir, key.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".spc")
            val track = runCatching { if (file.exists()) SpectrumTrack.decode(file.readBytes()) else null }.getOrNull()
                ?: decode(app, Uri.parse(uri))?.also { runCatching { dir.mkdirs(); file.writeBytes(it.encode()) } }
            if (track == null) { failed.add(key); false } else { memory[key] = track; _version.value++; true }
        }
    }

    private suspend fun decode(context: Context, uri: Uri): SpectrumTrack? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()

            var analyzer: SpectrumAnalyzer? = null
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
                        if (analyzer == null) {
                            analyzer = SpectrumAnalyzer(out.getInteger(MediaFormat.KEY_SAMPLE_RATE), out.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
                        }
                    }
                    outIndex >= 0 -> {
                        val buf = codec.getOutputBuffer(outIndex)!!.order(ByteOrder.nativeOrder())
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        val a = analyzer ?: SpectrumAnalyzer(
                            format.getInteger(MediaFormat.KEY_SAMPLE_RATE), format.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                        ).also { analyzer = it }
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
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    private const val TIMEOUT_US = 10_000L
}
