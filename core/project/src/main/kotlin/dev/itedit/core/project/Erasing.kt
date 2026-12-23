package dev.itedit.core.project

import dev.itedit.core.timeline.Erase
import dev.itedit.core.timeline.EraseArea
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Text and watermark removal (P3-08b), pure math shared by the GPU effect and the editor's still preview.
 *
 * Fill: each marked pixel looks out along [DIRECTIONS] rays to the first unmarked pixel and takes the
 * distance-weighted average of what it finds, so the area is rebuilt from its surroundings (like FFmpeg's delogo,
 * but for any shape). Detection: logos and burned-in text stay put while the picture moves, so pixels whose edges
 * are there in every sampled frame and whose brightness barely changes are marked; a single still uses a
 * text-line finder instead (dense, high-contrast edges in wide runs).
 */
object Erasing {
    const val DIRECTIONS = 16
    const val MAX_STEPS = 160

    /** Coverage 0..1 of [erase] on a [w] x [h] grid (row-major, y down), with a soft feathered edge. */
    fun mask(erase: Erase, w: Int, h: Int): FloatArray {
        val out = FloatArray(w * h)
        val f = max(1f, erase.feather * h)
        fun cover(x0: Float, y0: Float, x1: Float, y1: Float, dist: (Float, Float) -> Float) {
            val ax = max(0, (x0 - f).toInt()); val bx = min(w - 1, (x1 + f).toInt() + 1)
            val ay = max(0, (y0 - f).toInt()); val by = min(h - 1, (y1 + f).toInt() + 1)
            for (y in ay..by) for (x in ax..bx) {
                val c = (0.5f - dist(x + 0.5f, y + 0.5f) / f).coerceIn(0f, 1f)
                val i = y * w + x
                if (c > out[i]) out[i] = c
            }
        }
        for (a in erase.areas) {
            val x0 = a.x * w; val y0 = a.y * h; val x1 = (a.x + a.w) * w; val y1 = (a.y + a.h) * h
            val cx = (x0 + x1) / 2; val cy = (y0 + y1) / 2; val rx = (x1 - x0) / 2; val ry = (y1 - y0) / 2
            cover(x0, y0, x1, y1) { px, py ->
                if (a.oval) {
                    (hypot((px - cx) / rx, (py - cy) / ry) - 1f) * min(rx, ry)
                } else {
                    val qx = abs(px - cx) - rx; val qy = abs(py - cy) - ry
                    hypot(max(qx, 0f), max(qy, 0f)) + min(max(qx, qy), 0f)
                }
            }
        }
        for (s in erase.strokes) {
            val r = s.radius * h
            val pts = s.points.chunked(2) { (x, y) -> x * w to y * h }
            val segs = if (pts.size == 1) listOf(pts[0] to pts[0]) else pts.zipWithNext()
            for ((p, q) in segs) {
                cover(min(p.first, q.first) - r, min(p.second, q.second) - r, max(p.first, q.first) + r, max(p.second, q.second) + r) { px, py ->
                    segmentDistance(px, py, p.first, p.second, q.first, q.second) - r
                }
            }
        }
        return out
    }

    private fun segmentDistance(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val len = dx * dx + dy * dy
        val t = if (len == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / len).coerceIn(0f, 1f)
        return hypot(px - ax - t * dx, py - ay - t * dy)
    }

    /** [argb] ([w] x [h]) with the [mask]ed pixels rebuilt from their surroundings. Same rule as the GPU effect. */
    fun fill(argb: IntArray, w: Int, h: Int, mask: FloatArray): IntArray {
        val out = argb.copyOf()
        val dirs = (0 until DIRECTIONS).map { d -> val a = d * 2 * Math.PI / DIRECTIONS; cos(a).toFloat() to sin(a).toFloat() }
        for (y in 0 until h) for (x in 0 until w) {
            val m = mask[y * w + x]
            if (m < 0.002f) continue
            var r = 0f; var g = 0f; var b = 0f; var ws = 0f
            for ((dx, dy) in dirs) {
                for (i in 1..MAX_STEPS) {
                    val sx = (x + dx * i).roundToInt(); val sy = (y + dy * i).roundToInt()
                    if (sx !in 0 until w || sy !in 0 until h) break
                    if (mask[sy * w + sx] < 0.01f) {
                        val c = argb[sy * w + sx]
                        val wt = 1f / i
                        r += ((c shr 16) and 0xFF) * wt; g += ((c shr 8) and 0xFF) * wt; b += (c and 0xFF) * wt; ws += wt
                        break
                    }
                }
            }
            if (ws == 0f) continue
            val c = argb[y * w + x]
            fun mix(src: Int, fill: Float) = (src + (fill / ws - src) * m).roundToInt().coerceIn(0, 255)
            out[y * w + x] = (c and 0xFF000000.toInt()) or (mix((c shr 16) and 0xFF, r) shl 16) or
                (mix((c shr 8) and 0xFF, g) shl 8) or mix(c and 0xFF, b)
        }
        return out
    }

