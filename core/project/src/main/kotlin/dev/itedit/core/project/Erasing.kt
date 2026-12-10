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

    /** Sizes a [w] x [h] picture down so its long side is at most [maxSide]. */
    fun fit(w: Int, h: Int, maxSide: Int): Pair<Int, Int> {
        val s = min(1f, maxSide.toFloat() / max(w, h))
        return max(1, (w * s).roundToInt()) to max(1, (h * s).roundToInt())
    }

    private const val STRONG_EDGE = 40
    private const val STILL_RANGE = 24
    private const val TEXT_EDGE = 80
    private const val MAX_FOUND = 8
}
