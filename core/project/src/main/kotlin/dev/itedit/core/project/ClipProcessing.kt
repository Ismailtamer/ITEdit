package dev.itedit.core.project

import dev.itedit.core.timeline.EditException
import kotlin.math.roundToInt

/** Rendered clip treatments that need FFmpeg (P2-18). Each writes a new video that replaces the clip's media. */
enum class ClipProcess(val label: String) {
    REVERSE("Reverse"),
    STABILIZE("Stabilize"),
    SMOOTH_SLOWMO("Smooth slow-mo"),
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

    fun smoothFps(speed: Double, fps: Float): Int = (fps.coerceAtLeast(1f) / speed).roundToInt().coerceIn(1, MAX_SMOOTH_FPS)

    /**
     * Points [clipId] at the processed [media], which covers exactly the clip's old source range. The clip never
     * grows: its new source length is the shorter of the old range and the file.
     */
    fun apply(doc: ProjectDocument, clipId: String, media: MediaRef): ProjectDocument {
        val (track, clip) = doc.timeline.findClip(clipId)
        if (track.locked) throw EditException("Track ${track.id} is locked")
        val length = minOf(clip.sourceDurationUs, media.durationUs.takeIf { it > 0 } ?: clip.sourceDurationUs)
        val next = clip.copy(mediaId = media.id, sourceStartUs = 0, sourceEndUs = length)
        val timeline = doc.timeline.copy(
            tracks = doc.timeline.tracks.map { t -> if (t.id == track.id) t.copy(clips = t.clips.map { if (it.id == clipId) next else it }) else t },
        )
        return doc.copy(timeline = timeline, media = doc.media + media)
    }

    private fun seconds(us: Long): String = String.format(java.util.Locale.ROOT, "%d.%06d", us / 1_000_000, us % 1_000_000)
}