    /** Brightness 0..255 of ARGB pixels. */
    fun luma(argb: IntArray): IntArray = IntArray(argb.size) { i ->
        val c = argb[i]
        (((c shr 16) and 0xFF) * 77 + ((c shr 8) and 0xFF) * 150 + (c and 0xFF) * 29) shr 8
    }

    private fun edge(l: IntArray, w: Int, x: Int, y: Int): Int {
        val i = y * w + x
        return abs(l[i + 1] - l[i]) + abs(l[i + w] - l[i])
    }

    /**
     * Logos and burned-in text in a clip: areas whose edges stay in every one of [frames] (luma, [w] x [h], spread
     * over the clip) while the rest of the picture changes. Falls back to [detectText] on the first frame when there
     * is only one frame or the whole picture holds still (a tripod shot gives no motion to tell them apart).
     */
    fun detectStatic(frames: List<IntArray>, w: Int, h: Int): List<EraseArea> {
        if (frames.size < 3) return frames.firstOrNull()?.let { detectText(it, w, h) }.orEmpty()
        val static = BooleanArray(w * h)
        var edges = 0
        var still = 0
        for (y in 0 until h - 1) for (x in 0 until w - 1) {
            val i = y * w + x
            var minEdge = Int.MAX_VALUE; var lo = 255; var hi = 0; var anyEdge = false
            for (f in frames) {
                val e = edge(f, w, x, y)
                if (e < minEdge) minEdge = e
                if (e >= STRONG_EDGE) anyEdge = true
                lo = min(lo, f[i]); hi = max(hi, f[i])
            }
            if (anyEdge) edges++
            if (minEdge >= STRONG_EDGE && hi - lo <= STILL_RANGE) { static[i] = true; still++ }
        }
        // Most edges never moved: nothing to compare against.
        if (edges == 0 || still * 2 > edges) return detectText(frames.first(), w, h)
        return regions(static, w, h, minDensity = 0.04f, wideOnly = false)
    }

    /** Lines of text (or logo-like marks) in one picture: cells full of strong edges, joined into wide runs. */
    fun detectText(luma: IntArray, w: Int, h: Int): List<EraseArea> {
        val strong = BooleanArray(w * h)
        for (y in 0 until h - 1) for (x in 0 until w - 1) if (edge(luma, w, x, y) >= TEXT_EDGE) strong[y * w + x] = true
        return regions(strong, w, h, minDensity = 0.12f, wideOnly = true)
    }

    /**
     * Groups marked pixels into boxes: a grid of cells, each kept when at least [minDensity] of it is marked (and,
     * with [wideOnly], at most 70%, as text has gaps), cells joined to touching neighbours; tiny groups and groups
     * over a quarter of the frame are dropped. With [wideOnly], groups must be at least twice as wide as tall.
     */
    private fun regions(marked: BooleanArray, w: Int, h: Int, minDensity: Float, wideOnly: Boolean): List<EraseArea> {
        val cell = max(4, max(w, h) / 64)
        val gw = (w + cell - 1) / cell; val gh = (h + cell - 1) / cell
        val on = BooleanArray(gw * gh)
        for (cy in 0 until gh) for (cx in 0 until gw) {
            var n = 0; var total = 0
            for (y in cy * cell until min(h, (cy + 1) * cell)) for (x in cx * cell until min(w, (cx + 1) * cell)) {
                total++; if (marked[y * w + x]) n++
            }
            val d = n.toFloat() / max(1, total)
            on[cy * gw + cx] = d >= minDensity && (!wideOnly || d <= 0.7f)
        }
        // Join cells one apart (letters, words) before grouping.
        val joined = on.copyOf()
        for (cy in 0 until gh) for (cx in 0 until gw) {
            if (on[cy * gw + cx]) continue
            val left = cx > 0 && on[cy * gw + cx - 1]; val right = cx < gw - 1 && on[cy * gw + cx + 1]
            if (left && right) joined[cy * gw + cx] = true
        }
        val seen = BooleanArray(gw * gh)
        val out = mutableListOf<EraseArea>()
        for (start in 0 until gw * gh) {
            if (!joined[start] || seen[start]) continue
            var x0 = gw; var y0 = gh; var x1 = -1; var y1 = -1; var cells = 0
            val stack = ArrayDeque<Int>().apply { add(start) }
            seen[start] = true
            while (stack.isNotEmpty()) {
                val c = stack.removeLast()
                val cx = c % gw; val cy = c / gw
                cells++; x0 = min(x0, cx); x1 = max(x1, cx); y0 = min(y0, cy); y1 = max(y1, cy)
                for ((nx, ny) in listOf(cx - 1 to cy, cx + 1 to cy, cx to cy - 1, cx to cy + 1)) {
                    if (nx !in 0 until gw || ny !in 0 until gh) continue
                    val n = ny * gw + nx
                    if (joined[n] && !seen[n]) { seen[n] = true; stack.add(n) }
                }
            }
            val bw = x1 - x0 + 1; val bh = y1 - y0 + 1
            if (cells < 2 || bw * bh > gw * gh / 4) continue
            if (wideOnly && bw < 2 * bh) continue
            // Half a cell of margin so letter edges are covered.
            val px0 = ((x0 - 0.5f) * cell).coerceAtLeast(0f); val py0 = ((y0 - 0.5f) * cell).coerceAtLeast(0f)
            val px1 = ((x1 + 1.5f) * cell).coerceAtMost(w.toFloat()); val py1 = ((y1 + 1.5f) * cell).coerceAtMost(h.toFloat())
            out += EraseArea(px0 / w, py0 / h, (px1 - px0) / w, (py1 - py0) / h)
        }
        return out.sortedByDescending { it.w * it.h }.take(MAX_FOUND)
    }

