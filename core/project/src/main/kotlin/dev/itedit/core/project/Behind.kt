package dev.itedit.core.project

import dev.itedit.core.timeline.Cutout
import dev.itedit.core.timeline.Speed
import kotlinx.serialization.Serializable

/** HIDE: letters vanish on the object. INSIDE: letters show only on the object. FILL: the object is filled with repeated text. WRAP: the text flows around the object. */
@Serializable
enum class BehindMode { HIDE, INSIDE, FILL, WRAP }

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
    /** How the text relates to the object (titles offer all four, captions the first two). */
    val mode: BehindMode = BehindMode.HIDE,
    /** FILL only: how strongly the text curves round the object, 0 flat to 1 fully rounded. */
    val bend: Float = 0.6f,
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

/** A word placed by [ObjectTextMath.flow]: [x] is its left edge and [y] the top of its line, in pixels. */
data class WordSpot(val index: Int, val x: Float, val y: Float)

/** One row of text that fills an object ([ObjectTextMath.fillRows]): [y] is its top, [scale] its size relative to the base size. */
data class FillRow(val y: Float, val scale: Float)

/** Geometry for text that wraps around or fills a picked object. [alpha] is the object mask, one value 0..255 per pixel of a [side] x [side] grid. */
object ObjectTextMath {
    fun isRtl(text: String): Boolean {
        val c = text.firstOrNull { it.isLetter() } ?: return false
        return c.code in 0x0590..0x08FF || c.code in 0xFB1D..0xFDFF || c.code in 0xFE70..0xFEFF
    }

    /** The object's bounding box as fractions (left, top, right, bottom) of the frame, or null when the mask is empty. */
    fun bounds(alpha: IntArray, side: Int): FloatArray? {
        var l = side; var t = side; var r = -1; var b = -1
        for (y in 0 until side) for (x in 0 until side) if (alpha[y * side + x] >= 128) {
            if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y
        }
        if (r < 0) return null
        return floatArrayOf(l / side.toFloat(), t / side.toFloat(), (r + 1) / side.toFloat(), (b + 1) / side.toFloat())
    }

    /** Horizontal stretches (pixels) of the band [top]..[bottom] free of the object, kept [gap] pixels away from it and at least [min] wide. */
    fun freeSpans(alpha: IntArray, side: Int, w: Int, h: Int, top: Float, bottom: Float, margin: Float, gap: Float, min: Float): List<ClosedFloatingPointRange<Float>> {
        val y0 = (top / h * side).toInt().coerceIn(0, side - 1)
        val y1 = (bottom / h * side).toInt().coerceIn(y0, side - 1)
        val blocked = BooleanArray(side) { x -> (y0..y1).any { alpha[it * side + x] >= 128 } }
        val grow = Math.ceil((gap / w * side).toDouble()).toInt()
        val wide = BooleanArray(side) { x -> (maxOf(0, x - grow)..minOf(side - 1, x + grow)).any { blocked[it] } }
        val out = ArrayList<ClosedFloatingPointRange<Float>>()
        var x = 0
        while (x < side) {
            if (wide[x]) { x++; continue }
            val s = x
            while (x < side && !wide[x]) x++
            val a = maxOf(margin, s.toFloat() * w / side)
            val e = minOf(w - margin, x.toFloat() * w / side)
            if (e - a >= min) out.add(a..e)
        }
        return out
    }

    /**
     * Lays words of the given [widths] line by line from [startY], each line filling the stretches [spans] returns for
     * its band left to right (right to left when [rtl]). Words wider than the frame are skipped.
     */
    fun flow(
        widths: FloatArray, space: Float, lineH: Float, w: Int, h: Int, startY: Float, margin: Float, rtl: Boolean,
        spans: (top: Float, bottom: Float) -> List<ClosedFloatingPointRange<Float>>,
    ): List<WordSpot> {
        val out = ArrayList<WordSpot>()
        var i = 0
        var y = startY
        while (i < widths.size && y + lineH <= h - margin) {
            val line = spans(y, y + lineH).let { if (rtl) it.asReversed() else it }
            for (sp in line) {
                var cursor = if (rtl) sp.endInclusive else sp.start
                while (i < widths.size) {
                    val wd = widths[i]
                    if (wd > w - 2 * margin) { i++; continue }
                    if (rtl) {
                        if (cursor - wd < sp.start) break
                        out.add(WordSpot(i, cursor - wd, y)); cursor -= wd + space
                    } else {
                        if (cursor + wd > sp.endInclusive) break
                        out.add(WordSpot(i, cursor, y)); cursor += wd + space
                    }
                    i++
                }
            }
            y += lineH
        }
        return out
    }

