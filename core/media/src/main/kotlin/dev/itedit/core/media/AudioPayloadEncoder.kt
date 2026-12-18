package dev.itedit.core.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import dev.itedit.core.project.Transcripts
import java.io.File
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Compresses mono float PCM into AAC-LC inside an MP4/M4A container for fast cloud ASR uploads.
 * Returns null on empty input or any encoder/muxer error so callers fall back cleanly to WAV.
 */
object AudioPayloadEncoder {

    private const val TIMEOUT_US = 10_000L
    private const val MAX_INPUT_BYTES = 16_384
    private const val MAX_DRAIN_IDLE_LOOPS = 500

    fun encodeM4a(
        context: Context,
        pcm: FloatArray,
        sampleRate: Int = Transcripts.WHISPER_RATE,
        bitrateBps: Int = 48_000,
    ): ByteArray? {
        if (pcm.isEmpty() || sampleRate <= 0 || bitrateBps <= 0) return null
        var tempFile: File? = null
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var codecStarted = false
        var muxerStarted = false
        try {
            val outFile = File.createTempFile("asr-", ".m4a", context.cacheDir).also { tempFile = it }
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_INPUT_BYTES)
            }
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also { codec = it }
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            codecStarted = true

            val m = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { muxer = it }
            val info = MediaCodec.BufferInfo()
            var sampleOffset = 0
            var inputDone = false
            var outputDone = false
            var trackIndex = -1
            var wroteSample = false
            var lastPtsUs = 0L
            var drainIdleLoops = 0

            while (!outputDone) {
                if (Thread.currentThread().isInterrupted) return null
                var fedInput = false
                if (!inputDone) {
                    val inIndex = encoder.dequeueInputBuffer(TIMEOUT_US)
                    if (inIndex >= 0) {
                        fedInput = true
                        drainIdleLoops = 0
                        val inBuf = encoder.getInputBuffer(inIndex)
                        if (inBuf == null) return null
                        if (sampleOffset >= pcm.size) {
                            val ptsUs = sampleOffset * 1_000_000L / sampleRate
                            encoder.queueInputBuffer(inIndex, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            inBuf.clear()
                            inBuf.order(ByteOrder.nativeOrder())
                            val maxSamples = inBuf.remaining() / 2
                            if (maxSamples <= 0) return null
                            val count = minOf(maxSamples, pcm.size - sampleOffset)
                            val ptsUs = sampleOffset * 1_000_000L / sampleRate
                            for (i in 0 until count) {
                                val s = (pcm[sampleOffset + i].coerceIn(-1f, 1f) * Short.MAX_VALUE).roundToInt().toShort()
                                inBuf.putShort(s)
                            }
                            sampleOffset += count
                            encoder.queueInputBuffer(inIndex, 0, count * 2, ptsUs, 0)
                        }
                    }
                }

                var firstDrain = true
                while (!outputDone) {
                    val outTimeout = if (firstDrain && (inputDone || !fedInput)) TIMEOUT_US else 0L
                    firstDrain = false
                    val outIndex = encoder.dequeueOutputBuffer(info, outTimeout)
                    when {
                        outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if ((inputDone || !fedInput) && ++drainIdleLoops > MAX_DRAIN_IDLE_LOOPS) return null
                            break
                        }
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            drainIdleLoops = 0
                            if (muxerStarted) return null
                            trackIndex = m.addTrack(encoder.outputFormat)
                            m.start()
                            muxerStarted = true
                        }
                        outIndex >= 0 -> {
                            drainIdleLoops = 0
                            try {
                                val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                                if (!isConfig && info.size > 0) {
                                    if (!muxerStarted) {
                                        trackIndex = m.addTrack(encoder.outputFormat)
                                        m.start()
                                        muxerStarted = true
                                    }
                                    val outBuf = encoder.getOutputBuffer(outIndex)
                                    if (outBuf != null) {
                                        outBuf.clear()
                                        outBuf.position(info.offset)
                                        outBuf.limit(info.offset + info.size)
                                        if (info.presentationTimeUs < lastPtsUs) {
                                            info.presentationTimeUs = lastPtsUs
                                        }
                                        lastPtsUs = info.presentationTimeUs
                                        m.writeSampleData(trackIndex, outBuf, info)
                                        wroteSample = true
                                    }
                                }
                                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    outputDone = true
                                }
                            } finally {
                                encoder.releaseOutputBuffer(outIndex, false)
                            }
                        }
                        else -> break
                    }
                }
            }

            if (!muxerStarted || !wroteSample) return null
            // Stop and release muxer before reading the file so the MP4 moov atom is flushed.
            m.stop()
            muxerStarted = false
            m.release()
            muxer = null
            return outFile.readBytes().takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            return null
        } finally {
            codec?.let { c ->
                if (codecStarted) runCatching { c.stop() }
                runCatching { c.release() }
            }
            muxer?.let { m ->
                if (muxerStarted) runCatching { m.stop() }
                runCatching { m.release() }
            }
            tempFile?.delete()
        }
    }
}