    /**
     * Other copies of the mark inside [template] (a tiled watermark): normalised cross-correlation of the picture's
     * fine detail ([luma], [w] x [h]) against the detail under the template, either polarity (dark text on light
     * paper, light on dark). Returns boxes the size of the template that do not overlap [existing] or each other.
     */
    fun findCopies(luma: IntArray, w: Int, h: Int, template: EraseArea, existing: List<EraseArea> = emptyList()): List<EraseArea> {
        val tw = (template.w * w).roundToInt(); val th = (template.h * h).roundToInt()
        if (tw < 8 || th < 6 || tw >= w || th >= h) return emptyList()
        val hp = highPass(luma, w, h)
        val tx = (template.x * w).roundToInt().coerceIn(0, w - tw); val ty = (template.y * h).roundToInt().coerceIn(0, h - th)
        var tNorm = 0.0
        for (y in 0 until th) for (x in 0 until tw) { val v = hp[(ty + y) * w + tx + x].toDouble(); tNorm += v * v }
        tNorm = Math.sqrt(tNorm)
        if (tNorm < 1e-3) return emptyList()
        // Integral image of squares for the window energy.
        val iw = w + 1
        val sq = DoubleArray(iw * (h + 1))
        for (y in 0 until h) { var row = 0.0; for (x in 0 until w) { val v = hp[y * w + x].toDouble(); row += v * v; sq[(y + 1) * iw + x + 1] = sq[y * iw + x + 1] + row } }
        fun ncc(x: Int, y: Int): Double {
            val e = sq[(y + th) * iw + x + tw] - sq[y * iw + x + tw] - sq[(y + th) * iw + x] + sq[y * iw + x]
            if (e <= 1e-3) return 0.0
            var dot = 0.0
            for (j in 0 until th) { val a = (y + j) * w + x; val b = (ty + j) * w + tx; for (i in 0 until tw) dot += hp[a + i] * hp[b + i] }
            return abs(dot) / (tNorm * Math.sqrt(e))
        }
        // Coarse pass every other pixel (thin strokes need near-exact alignment), then each candidate is nudged to its best pixel.
        val hits = mutableListOf<Pair<Float, IntArray>>()
        for (y in 0..h - th step 2) for (x in 0..w - tw step 2) {
            if (ncc(x, y) < COPY_NCC / 2) continue
            var best = 0.0; var bx = x; var by = y
            for (dy in -1..1) for (dx in -1..1) {
                val nx = x + dx; val ny = y + dy
                if (nx !in 0..w - tw || ny !in 0..h - th) continue
                val v = ncc(nx, ny)
                if (v > best) { best = v; bx = nx; by = ny }
            }
            if (best >= COPY_NCC) hits += best.toFloat() to intArrayOf(bx, by)
        }
        val taken = existing.map { Rect(it.x * w, it.y * h, (it.x + it.w) * w, (it.y + it.h) * h) }.toMutableList()
        val out = mutableListOf<EraseArea>()
        for ((_, p) in hits.sortedByDescending { it.first }) {
            val r = Rect(p[0].toFloat(), p[1].toFloat(), (p[0] + tw).toFloat(), (p[1] + th).toFloat())
            if (taken.any { it.overlap(r) > 0.3f }) continue
            taken += r
            out += EraseArea(r.x0 / w, r.y0 / h, tw.toFloat() / w, th.toFloat() / h)
            if (out.size >= MAX_COPIES) break
        }
        return out
    }

