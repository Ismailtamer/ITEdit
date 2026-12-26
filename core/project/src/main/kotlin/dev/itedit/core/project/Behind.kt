package dev.itedit.core.project

import dev.itedit.core.timeline.Cutout
import dev.itedit.core.timeline.Speed
import kotlinx.serialization.Serializable

/**
 * Text behind a picture element: the letters are hidden wherever the chosen object (mountain, sun, person...) is, so
 * the object seems to stand in front of them. [matteId] is a stored subject matte (see CutoutMattes) of the base clip
 * under the text; [clipStartUs], [sourceStartUs] and [speed] say how timeline time maps to that clip's source time.
 */
@Serializable
data class BehindSubject(
    val matteId: String,
    val clipStartUs: Long,
    val sourceStartUs: Long,
    val speed: Speed = Speed(),
    /** Shrink (-1) to grow (+1) the hidden area. */
    val grow: Float = 0f,
    /** Edge softness 0..1. */
    val softness: Float = 0.1f,
) {
    /** Source time of the base clip at timeline [timeUs]. */
    fun sourceAt(timeUs: Long): Long = speed.sourceAfter(sourceStartUs, (timeUs - clipStartUs).coerceAtLeast(0))
}

object BehindMath {
    /**
     * Fills [out] (one packed colour per matte pixel) with the amount to hide at timeline [timeUs]: the matte [data]
     * ([count] maps of [pixels] each, 8 bit probability, first at [startUs], one every [stepUs]) blended between the two
     * nearest samples and turned into 0..255 alpha through the same edges as the cutout. Colour channels are black.
     */
    fun hideMask(data: ByteArray, count: Int, pixels: Int, startUs: Long, stepUs: Long, b: BehindSubject, timeUs: Long, out: IntArray) {
        val at = CutoutMath.frameAt(b.sourceAt(timeUs), startUs, stepUs, count)
        val next = minOf(at.index + 1, count - 1)
        val cut = Cutout(b.matteId, softness = b.softness, grow = b.grow)
        for (j in 0 until pixels) {
            val p0 = (data[at.index * pixels + j].toInt() and 0xFF) / 255f
            val p1 = (data[next * pixels + j].toInt() and 0xFF) / 255f
            val a = (CutoutMath.alpha(p0 + (p1 - p0) * at.frac, cut) * 255f + 0.5f).toInt().coerceIn(0, 255)
            out[j] = a shl 24
        }
    }
}
