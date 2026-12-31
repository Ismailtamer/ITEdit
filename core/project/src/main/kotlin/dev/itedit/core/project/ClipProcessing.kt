package dev.itedit.core.project

import dev.itedit.core.timeline.EditException
import kotlin.math.roundToInt

/**
 * Rendered clip treatments that need FFmpeg (P2-18, N-02). Each writes a new file that replaces the clip's media.
 * [audioOnly] treatments filter the sound of the whole source file and copy the picture untouched, so the file
 * keeps the source's timing and the clip keeps its source range (other clips on the same media are unaffected).
 */
enum class ClipProcess(val label: String, val audioOnly: Boolean = false, val imageOk: Boolean = false) {
    REVERSE("Reverse"),
    STABILIZE("Stabilize"),
    SMOOTH_SLOWMO("Smooth slow-mo"),
    CLEAN_AUDIO("Clean audio", audioOnly = true),
    /** One-tap Polish (sound step): Clean audio plus one loudness for the clip. */
    POLISH_SOUND("Polish sound", audioOnly = true),
    ISOLATE_VOICE("Isolate voice", audioOnly = true),
    NOISE_CANCEL("Noise cancel", audioOnly = true),
    REMOVE_WIND("Reduce wind", audioOnly = true),
    /** DeepFilterNet network on the phone (N-02+): runs in `ClipJobService`, not through [ClipProcessing.audioFilter]. */
    AI_NOISE_CANCEL("AI noise cancel", audioOnly = true),
    // Voice effects (N-05); same length as the source, so the clip keeps its place.
    VOICE_ROBOT("Robot", audioOnly = true),
    VOICE_CHIPMUNK("Chipmunk", audioOnly = true),
    VOICE_DEEP("Deep", audioOnly = true),
    VOICE_ECHO("Echo", audioOnly = true),
    VOICE_RADIO("Radio", audioOnly = true),
    // Upscaling (N-27): fast = Lanczos + sharpen, AI = 4x super-resolution network; photos and video.
    UPSCALE_FAST("Upscale", imageOk = true),
    UPSCALE_AI("AI upscale", imageOk = true),
    ;

    companion object {
        val VOICE_EFFECTS = listOf(VOICE_ROBOT, VOICE_CHIPMUNK, VOICE_DEEP, VOICE_ECHO, VOICE_RADIO)
    }
}

/**
 * FFmpeg plans for [ClipProcess]. Only LGPL filters: `reverse`/`areverse`, `deshake`, `minterpolate`; video is
 * encoded with openh264 (BSD) and AAC. Reverse runs in short chunks so a long clip never sits in memory whole.
 */
object ClipProcessing {

    const val REVERSE_CHUNK_US = 2_000_000L
    const val MAX_SHORT_SIDE = 1080
    const val MAX_SMOOTH_FPS = 240

    /** Source ranges to reverse one by one, last range first, so concatenating the results plays backwards. */
    fun reverseChunks(startUs: Long, endUs: Long, chunkUs: Long = REVERSE_CHUNK_US): List<Pair<Long, Long>> {
        require(endUs > startUs && chunkUs > 0)
        val out = mutableListOf<Pair<Long, Long>>()
        var from = startUs
        while (from < endUs) {
            out += from to minOf(endUs, from + chunkUs)
            from += chunkUs
        }
        return out.reversed()
    }

    /** Keeps the short side at most [MAX_SHORT_SIDE] and both sides even. */
    val SCALE = "scale='if(gte(iw,ih),-2,min(iw,$MAX_SHORT_SIDE))':'if(gte(iw,ih),min(ih,$MAX_SHORT_SIDE),-2)'"

    private fun range(input: String, fromUs: Long, toUs: Long) =
        listOf("-y", "-hide_banner", "-ss", seconds(fromUs), "-to", seconds(toUs), "-i", input)

    private fun encode(bitrateBps: Int) = listOf(
        "-c:v", "libopenh264", "-b:v", "$bitrateBps", "-pix_fmt", "yuv420p",
        "-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart",
    )

    fun reverseChunkArgs(input: String, output: String, fromUs: Long, toUs: Long, bitrateBps: Int): List<String> =
        range(input, fromUs, toUs) + listOf("-vf", "$SCALE,reverse", "-af", "areverse") + encode(bitrateBps) + output

