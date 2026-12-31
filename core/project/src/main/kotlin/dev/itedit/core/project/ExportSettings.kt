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
    /** The first clip's own shape: w and h come from [ExportSettings.originalW] and [ExportSettings.originalH]. */
    ORIGINAL(16, 9, "Original"),
}

@Serializable
data class ExportSettings(
    val codec: VideoCodec = VideoCodec.H264,
    /** Short side of the output in pixels: 720, 1080, 1440, 2160. */
    val shortSide: Int = 1080,
    val fps: Int = 30,
    val bitrateBps: Int = recommendedBitrate(1080, 30, VideoCodec.H264),
    val aspect: AspectRatio = AspectRatio.LANDSCAPE_16_9,
    /** Shape of the first main-track clip as shown (rotation applied); used by [AspectRatio.ORIGINAL]. 0 = unknown. */
    val originalW: Int = 0,
    val originalH: Int = 0,
    /** Draw the primary subtitle track's captions into the video. */
    val burnCaptions: Boolean = true,
    val format: ExportFormat = ExportFormat.MP4,
    /**
     * "Clear Social Export": H.264 High profile, VBR at a quality-targeted bitrate, Rec. 709 tags, `+faststart`
     * remux, so Facebook/Instagram/TikTok start playback fast and re-compress less. Set by [clearSocial].
     */
    val social: Boolean = false,
    /** With [social]: light temporal denoise (hqdn3d) before the final encode, so grain doesn't eat bitrate. */
    val socialDenoise: Boolean = false,
    /**
     * Keep HDR / 10-bit (N-41): HDR sources stay HDR through Media3's 16-bit float pipeline and are written as
     * 10-bit HEVC. Looks (LUTs), tone sliders and vignette are skipped in this mode; off = tone-map to SDR.
     */
    val hdr: Boolean = false,
    /** Loudness target in LUFS (N-06): -14 web/social, -16 podcasts, -23 broadcast; 0 = leave the mix as is. */
    val loudness: Int = 0,
    /** Detail sharpening on the finished frame (N-27), so footage scaled up to this resolution stays crisp. */
    val sharpen: Boolean = false,
    /** Set once the resolution was lifted to at least 1080p automatically (text and edges stay sharp); later choices are the user's. */
    val shortSideAuto: Boolean = false,
) {
    private val shapeW: Int get() = if (aspect == AspectRatio.ORIGINAL && originalW > 0 && originalH > 0) originalW else aspect.w
    private val shapeH: Int get() = if (aspect == AspectRatio.ORIGINAL && originalW > 0 && originalH > 0) originalH else aspect.h

    /** Frame width / height. */
    val frameAspect: Float get() = shapeW.toFloat() / shapeH

    /** Even width and height, as encoders require. */
    val size: Pair<Int, Int>
        get() {
            val landscape = shapeW >= shapeH
            val long = (shortSide.toLong() * maxOf(shapeW, shapeH) / minOf(shapeW, shapeH)).toInt()
            val (w, h) = if (landscape) long to shortSide else shortSide to long
            return (w / 2 * 2) to (h / 2 * 2)
        }

    fun estimatedBytes(durationUs: Long, audioBps: Int = 192_000): Long =
        (if (format.video) bitrateBps.toLong() + audioBps else audioOnlyBps(format)) * durationUs / 8 / 1_000_000

    /** GIF has no usable estimate (palette and motion decide); everything else is bitrate times length. */
    val hasSizeEstimate: Boolean get() = format != ExportFormat.GIF

    /** A cheaper fallback used once if an export stalls: next lower resolution, same everything else. */
    fun fallback(): ExportSettings? {
        val lower = SHORT_SIDES.filter { it < shortSide }.maxOrNull() ?: return null
        return copy(shortSide = lower, bitrateBps = recommendedBitrate(lower, fps, codec))
    }

    companion object {
        /** Typical audio-only bit rate: AAC 192k, MP3 VBR q2 (~190k), WAV 16-bit stereo 48 kHz. */
        fun audioOnlyBps(format: ExportFormat): Long = if (format == ExportFormat.WAV) 1_536_000L else 192_000L

        val SHORT_SIDES = listOf(720, 1080, 1440, 2160)
        val FRAME_RATES = listOf(24, 25, 30, 50, 60)

        /** LUFS targets offered at export, with what each is for. */
        val LOUDNESS_TARGETS = listOf(-14 to "Web", -16 to "Podcast", -23 to "Broadcast")

        /** Shapes the social platforms take as is; anything else becomes 16:9. */
        val SOCIAL_ASPECTS = listOf(AspectRatio.PORTRAIT_9_16, AspectRatio.PORTRAIT_4_5, AspectRatio.SQUARE_1_1, AspectRatio.LANDSCAPE_16_9)

        /** 1080p, fixed 30 fps, H.264, quality-targeted bitrate for [aspect]. */
        fun clearSocial(aspect: AspectRatio, denoise: Boolean = false, originalW: Int = 0, originalH: Int = 0): ExportSettings {
            val a = aspect.takeIf { it in SOCIAL_ASPECTS || (it == AspectRatio.ORIGINAL && originalW > 0) } ?: AspectRatio.LANDSCAPE_16_9
            val base = ExportSettings(VideoCodec.H264, 1080, 30, 0, a, originalW, originalH, social = true, socialDenoise = denoise)
            return base.copy(bitrateBps = socialBitrate(base.size))
        }

        /** About 0.1 bits per pixel per frame at 30 fps, kept in the 3..8 Mbps band platforms re-encode least. */
        fun socialBitrate(size: Pair<Int, Int>): Int =
            (size.first.toLong() * size.second * 30 * 0.1).toInt().coerceIn(3_000_000, 8_000_000)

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

/** The frame ratio lives in the document, so choosing one is an undo step and Undo/Redo bring the old one back. */
object FrameShape {
    fun of(doc: ProjectDocument): AspectRatio = AspectRatio.entries.firstOrNull { it.name == doc.outputAspect } ?: ExportSettings().aspect

    fun set(doc: ProjectDocument, aspect: AspectRatio): ProjectDocument = doc.copy(outputAspect = aspect.name)
}
