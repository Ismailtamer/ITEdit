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
    /** FILL: how strongly letters follow the depth and folds inside the object, 0..1. */
    val relief: Float = 0.6f,
    /** FILL: how much the object's own light and shade is laid over the letters, 0..1. */
    val shade: Float = 0.5f,
    /** Titles, Behind/Inside only: the main text stays in front of the object while layers marked behind go behind it. */
    val mainInFront: Boolean = false,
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
    fun edgeDistance(alpha: IntArray, side: Int, borderIsEdge: Boolean = true): FloatArray {
        val big = 1e6f
        val d = FloatArray(side * side) { if (alpha[it] >= 128) big else 0f }
        val diag = 1.4142f
        fun at(x: Int, y: Int) = if (x in 0 until side && y in 0 until side) d[y * side + x] else if (borderIsEdge) 0f else big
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
     * object's edge the text is squeezed along the direction to the edge and the middle stretched, the way a curved surface foreshortens it,
     * and points outside the object stay put. [bend] 0 gives a flat grid.
     */
    fun bendMesh(alpha: IntArray, side: Int, w: Int, h: Int, cols: Int, rows: Int, bend: Float, relief: FloatArray? = null, reliefAmount: Float = 0f): FloatArray {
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
                    // Grid cells to pixels, then away from the edge-ward direction's opposite: the middle is stretched, the rim squeezed.
                    px = qx - dx * shift * w / side
                    py = qy - dy * shift * h / side
                }
            }
            if (relief != null && reliefAmount > 0f && tt > 0f) {
                // Letters slide down the slope of the surface, so they bunch and stretch with its folds.
                fun rv(x: Int, y: Int) = relief[y.coerceIn(0, side - 1) * side + x.coerceIn(0, side - 1)]
                val gx2 = (rv(gx + 1, gy) - rv(gx - 1, gy)) * 0.5f
                val gy2 = (rv(gx, gy + 1) - rv(gx, gy - 1)) * 0.5f
                px -= gx2 * reliefAmount * RELIEF_CELLS * w / side
                py -= gy2 * reliefAmount * RELIEF_CELLS * h / side
            }
            out[k++] = px; out[k++] = py
        }
        return out
    }

    private const val RELIEF_CELLS = 60f

    /** [v] z-scored over the object's pixels, clamped to -1..1 (outside the object 0), then smoothed [blur] cells. */
    private fun objectRelative(alpha: IntArray, side: Int, v: FloatArray, blur: Int): FloatArray {
        var n = 0; var sum = 0.0
        for (i in v.indices) if (alpha[i] >= 128) { sum += v[i]; n++ }
        if (n == 0) return FloatArray(v.size)
        val mean = (sum / n).toFloat()
        var sq = 0.0
        for (i in v.indices) if (alpha[i] >= 128) sq += ((v[i] - mean) * (v[i] - mean)).toDouble()
        val sd = Math.sqrt(sq / n).toFloat().coerceAtLeast(1e-3f)
        var cur = FloatArray(v.size) { if (alpha[it] >= 128) ((v[it] - mean) / (2f * sd)).coerceIn(-1f, 1f) else 0f }
        repeat(2) {
            val tmp = FloatArray(cur.size)
            for (y in 0 until side) for (x in 0 until side) {
                var acc = 0f; var c = 0
                for (dy in -blur..blur) for (dx in -blur..blur) {
                    val xx = x + dx; val yy = y + dy
                    if (xx in 0 until side && yy in 0 until side) { acc += cur[yy * side + xx]; c++ }
                }
                tmp[y * side + x] = if (alpha[y * side + x] >= 128) acc / c else 0f
            }
            cur = tmp
        }
        return cur
    }

    /**
     * How raised each object pixel is, -1..1 against the object's own average: the nearness from the depth map (photos,
     * [depth] 0..255 when the depth model was available) weighs 0.6 and the light and shade of the picture ([luma]) the
     * rest. Null when neither is known.
     */
    fun relief(alpha: IntArray, side: Int, luma: IntArray?, depth: IntArray?): FloatArray? {
        if (luma == null && depth == null) return null
        val l = luma?.let { objectRelative(alpha, side, FloatArray(it.size) { i -> it[i].toFloat() }, 2) }
        val d = depth?.let { objectRelative(alpha, side, FloatArray(it.size) { i -> it[i].toFloat() }, 3) }
        return when {
            l != null && d != null -> FloatArray(l.size) { 0.6f * d[it] + 0.4f * l[it] }
            else -> l ?: d
        }
    }

    /** Light and shade of the object, -1 (dark) to 1 (bright) against its own average, or null without a [luma] plane. */
    fun shading(alpha: IntArray, side: Int, luma: IntArray?): FloatArray? =
        luma?.let { objectRelative(alpha, side, FloatArray(it.size) { i -> it[i].toFloat() }, 1) }

    /**
     * Degrees to turn each word of [spots] (with its [width] and line height [lineH], pixels) so it follows the nearby
     * edge of the object: the more [bend], the closer to the edge, the more it turns, up to 35 degrees.
     */
    fun hugAngles(alpha: IntArray, side: Int, w: Int, h: Int, spots: List<WordSpot>, widths: FloatArray, lineH: Float, bend: Float): FloatArray {
        val outside = edgeDistance(IntArray(alpha.size) { if (alpha[it] >= 128) 0 else 255 }, side, borderIsEdge = false)
        val reach = side * 0.18f
        fun d(x: Int, y: Int) = outside[y.coerceIn(0, side - 1) * side + x.coerceIn(0, side - 1)]
        return FloatArray(spots.size) { i ->
            val sp = spots[i]
            val gx = ((sp.x + widths[sp.index] / 2f) / w * side).toInt().coerceIn(0, side - 1)
            val gy = ((sp.y + lineH / 2f) / h * side).toInt().coerceIn(0, side - 1)
            val here = d(gx, gy)
            if (bend <= 0f || here <= 0f || here >= reach) return@FloatArray 0f
            val dx = d(gx + 1, gy) - d(gx - 1, gy)
            val dy = d(gx, gy + 1) - d(gx, gy - 1)
            if (Math.hypot(dx.toDouble(), dy.toDouble()) < 1e-3) return@FloatArray 0f
            // The gradient points away from the object; the edge runs at right angles to it.
            var deg = Math.toDegrees(Math.atan2(dx.toDouble(), -dy.toDouble())).toFloat()
            if (deg > 90f) deg -= 180f
            if (deg < -90f) deg += 180f
            (deg * (1f - here / reach) * bend.coerceIn(0f, 1f)).coerceIn(-35f, 35f)
        }
    }
}