    /** Concat demuxer list for [files] (absolute paths), in play order. */
    fun concatList(files: List<String>): String = files.joinToString("\n") { "file '${it.replace("'", "'\\''")}'" }

    fun concatArgs(listFile: String, output: String): List<String> =
        listOf("-y", "-hide_banner", "-f", "concat", "-safe", "0", "-i", listFile, "-c", "copy", "-movflags", "+faststart", output)

    fun stabilizeArgs(input: String, output: String, fromUs: Long, toUs: Long, bitrateBps: Int): List<String> =
        range(input, fromUs, toUs) + listOf("-vf", "$SCALE,deshake=rx=32:ry=32:edge=mirror") + encode(bitrateBps) + output

    /**
     * Adds in-between frames so the clip, slowed to [speed] (< 1) on the timeline, still plays at [fps].
     * The file keeps its length: it just holds more frames per second.
     */
    fun smoothArgs(input: String, output: String, fromUs: Long, toUs: Long, speed: Double, fps: Float, bitrateBps: Int): List<String> {
        if (speed >= 1.0) throw EditException("Smooth slow-mo is for clips slowed below 1x")
        val target = smoothFps(speed, fps)
        return range(input, fromUs, toUs) +
            listOf("-vf", "$SCALE,minterpolate=fps=$target:mi_mode=mci:mc_mode=aobmc:vsbmc=1") + encode(bitrateBps) + output
    }

    /**
     * 1-tap speech cleanup (N-02), LGPL filters only. Clean: rumble high-pass plus adaptive FFT denoise that
     * tracks the noise floor. Isolate voice: speech band, stronger denoise and a gentle gate between phrases.
     */
    fun audioFilter(process: ClipProcess): String = when (process) {
        ClipProcess.CLEAN_AUDIO -> "highpass=f=70,afftdn=nr=18:nf=-38:tn=1"
        ClipProcess.POLISH_SOUND -> audioFilter(ClipProcess.CLEAN_AUDIO) + "," + FfmpegArgs.loudnessFilter(Polish.LOUDNESS_LUFS)
        ClipProcess.ISOLATE_VOICE ->
            "highpass=f=100,lowpass=f=8000,afftdn=nr=30:nf=-32:tn=1,agate=threshold=0.015:ratio=3:attack=5:release=250"
        // Strong cancel for steady noise (fans, hum, hiss, traffic): hum notches, two FFT passes, then non-local-means.
        ClipProcess.NOISE_CANCEL ->
            "highpass=f=80,bandreject=f=50:w=2:t=q,bandreject=f=60:w=2:t=q,afftdn=nr=35:nf=-40:tn=1,afftdn=nr=20:nf=-45:tn=1,anlmdn=s=0.0003:p=0.002:r=0.006"
        ClipProcess.REMOVE_WIND -> "highpass=f=180:poles=2,afftdn=nr=14:nf=-35:tn=1"
        // Pitch shifts keep the duration: play faster/slower via the sample rate, then atempo undoes the speed.
        ClipProcess.VOICE_CHIPMUNK -> "aresample=48000,asetrate=72000,aresample=48000,atempo=0.6667"
        ClipProcess.VOICE_DEEP -> "aresample=48000,asetrate=36000,aresample=48000,atempo=1.3333"
        // Zeroes every FFT bin's phase, which leaves the flat, buzzy "robot" timbre.
        ClipProcess.VOICE_ROBOT -> "afftfilt=real='hypot(re,im)':imag='0':win_size=512:overlap=0.75"
        ClipProcess.VOICE_ECHO -> "aecho=0.8:0.85:120|240:0.45|0.25"
        ClipProcess.VOICE_RADIO -> "highpass=f=300,lowpass=f=3200,acrusher=bits=10:mode=log:aa=1,volume=1.4"
        else -> throw IllegalArgumentException("${process.label} is not an audio treatment")
    }

    /** Decodes the first audio stream to raw 48 kHz mono 16-bit PCM, the format DeepFilterNet reads. */
    fun pcmOutArgs(input: String, pcm: String): List<String> =
        listOf("-y", "-hide_banner", "-i", input, "-map", "0:a:0", "-vn", "-ac", "1", "-ar", "48000", "-f", "s16le", pcm)

