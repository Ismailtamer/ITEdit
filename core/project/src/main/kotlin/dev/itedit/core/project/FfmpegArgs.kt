package dev.itedit.core.project

/**
 * FFmpeg command lines for the formats Media3 can't write (P2-08). Input is the MP4 the normal export renders.
 * Only filters and encoders in the LGPL ffmpeg-kit "full" build are used (libvpx, libopus, libmp3lame, palettegen).
 */
object FfmpegArgs {

    /** GIFs get big fast: cap the frame rate and the longest side. */
    const val GIF_MAX_FPS = 15
    const val GIF_MAX_SIDE = 480

    fun convert(format: ExportFormat, input: String, output: String, settings: ExportSettings): List<String> {
        val head = listOf("-y", "-hide_banner", "-i", input)
        val body = when (format) {
            ExportFormat.MP4 -> error("MP4 needs no conversion")
            ExportFormat.WEBM -> loudnessArgs(settings) + listOf(
                "-c:v", "libvpx-vp9", "-b:v", "${(settings.bitrateBps * WEBM_BITRATE_FACTOR).toInt()}",
                "-deadline", "realtime", "-cpu-used", "8", "-row-mt", "1",
                "-pix_fmt", "yuv420p", "-c:a", "libopus", "-b:a", "128k",
            )
            ExportFormat.GIF -> listOf("-an", "-filter_complex", gifFilter(settings), "-loop", "0")
            // The render's AAC track is kept as is: no second lossy encode.
            ExportFormat.M4A -> listOf("-vn") + audioCopyOr(settings) + listOf("-movflags", "+faststart")
            ExportFormat.MP3 -> listOf("-vn") + loudnessArgs(settings) + listOf("-c:a", "libmp3lame", "-q:a", "2")
            ExportFormat.WAV -> listOf("-vn") + loudnessArgs(settings) + listOf("-c:a", "pcm_s16le")
        }
        return head + body + output
    }

    /**
     * Final step of "Clear Social Export": tags Rec. 709 and moves the `moov` atom to the front (`+faststart`).
     * Without denoise the streams are copied (no quality loss); with it, a light LGPL `atadenoise` pass and an
     * openh264 High-profile encode at the same VBR target, capped at 1.5x for peaks.
     */
    fun socialFinish(input: String, output: String, settings: ExportSettings): List<String> {
        val tags = "h264_metadata=colour_primaries=1:transfer_characteristics=1:matrix_coefficients=1"
        val video = if (!settings.social) listOf("-c:v", "copy") else if (settings.socialDenoise) listOf(
            "-vf", "atadenoise=0a=0.02:0b=0.04:1a=0.02:1b=0.04:2a=0.02:2b=0.04", "-c:v", "libopenh264", "-profile:v", "high",
            "-b:v", "${settings.bitrateBps}", "-maxrate", "${settings.bitrateBps * 3 / 2}", "-pix_fmt", "yuv420p",
            "-color_primaries", "bt709", "-color_trc", "bt709", "-colorspace", "bt709",
        ) else listOf("-c:v", "copy", "-bsf:v", tags)
        return listOf("-y", "-hide_banner", "-i", input) + video + audioCopyOr(settings) + listOf("-movflags", "+faststart", output)
    }

    /** The MP4 export needs a final FFmpeg pass for Clear Social or a loudness target. */
    fun needsFinish(settings: ExportSettings): Boolean = settings.social || settings.loudness != 0

    /**
     * EBU R128 loudness (N-06): integrated target [lufs], true peak capped at -1.5 dBTP so nothing clips after
     * platform re-encoding. loudnorm works at 192 kHz internally, so the result is resampled back to 48 kHz.
     */
    fun loudnessFilter(lufs: Int): String = "loudnorm=I=$lufs:TP=-1.5:LRA=11,aresample=48000"

    private fun loudnessArgs(settings: ExportSettings): List<String> =
        if (settings.loudness == 0) emptyList() else listOf("-af", loudnessFilter(settings.loudness))

    /** Sound copied as rendered, or re-encoded to AAC through the loudness filter. */
    private fun audioCopyOr(settings: ExportSettings): List<String> =
        if (settings.loudness == 0) listOf("-c:a", "copy") else loudnessArgs(settings) + listOf("-c:a", "aac", "-b:a", "192k")

    /**
     * Embeds [cover] (a JPEG) as cover art without re-encoding: MP4/M4A write it as the `covr` atom, which Android
     * galleries and most players show as the thumbnail. [hasVideo] false for audio-only M4A.
     */
    fun attachCover(input: String, cover: String, output: String, hasVideo: Boolean): List<String> = listOf(
        "-y", "-hide_banner", "-i", input, "-i", cover, "-map", "0", "-map", "1", "-c", "copy",
        "-disposition:v:${if (hasVideo) 1 else 0}", "attached_pic", "-movflags", "+faststart", output,
    )

    /** One-pass palette: a per-video palette keeps GIF colors clean without a second decode. */
    fun gifFilter(settings: ExportSettings): String {
        val (w, h) = settings.size
        val fps = minOf(settings.fps, GIF_MAX_FPS)
        // Scale the longer side down to the cap; -2 keeps the other side even and in proportion.
        val scale = if (w >= h) "${minOf(w, GIF_MAX_SIDE)}:-2" else "-2:${minOf(h, GIF_MAX_SIDE)}"
        return "[0:v]fps=$fps,scale=$scale:flags=lanczos,split[a][b];[a]palettegen=stats_mode=diff[p];" +
            "[b][p]paletteuse=dither=bayer:bayer_scale=4:diff_mode=rectangle"
    }

    /** Progress 0..1 from FFmpeg's reported output time. */
    fun progress(timeMs: Double, durationUs: Long): Float =
        if (durationUs <= 0) 0f else (timeMs * 1000 / durationUs).toFloat().coerceIn(0f, 1f)

    /** VP9 reaches H.264 quality at roughly two thirds of the bitrate. */
    private const val WEBM_BITRATE_FACTOR = 0.67
}
