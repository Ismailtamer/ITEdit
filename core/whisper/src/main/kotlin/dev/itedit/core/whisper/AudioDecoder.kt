package dev.itedit.core.whisper

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import dev.itedit.core.project.Transcripts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteOrder

/** Decodes a source's audio between two source times to 16 kHz mono float, what Whisper takes (P3-01). */
object AudioDecoder {

    suspend fun mono16k(context: Context, uri: Uri, startUs: Long, endUs: Long): FloatArray = withContext(Dispatchers.Default) {
        var extractor: MediaExtractor? = null
        var codec: MediaCodec? = null
        try {
            val ex = MediaExtractor().also { extractor = it }
            ex.setDataSource(context, uri, null)
            val track = (0 until ex.trackCount).firstOrNull {
                ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IllegalStateException("This clip has no sound")
            ex.selectTrack(track)
            val format = ex.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME)
                ?: throw IllegalStateException("Audio track has no MIME type")
            val dec = MediaCodec.createDecoderByType(mime).also { codec = it }
            dec.configure(format, null, null, 0)
            dec.start()
            ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var encoding = AudioFormat.ENCODING_PCM_16BIT
            val expectedSamples = ((endUs - startUs).coerceAtLeast(0L) / 1_000L)
                .coerceAtMost(65_536L) * (Transcripts.WHISPER_RATE / 1_000)
            val resampler = StreamingResampler(
                initialRate = rate,
                targetRate = Transcripts.WHISPER_RATE,
                initialCapacity = expectedSamples.coerceIn(1024L, 1L shl 20).toInt(),
            )
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            while (true) {
                currentCoroutineContext().ensureActive()
                if (!inputDone) {
                    val i = dec.dequeueInputBuffer(TIMEOUT_US)
                    if (i >= 0) {
                        val buf = dec.getInputBuffer(i)!!
                        val size = ex.readSampleData(buf, 0)
                        if (size < 0 || ex.sampleTime > endUs) {
                            dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            dec.queueInputBuffer(i, 0, size, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val o = dec.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = dec.outputFormat
                        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) encoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        resampler.setInputRate(rate)
                    }
                    o >= 0 -> {
                        try {
                            if (info.size > 0 && channels > 0 && rate > 0) {
                                val buf = dec.getOutputBuffer(o)?.order(ByteOrder.nativeOrder())
                                if (buf != null) {
                                    buf.clear()
                                    buf.position(info.offset)
                                    buf.limit(info.offset + info.size)
                                    // Keep only samples inside [startUs, endUs), streaming straight to 16 kHz mono.
                                    val frameBytes = channels * if (encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
                                    val t = info.presentationTimeUs
                                    val frameUs = 1_000_000.0 / rate
                                    var frame = 0
                                    while (buf.remaining() >= frameBytes) {
                                        val at = t + (frame * frameUs).toLong()
                                        var sum = 0f
                                        for (c in 0 until channels) {
                                            sum += if (encoding == AudioFormat.ENCODING_PCM_FLOAT) buf.getFloat() else buf.getShort() / 32768f
                                        }
                                        if (at in startUs until endUs) resampler.push(sum / channels)
                                        frame++
                                    }
                                }
                            }
                        } finally {
                            dec.releaseOutputBuffer(o, false)
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
            resampler.finish()
            resampler.toArray()
        } finally {
            codec?.let {
                runCatching { it.stop() }
                runCatching { it.release() }
            }
            extractor?.let { runCatching { it.release() } }
        }
    }

    private const val TIMEOUT_US = 10_000L

    /**
     * Stateful streaming mono resampler to [targetRate] (16 kHz). Carries fractional phase across decoded
     * MediaCodec buffers so long clips stay sample-accurate without holding high-rate PCM in memory.
     */
    private class StreamingResampler(
        initialRate: Int,
        private val targetRate: Int,
        initialCapacity: Int,
    ) {
        private val out = FloatList(initialCapacity)
        private var inputRate = initialRate
        private var step = initialRate.toDouble() / targetRate

        // Downsampling state (inputRate > targetRate): fractional-area box filter.
        private var acc = 0.0
        private var filled = 0.0

        // Upsampling state (inputRate < targetRate): linear interpolation.
        private var hasPrev = false
        private var prev = 0f
        private var phase = 0.0

        fun setInputRate(rate: Int) {
            if (rate <= 0 || rate == inputRate) return
            finish()
            inputRate = rate
            step = rate.toDouble() / targetRate
            acc = 0.0
            filled = 0.0
            hasPrev = false
            prev = 0f
            phase = 0.0
        }

        fun push(sample: Float) {
            if (step <= 0.0) return
            when {
                inputRate == targetRate -> out.add(sample.coerceIn(-1f, 1f))
                inputRate > targetRate -> {
                    val need = step - filled
                    if (1.0 >= need) {
                        acc += sample * need
                        out.add((acc / step).toFloat().coerceIn(-1f, 1f))
                        val carry = 1.0 - need
                        acc = sample * carry
                        filled = carry
                    } else {
                        acc += sample
                        filled += 1.0
                    }
                }
                else -> {
                    if (!hasPrev) {
                        prev = sample
                        hasPrev = true
                        phase = 0.0
                        return
                    }
                    while (phase < 1.0) {
                        val v = prev + (sample - prev) * phase.toFloat()
                        out.add(v.coerceIn(-1f, 1f))
                        phase += step
                    }
                    phase -= 1.0
                    prev = sample
                }
            }
        }

        fun finish() {
            if (step <= 0.0) return
            if (inputRate < targetRate && hasPrev) {
                val tail = prev.coerceIn(-1f, 1f)
                while (phase < 1.0) {
                    out.add(tail)
                    phase += step
                }
                hasPrev = false
                phase = 0.0
            }
        }

        fun toArray(): FloatArray = out.toArray()
    }

    /** Growable float buffer without boxing. */
    private class FloatList(initialCapacity: Int) {
        private var data = FloatArray(initialCapacity.coerceAtLeast(1024))
        private var size = 0
        fun add(v: Float) {
            if (size == data.size) data = data.copyOf(data.size * 2)
            data[size++] = v
        }
        fun toArray(): FloatArray = data.copyOf(size)
    }
}