    /** Joins cleaned raw [pcm] (see [pcmOutArgs]) back with the picture of [source]; [hasVideo] false writes M4A. */
    fun pcmInArgs(pcm: String, source: String, output: String, hasVideo: Boolean): List<String> {
        val raw = listOf("-f", "s16le", "-ar", "48000", "-ac", "1", "-i", pcm)
        val tail = listOf("-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart", output)
        return if (hasVideo) listOf("-y", "-hide_banner") + raw + listOf("-i", source, "-map", "1:v:0", "-map", "0:a:0", "-c:v", "copy") + tail
        else listOf("-y", "-hide_banner") + raw + tail
    }

    /** Whole-file audio treatment: picture stream copied, sound filtered to AAC. [hasVideo] false writes M4A. */
    fun audioArgs(input: String, output: String, process: ClipProcess, hasVideo: Boolean): List<String> {
        val streams = if (hasVideo) listOf("-map", "0:v:0", "-map", "0:a:0", "-c:v", "copy") else listOf("-map", "0:a:0", "-vn")
        return listOf("-y", "-hide_banner", "-i", input) + streams +
            listOf("-af", audioFilter(process), "-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart", output)
    }

    /** Fast upscale of a video range or a whole photo ([image]) with FFmpeg; photos keep their format-free PNG output. */
    fun upscaleFastArgs(
        input: String, output: String, fromUs: Long, toUs: Long, w: Int, h: Int, target: UpscaleTarget, bitrateBps: Int, image: Boolean,
    ): List<String> {
        val filter = Upscaling.fastFilter(w, h, target)
        return if (image) listOf("-y", "-hide_banner", "-i", input, "-vf", filter, "-frames:v", "1", output)
        else range(input, fromUs, toUs) + listOf("-vf", filter) + encode(bitrateBps) + output
    }

    /** Pulls a video range as numbered PNG frames ([fps] per second, scaled to [w] x [h]) for the AI upscaler. */
    fun framesOutArgs(input: String, pattern: String, fromUs: Long, toUs: Long, fps: Int, w: Int, h: Int): List<String> =
        range(input, fromUs, toUs) + listOf("-an", "-vf", "fps=$fps,scale=$w:$h:flags=lanczos,hqdn3d=1.5:1.5:6:6", pattern)

    /** Joins upscaled PNG frames back into a video, with the sound of the same range of [source]. */
    fun framesInArgs(pattern: String, source: String, output: String, fromUs: Long, toUs: Long, fps: Int, w: Int, h: Int, bitrateBps: Int): List<String> =
        listOf("-y", "-hide_banner", "-framerate", "$fps", "-i", pattern, "-ss", seconds(fromUs), "-to", seconds(toUs), "-i", source,
            "-map", "0:v:0", "-map", "1:a:0?", "-vf", "scale=$w:$h:flags=lanczos,format=yuv420p", "-shortest") + encode(bitrateBps) + output

    fun smoothFps(speed: Double, fps: Float): Int = (fps.coerceAtLeast(1f) / speed).roundToInt().coerceIn(1, MAX_SMOOTH_FPS)

    /**
     * Points [clipId] at the processed [media], which covers exactly the clip's old source range. The clip never
     * grows: its new source length is the shorter of the old range and the file.
     */
    fun apply(doc: ProjectDocument, clipId: String, media: MediaRef, keepRange: Boolean = false): ProjectDocument {
        val (track, clip) = doc.timeline.findClip(clipId)
        if (track.locked) throw EditException("Track ${track.id} is locked")
        val next = if (keepRange) {
            clip.copy(mediaId = media.id)
        } else {
            val length = minOf(clip.sourceDurationUs, media.durationUs.takeIf { it > 0 } ?: clip.sourceDurationUs)
            clip.copy(mediaId = media.id, sourceStartUs = 0, sourceEndUs = length)
        }
        val timeline = doc.timeline.copy(
            tracks = doc.timeline.tracks.map { t -> if (t.id == track.id) t.copy(clips = t.clips.map { if (it.id == clipId) next else it }) else t },
        )
        return doc.copy(timeline = timeline, media = doc.media + media)
    }

    private fun seconds(us: Long): String = String.format(java.util.Locale.ROOT, "%d.%06d", us / 1_000_000, us % 1_000_000)
}