    private class Rect(val x0: Float, val y0: Float, val x1: Float, val y1: Float) {
        /** Intersection over the smaller box. */
        fun overlap(o: Rect): Float {
            val iw = min(x1, o.x1) - max(x0, o.x0); val ih = min(y1, o.y1) - max(y0, o.y0)
            if (iw <= 0f || ih <= 0f) return 0f
            return iw * ih / min((x1 - x0) * (y1 - y0), (o.x1 - o.x0) * (o.y1 - o.y0))
        }
    }

    /** Luma minus its 7 x 7 average: what is left is fine detail (letters, lines). */
    private fun highPass(luma: IntArray, w: Int, h: Int): FloatArray {
        val r = 3
        val iw = w + 1
        val sum = LongArray(iw * (h + 1))
        for (y in 0 until h) { var row = 0L; for (x in 0 until w) { row += luma[y * w + x]; sum[(y + 1) * iw + x + 1] = sum[y * iw + x + 1] + row } }
        return FloatArray(w * h) { i ->
            val x = i % w; val y = i / w
            val x0 = max(0, x - r); val x1 = min(w, x + r + 1); val y0 = max(0, y - r); val y1 = min(h, y + r + 1)
            val s = sum[y1 * iw + x1] - sum[y0 * iw + x1] - sum[y1 * iw + x0] + sum[y0 * iw + x0]
            luma[i] - s.toFloat() / ((x1 - x0) * (y1 - y0))
        }
    }

    /**
     * What to paint for [erase] on a [w] x [h] picture ([luma] of it): brush strokes in full, but inside each box or
     * oval only the pixels that differ from the local background (the letters of a watermark, grown by a few pixels),
     * so the fill rebuilds thin strokes from untouched neighbours instead of a whole rectangle. A box where nothing
     * stands out is painted whole.
     */
    fun tightMask(erase: Erase, luma: IntArray, w: Int, h: Int): FloatArray {
        val out = mask(erase.copy(areas = emptyList(), feather = SHARP), w, h)
        val r = max(3, min(w, h) / 150)
        for (a in erase.areas) {
            val inside = mask(Erase(areas = listOf(a), feather = SHARP), w, h)
            val x0 = max(0, (a.x * w).toInt() - 1); val x1 = min(w - 1, ((a.x + a.w) * w).toInt() + 1)
            val y0 = max(0, (a.y * h).toInt() - 1); val y1 = min(h - 1, ((a.y + a.h) * h).toInt() + 1)
            val ink = BooleanArray(w * h)
            var n = 0; var total = 0
            val win = IntArray((2 * r + 1) * (2 * r + 1))
            for (y in y0..y1) for (x in x0..x1) {
                if (inside[y * w + x] < 0.5f) continue
                total++
                var k = 0
                for (dy in -r..r) for (dx in -r..r) win[k++] = luma[(y + dy).coerceIn(0, h - 1) * w + (x + dx).coerceIn(0, w - 1)]
                win.sort()
                if (abs(luma[y * w + x] - win[win.size / 2]) >= INK_DELTA) { ink[y * w + x] = true; n++ }
            }
            if (total == 0) continue
            if (n < total * MIN_INK) { for (i in out.indices) if (inside[i] >= 0.5f) out[i] = 1f; continue }
            val g = 2
            for (y in max(0, y0 - g)..min(h - 1, y1 + g)) for (x in max(0, x0 - g)..min(w - 1, x1 + g)) {
                if (!ink[y * w + x]) continue
                for (dy in -g..g) for (dx in -g..g) {
                    val sx = x + dx; val sy = y + dy
                    if (sx in 0 until w && sy in 0 until h && inside[sy * w + sx] >= 0.5f) out[sy * w + sx] = 1f
                }
            }
        }
        return out
    }

    /** Sizes a [w] x [h] picture down so its long side is at most [maxSide]. */
    fun fit(w: Int, h: Int, maxSide: Int): Pair<Int, Int> {
        val s = min(1f, maxSide.toFloat() / max(w, h))
        return max(1, (w * s).roundToInt()) to max(1, (h * s).roundToInt())
    }

    private const val STRONG_EDGE = 40
    private const val STILL_RANGE = 24
    private const val TEXT_EDGE = 80
    private const val MAX_FOUND = 8
    private const val MAX_COPIES = 40
    private const val COPY_NCC = 0.4
    private const val INK_DELTA = 12
    private const val MIN_INK = 0.02f
    private const val SHARP = 0.0001f
}