    private val sizeCycle = floatArrayOf(1f, 0.7f, 1.3f, 0.85f, 1.15f)

    /** Rows of mixed-size text covering the box ([top], [bottom] in pixels), each [baseH] times its scale tall. */
    fun fillRows(top: Float, bottom: Float, baseH: Float): List<FillRow> {
        val out = ArrayList<FillRow>()
        var y = top
        var k = 0
        while (y < bottom && k < 400) {
            val s = sizeCycle[k % sizeCycle.size]
            out.add(FillRow(y, s))
            y += baseH * s
            k++
        }
        return out
    }

    /**
     * Distance of every object pixel (alpha >= 128) from the object's edge, in grid cells (0 outside), by a two-pass
     * chamfer sweep.
     */
    fun edgeDistance(alpha: IntArray, side: Int): FloatArray {
        val big = 1e6f
        val d = FloatArray(side * side) { if (alpha[it] >= 128) big else 0f }
        val diag = 1.4142f
        fun at(x: Int, y: Int) = if (x in 0 until side && y in 0 until side) d[y * side + x] else 0f
        for (y in 0 until side) for (x in 0 until side) {
            val i = y * side + x
            if (d[i] == 0f) continue
            d[i] = minOf(d[i], at(x - 1, y) + 1f, at(x, y - 1) + 1f, at(x - 1, y - 1) + diag, at(x + 1, y - 1) + diag)
        }
        for (y in side - 1 downTo 0) for (x in side - 1 downTo 0) {
            val i = y * side + x
            if (d[i] == 0f) continue
            d[i] = minOf(d[i], at(x + 1, y) + 1f, at(x, y + 1) + 1f, at(x + 1, y + 1) + diag, at(x - 1, y + 1) + diag)
        }
        return d
    }

    /**
     * Mesh that makes a picture the size of the frame look wrapped round the object like a cylinder: the grid of
     * [cols] x [rows] cells over the [w] x [h] frame, returned as x,y pairs of where each grid point is drawn. Near the
     * object's edge the text is squeezed along the direction to the edge, the way a curved surface foreshortens it,
     * and points outside the object stay put. [bend] 0 gives a flat grid.
     */
    fun bendMesh(alpha: IntArray, side: Int, w: Int, h: Int, cols: Int, rows: Int, bend: Float): FloatArray {
        val dist = edgeDistance(alpha, side)
        val maxD = (dist.maxOrNull() ?: 0f).coerceAtLeast(1f)
        val a = (0.3f + 0.9f * bend.coerceIn(0f, 1f)).coerceAtMost(1.2f)
        val norm = Math.sin(a.toDouble()).toFloat()
        fun t(x: Int, y: Int) = dist[y.coerceIn(0, side - 1) * side + x.coerceIn(0, side - 1)] / maxD
        val out = FloatArray((cols + 1) * (rows + 1) * 2)
        var k = 0
        for (j in 0..rows) for (i in 0..cols) {
            val qx = i.toFloat() / cols * w
            val qy = j.toFloat() / rows * h
            var px = qx
            var py = qy
            val gx = (qx / w * side).toInt().coerceIn(0, side - 1)
            val gy = (qy / h * side).toInt().coerceIn(0, side - 1)
            val tt = t(gx, gy)
            if (bend > 0f && tt > 0f) {
                // Inward gradient of the distance; its opposite points to the nearest edge.
                var dx = t(gx + 1, gy) - t(gx - 1, gy)
                var dy = t(gx, gy + 1) - t(gx, gy - 1)
                val len = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
                if (len > 1e-6f) {
                    dx /= len; dy /= len
                    val r = 1f - tt.coerceAtMost(1f)
                    val shift = (Math.sin((a * r).toDouble()).toFloat() / norm - r) * maxD
                    // Grid cells to pixels, then toward the inside (the shift is negative: squeezed toward the middle).
                    px = qx - dx * shift * w / side
                    py = qy - dy * shift * h / side
                }
            }
            out[k++] = px; out[k++] = py
        }
        return out
    }
}
