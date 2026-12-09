package dev.itedit.core.project

import kotlinx.serialization.Serializable

enum class VideoCodec(val mimeType: String) { H264("video/avc"), H265("video/hevc") }

/**
 * Output file type. MP4 comes straight from Media3; the others are converted from that MP4 by FFmpeg (P2-08).
 */
enum class ExportFormat(val label: String, val extension: String, val mimeType: String, val video: Boolean) {
    MP4("MP4", "mp4", "video/mp4", true),
    WEBM("WebM (VP9)", "webm", "video/webm", true),
    GIF("GIF", "gif", "image/gif", true),
    M4A("M4A audio (AAC)", "m4a", "audio/mp4", false),
    MP3("MP3 audio", "mp3", "audio/mpeg", false),
    WAV("WAV audio", "wav", "audio/wav", false),
}

/** Output frame shape. Content is letterboxed into it (crop-to-fill arrives with Phase 2 transforms). */
enum class AspectRatio(val w: Int, val h: Int, val label: String) {
    LANDSCAPE_16_9(16, 9, "16:9"),
    PORTRAIT_9_16(9, 16, "9:16"),
    SQUARE_1_1(1, 1, "1:1"),
    PORTRAIT_4_5(4, 5, "4:5"),
    CINEMA_235(235, 100, "2.35:1"),
}

@Serializable
data class ExportSettings(
    val codec: VideoCodec = VideoCodec.H264,
    /** Short side of the output in pixels: 720, 1080, 1440, 2160. */
    val shortSide: Int = 1080,
    val fps: Int = 30,
    val bitrateBps: Int = recommendedBitrate(1080, 30, VideoCodec.H264),
    val aspect: AspectRatio = AspectRatio.LANDSCAPE_16_9,
    /** Draw the primary subtitle track's captions into the video. */
    val burnCaptions: Boolean = true,
    val format: ExportFormat = ExportFormat.MP4,
) {
    /** Even width and height, as encoders require. */
    val size: Pair<Int, Int>
        get() {
            val landscape = aspect.w >= aspect.h
            val long = (shortSide.toLong() * maxOf(aspect.w, aspect.h) / minOf(aspect.w, aspect.h)).toInt()
            val (w, h) = if (landscape) long to shortSide else shortSide to long
            return (w / 2 * 2) to (h / 2 * 2)
        }

    fun estimatedBytes(durationUs: Long, audioBps: Int = 192_000): Long =
        (bitrateBps.toLong() + audioBps) * durationUs / 8 / 1_000_000

    /** A cheaper fallback used once if an export stalls: next lower resolution, same everything else. */
    fun fallback(): ExportSettings? {
        val lower = SHORT_SIDES.filter { it < shortSide }.maxOrNull() ?: return null
        return copy(shortSide = lower, bitrateBps = recommendedBitrate(lower, fps, codec))
    }

    companion object {
        val SHORT_SIDES = listOf(720, 1080, 1440, 2160)
        val FRAME_RATES = listOf(24, 25, 30, 60)

        /** Roughly YouTube-recommended SDR bitrates; HEVC needs ~35% less for similar quality. */
        fun recommendedBitrate(shortSide: Int, fps: Int, codec: VideoCodec): Int {
            val base = when {
                shortSide <= 720 -> 6_000_000
                shortSide <= 1080 -> 10_000_000
                shortSide <= 1440 -> 18_000_000
                else -> 40_000_000
            }
            val fpsFactor = if (fps > 30) 1.5 else 1.0
            val codecFactor = if (codec == VideoCodec.H265) 0.65 else 1.0
            return (base * fpsFactor * codecFactor).toInt()
        }
    }
}
