package dev.itedit.core.project

import dev.itedit.core.timeline.Erase
import dev.itedit.core.timeline.EraseArea
import dev.itedit.core.timeline.EraseStroke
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
    private fun regions(marked: BooleanArray, w: Int, h: Int, minDensity: Float, wideOnly: Boolean, maxFound: Int = MAX_FOUND): List<EraseArea> {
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
        return out.sortedByDescending { it.w * it.h }.take(maxFound)
    }

    /**
     * Other copies of the mark inside [template] (a tiled watermark): normalised cross-correlation of the picture's
     * fine detail ([luma], [w] x [h]) against the detail under the template, either polarity (dark text on light
     * paper, light on dark). Returns boxes the size of the template that do not overlap [existing] or each other.
     */
    fun findCopies(luma: IntArray, w: Int, h: Int, template: EraseArea, existing: List<EraseArea> = emptyList()): List<EraseArea> =
        findCopiesScored(luma, w, h, template, existing).map { it.first }

    /**
     * [findCopies] with each box's correlation (0..1). The picture is padded by a third of the mark on every side so
     * a copy cut off by the frame edge is found too; its box is clipped to the frame.
     */
    private fun findCopiesScored(luma: IntArray, w: Int, h: Int, template: EraseArea, existing: List<EraseArea>): List<Pair<EraseArea, Float>> {
        val mw = (template.w * w).roundToInt(); val mh = (template.h * h).roundToInt()
        val px = mw / 3; val py = mh / 3
        val pw = w + 2 * px; val ph = h + 2 * py
        val padded = IntArray(pw * ph) { i -> luma[(i / pw - py).coerceIn(0, h - 1) * w + (i % pw - px).coerceIn(0, w - 1)] }
        fun shift(a: EraseArea) = EraseArea((a.x * w + px) / pw, (a.y * h + py) / ph, a.w * w / pw, a.h * h / ph)
        return findCopiesPadded(padded, pw, ph, shift(template), existing.map(::shift)).mapNotNull { (a, score) ->
            val x0 = max(0f, a.x * pw - px); val y0 = max(0f, a.y * ph - py)
            val x1 = min(w.toFloat(), a.x * pw - px + a.w * pw); val y1 = min(h.toFloat(), a.y * ph - py + a.h * ph)
            if (x1 - x0 < 0.6f * mw || y1 - y0 < 0.6f * mh) null else EraseArea(x0 / w, y0 / h, (x1 - x0) / w, (y1 - y0) / h) to score
        }
    }

    private fun findCopiesPadded(luma: IntArray, w: Int, h: Int, template: EraseArea, existing: List<EraseArea>): List<Pair<EraseArea, Float>> {
        val tw = (template.w * w).roundToInt(); val th = (template.h * h).roundToInt()
        if (tw < 8 || th < 6 || tw >= w || th >= h) return emptyList()
        val hp = highPass(luma, w, h)
        val tx = (template.x * w).roundToInt().coerceIn(0, w - tw); val ty = (template.y * h).roundToInt().coerceIn(0, h - th)
        // Scores a window against the template on one plane of fine detail.
        class Scorer(val plane: FloatArray) {
            val iw = w + 1
            val sq = DoubleArray(iw * (h + 1))
            var tNorm = 0.0
            init {
                for (y in 0 until th) for (x in 0 until tw) { val v = plane[(ty + y) * w + tx + x].toDouble(); tNorm += v * v }
                tNorm = Math.sqrt(tNorm)
                for (y in 0 until h) { var row = 0.0; for (x in 0 until w) { val v = plane[y * w + x].toDouble(); row += v * v; sq[(y + 1) * iw + x + 1] = sq[y * iw + x + 1] + row } }
            }
            fun ncc(x: Int, y: Int): Double {
                val e = sq[(y + th) * iw + x + tw] - sq[y * iw + x + tw] - sq[(y + th) * iw + x] + sq[y * iw + x]
                if (e <= 1e-3 || tNorm < 1e-3) return 0.0
                var dot = 0.0
                for (j in 0 until th) { val a = (y + j) * w + x; val b = (ty + j) * w + tx; for (i in 0 until tw) dot += plane[a + i] * plane[b + i] }
                return abs(dot) / (tNorm * Math.sqrt(e))
            }
        }
        val fine = Scorer(hp)
        if (fine.tNorm < 1e-3) return emptyList()
        // Thin strokes need near-exact alignment, so the coarse pass (every other pixel) reads a 3 x 3 smoothed copy
        // whose peaks are wider; each candidate is then nudged to its best pixel on the sharp detail.
        val soft = Scorer(FloatArray(w * h) { i ->
            val x = i % w; val y = i / w
            var sum = 0f; var n = 0
            for (dy in -1..1) for (dx in -1..1) { val sx = x + dx; val sy = y + dy; if (sx in 0 until w && sy in 0 until h) { sum += hp[sy * w + sx]; n++ } }
            sum / n
        })
        val hits = mutableListOf<Pair<Float, IntArray>>()
        for (y in 0..h - th step 2) for (x in 0..w - tw step 2) {
            if (soft.ncc(x, y) < COPY_NCC * 0.5) continue
            var best = 0.0; var bx = x; var by = y
            for (dy in -1..1) for (dx in -1..1) {
                val nx = x + dx; val ny = y + dy
                if (nx !in 0..w - tw || ny !in 0..h - th) continue
                val v = fine.ncc(nx, ny)
                if (v > best) { best = v; bx = nx; by = ny }
            }
            if (best >= COPY_NCC) hits += best.toFloat() to intArrayOf(bx, by)
        }
        val taken = existing.map { Rect(it.x * w, it.y * h, (it.x + it.w) * w, (it.y + it.h) * h) }.toMutableList()
        val out = mutableListOf<Pair<EraseArea, Float>>()
        for ((score, p) in hits.sortedByDescending { it.first }) {
            val r = Rect(p[0].toFloat(), p[1].toFloat(), (p[0] + tw).toFloat(), (p[1] + th).toFloat())
            if (taken.any { it.overlap(r) > 0.3f }) continue
            taken += r
            out += EraseArea(r.x0 / w, r.y0 / h, tw.toFloat() / w, th.toFloat() / h) to score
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
        val grouped = consensus(luma, w, h, erase.areas, out)
        for ((index, a) in erase.areas.withIndex()) {
            if (index in grouped) continue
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

    /**
     * Repeated copies of one watermark (boxes of the same size, at least three): each copy is lined up with the first
     * (a few pixels either way), and what they share, found as the median of the fine detail's size across copies
     * (the picture under each copy differs, the mark does not), is the mark itself. Paints exactly those pixels, grown
     * by 2, into [out]; returns the indexes of the boxes it handled.
     */
    private fun consensus(luma: IntArray, w: Int, h: Int, areas: List<EraseArea>, out: FloatArray): Set<Int> {
        if (areas.size < 3) return emptySet()
        fun same(a: EraseArea, b: EraseArea) = abs((a.w - b.w) * w) <= 2f && abs((a.h - b.h) * h) <= 2f
        // The size most boxes share is the mark's.
        val ref = areas.maxByOrNull { a -> areas.count { same(a, it) } } ?: return emptySet()
        val rw = (ref.w * w).roundToInt(); val rh = (ref.h * h).roundToInt()
        if (rw < 8 || rh < 6 || rw >= w || rh >= h) return emptySet()
        val members = areas.indices.filter { same(ref, areas[it]) }
        if (members.size < 3) return emptySet()
        val hp = highPass(luma, w, h)
        fun px(a: EraseArea) = (a.x * w).roundToInt().coerceIn(0, w - rw) to (a.y * h).roundToInt().coerceIn(0, h - rh)
        val (rx, ry) = px(areas[members[0]])
        var refNorm = 0.0
        for (j in 0 until rh) for (i in 0 until rw) { val v = hp[(ry + j) * w + rx + i].toDouble(); refNorm += v * v }
        if (refNorm < 1e-3) return emptySet()
        val pos = members.map { m ->
            val (ox, oy) = px(areas[m])
            var best = -1.0; var bx = ox; var by = oy
            for (dy in -ALIGN..ALIGN) for (dx in -ALIGN..ALIGN) {
                val x = ox + dx; val y = oy + dy
                if (x !in 0..w - rw || y !in 0..h - rh) continue
                var dot = 0.0; var e = 0.0
                for (j in 0 until rh) for (i in 0 until rw) { val v = hp[(y + j) * w + x + i].toDouble(); dot += v * hp[(ry + j) * w + rx + i]; e += v * v }
                val n = abs(dot) / Math.sqrt(refNorm * max(e, 1e-6))
                if (n > best) { best = n; bx = x; by = y }
            }
            bx to by
        }
        val k = pos.size
        val med = FloatArray(rw * rh)
        val vals = FloatArray(k)
        for (j in 0 until rh) for (i in 0 until rw) {
            for (c in 0 until k) vals[c] = abs(hp[(pos[c].second + j) * w + pos[c].first + i])
            vals.sort()
            med[j * rw + i] = vals[k / 2]
        }
        val sorted = med.sortedArray()
        val thr = max(3f, 0.35f * sorted[(sorted.size * 95 / 100).coerceAtMost(sorted.size - 1)])
        val core = BooleanArray(rw * rh) { med[it] >= thr }
        if (core.none { it }) return emptySet()
        fun grow(src: BooleanArray, g: Int) = BooleanArray(rw * rh) { idx ->
            val i = idx % rw; val j = idx / rw
            var on = false
            loop@ for (dy in -g..g) for (dx in -g..g) { val x = i + dx; val y = j + dy; if (x in 0 until rw && y in 0 until rh && src[y * rw + x]) { on = true; break@loop } }
            on
        }
        val near = grow(core, 1)
        for (c in 0 until k) {
            val (x0, y0) = pos[c]
            val ink = BooleanArray(rw * rh) { idx -> near[idx] && abs(hp[(y0 + idx / rw) * w + x0 + idx % rw]) >= max(2.5f, 0.3f * thr) }
            val use = if (ink.count { it } >= core.count { it } / 4) ink else near
            val painted = grow(use, 2)
            for (idx in painted.indices) if (painted[idx]) out[(y0 + idx / rw) * w + x0 + idx % rw] = 1f
        }
        return members.toSet()
    }

    /**
     * Straight thin lines that run across the picture (the diagonals of a stock-photo watermark), found with a Hough
     * transform over the fine detail. A line counts only where thin marks really run unbroken for most of it (random
     * texture lines up by chance but never for tens of pixels in a row). Returns one thin stroke per unbroken run.
     */
    fun detectLines(luma: IntArray, w: Int, h: Int): List<EraseStroke> {
        val hp = highPass(luma, w, h)
        val absv = FloatArray(hp.size) { abs(hp[it]) }
        val med = absv.sortedArray()[absv.size / 2]
        val thr = max(6f, 3f * med)
        val diag = hypot(w.toFloat(), h.toFloat())
        val rhoMax = diag.toInt() + 1
        val rows = 2 * rhoMax + 1
        val cosA = FloatArray(ANGLES) { cos(it * Math.PI / ANGLES).toFloat() }
        val sinA = FloatArray(ANGLES) { sin(it * Math.PI / ANGLES).toFloat() }
        val acc = IntArray(ANGLES * rows)
        for (i in hp.indices) {
            if (absv[i] < thr) continue
            val x = (i % w).toFloat(); val y = (i / w).toFloat()
            for (a in 0 until ANGLES) acc[a * rows + (x * cosA[a] + y * sinA[a]).roundToInt() + rhoMax]++
        }
        fun score(a: Int, r: Int) = acc[a * rows + r - 1] + acc[a * rows + r] + acc[a * rows + r + 1]
        val minVotes = (0.2f * diag).toInt()
        val taken = BooleanArray(w * h)
        val tMax = diag.toInt()

        /** Unbroken stretches (as t ranges along the line) of thin marks on the line at [ang] radians, [rho] from the origin. */
        fun scan(ang: Double, rho: Float, relax: Float = 1f): List<IntArray> {
            val c = cos(ang).toFloat(); val sn = sin(ang).toFloat()
            val runs = mutableListOf<IntArray>()
            var start = NONE; var lastOn = NONE
            for (t in -tMax..tMax) {
                val x = rho * c - sn * t; val y = rho * sn + c * t
                var on = false
                if (x >= 0 && y >= 0 && x < w && y < h) for (o in -1..1) {
                    val sx = (x + o * c).roundToInt(); val sy = (y + o * sn).roundToInt()
                    if (sx !in 0 until w || sy !in 0 until h || taken[sy * w + sx] || absv[sy * w + sx] < thr * 0.6f * relax) continue
                    // A thin line looks the same on both sides; the edge of an object has a different picture behind each side.
                    val ax = (x + SIDE * c).roundToInt(); val ay = (y + SIDE * sn).roundToInt()
                    val bx = (x - SIDE * c).roundToInt(); val by = (y - SIDE * sn).roundToInt()
                    if (ax !in 0 until w || ay !in 0 until h || bx !in 0 until w || by !in 0 until h) continue
                    if (abs(luma[ay * w + ax] - luma[by * w + bx]) <= 0.5f * absv[sy * w + sx] + 6f) { on = true; break }
                }
                if (on) { if (start == NONE) start = t; lastOn = t }
                else if (start != NONE && t - lastOn > 4) { runs += intArrayOf(start, lastOn); start = NONE }
            }
            if (start != NONE) runs += intArrayOf(start, lastOn)
            return runs.filter { it[1] - it[0] >= 10 }
        }

        // Sum of the fine detail right on the line: a line one pixel beside the real one only catches its faint skirt.
        fun strength(ang: Double, rho: Float): Float {
            val c = cos(ang).toFloat(); val sn = sin(ang).toFloat()
            var sum = 0f
            for (t in -tMax..tMax) {
                val sx = (rho * c - sn * t).roundToInt(); val sy = (rho * sn + c * t).roundToInt()
                if (sx in 0 until w && sy in 0 until h && !taken[sy * w + sx]) sum += absv[sy * w + sx]
            }
            return sum
        }
        /** Mean fine-detail size right on [runs] of the line at [ang], [rho]. */
        fun centreMean(ang: Double, rho: Float, runs: List<IntArray>): Float {
            val c = cos(ang).toFloat(); val sn = sin(ang).toFloat()
            var sum = 0f; var n = 0
            for (r in runs) for (t in r[0]..r[1]) {
                val sx = (rho * c - sn * t).roundToInt(); val sy = (rho * sn + c * t).roundToInt()
                if (sx in 0 until w && sy in 0 until h) { sum += absv[sy * w + sx]; n++ }
            }
            return if (n == 0) 0f else sum / n
        }
        class Found(val ang: Double, val total: Int, val strokes: List<EraseStroke>)
        /** Turns [runs] into thin strokes and marks their pixels taken so no later line reuses them. */
        fun commit(ang: Double, rho: Float, runs: List<IntArray>): Found {
            val c = cos(ang).toFloat(); val sn = sin(ang).toFloat()
            val strokes = runs.map { r ->
                val x0 = rho * c - sn * r[0]; val y0 = rho * sn + c * r[0]
                val x1 = rho * c - sn * r[1]; val y1 = rho * sn + c * r[1]
                for (t in r[0]..r[1]) for (o in -4..4) {
                    val sx = (rho * c - sn * t + o * c).roundToInt(); val sy = (rho * sn + c * t + o * sn).roundToInt()
                    if (sx in 0 until w && sy in 0 until h) taken[sy * w + sx] = true
                }
                EraseStroke(listOf(x0 / w, y0 / h, x1 / w, y1 / h).map { it.coerceIn(0f, 1f) }, LINE_RADIUS_PX / h)
            }
            return Found(ang, runs.sumOf { it[1] - it[0] }, strokes)
        }

        val found = mutableListOf<Found>()
        repeat(MAX_LINE_TRIES) {
            var best = 0; var ba = 0; var br = 0
            for (a in 0 until ANGLES) for (r in 1 until rows - 1) { val v = score(a, r); if (v > best) { best = v; ba = a; br = r } }
            if (best < minVotes || found.size >= MAX_LINES) return@repeat
            for (a in max(0, ba - 6)..min(ANGLES - 1, ba + 6)) for (r in max(1, br - 14)..min(rows - 2, br + 14)) acc[a * rows + r] = 0
            // The vote grid is coarse (1 degree): the exact line is the nearby one strongest on its own pixels.
            var bestAng = 0.0; var bestRho = 0f; var bestStrength = -1f
            for (da in -4..4) for (dr in -4..4) {
                val ang = (ba + da * 0.25) * Math.PI / ANGLES
                val rho = br - rhoMax + dr * 0.5f
                val st = strength(ang, rho)
                if (st > bestStrength) { bestStrength = st; bestAng = ang; bestRho = rho }
            }
            val runs = scan(bestAng, bestRho)
            if (runs.sumOf { it[1] - it[0] } < 0.15f * diag) return@repeat
            // Right on the pixels the line must be clearly stronger than the faint skirt of one already taken.
            if (centreMean(bestAng, bestRho, runs) < 2f * thr) return@repeat
            found += commit(bestAng, bestRho, runs)
        }
        if (found.isEmpty()) return emptyList()
        // A watermark's lines are parallel: the angle with most support is theirs. Crossing lines of other angles are
        // objects in the picture unless they are long.
        val family = found.maxByOrNull { f -> found.filter { abs(it.ang - f.ang) < Math.toRadians(2.0) }.sumOf { it.total } }!!.ang
        val keep = found.filter { abs(it.ang - family) < Math.toRadians(2.5) || it.total >= 0.35f * diag }.toMutableList()
        // Fainter members of the family: walk every offset at that angle and take the ones that still show a line.
        val rhos = (-rhoMax..rhoMax).map { r -> r.toFloat() to strength(family, r.toFloat()) }
        val peaks = rhos.filter { (r, v) -> v > 0f && rhos.none { (r2, v2) -> abs(r2 - r) <= 6f && (v2 > v || (v2 == v && r2 < r)) } }
            .sortedByDescending { it.second }.take(MAX_FAINT)
        for ((r0, _) in peaks) {
            var bAng = family; var bRho = r0; var bSt = -1f
            for (da in -2..2) for (dr in -2..2) {
                val ang = family + da * 0.25 * Math.PI / ANGLES
                val rho = r0 + dr * 0.5f
                val st = strength(ang, rho)
                if (st > bSt) { bSt = st; bAng = ang; bRho = rho }
            }
            val runs = scan(bAng, bRho, relax = FAINT_RELAX)
            if (runs.sumOf { it[1] - it[0] } < 0.12f * diag) continue
            if (centreMean(bAng, bRho, runs) < FAINT_CENTRE * thr) continue
            keep += commit(bAng, bRho, runs)
        }
        return keep.flatMap { it.strokes }
    }

    /**
     * A watermark tiled over one still picture, with no box drawn: strong fine-detail blobs are tried as the mark,
     * and the one that turns up again most often (at least twice more) wins. Returns that mark and its copies.
     */
    fun detectTiled(luma: IntArray, w: Int, h: Int): List<EraseArea> {
        val hp = highPass(luma, w, h)
        val absv = FloatArray(hp.size) { abs(hp[it]) }
        val sorted = absv.sortedArray()
        val thr = max(6f, sorted[sorted.size * 93 / 100])
        val strong = BooleanArray(absv.size) { absv[it] >= thr }
        val candidates = regions(strong, w, h, minDensity = 0.08f, wideOnly = false, maxFound = 60)
            .filter { it.w * it.h in 0.012f..0.08f }.take(CANDIDATES)
        var best: List<EraseArea> = emptyList()
        var bestScore = 0f
        for (c in candidates) {
            val copies = findCopiesScored(luma, w, h, c, listOf(c))
            // The mark turns up again clearly (its best three copies correlate strongly); texture only matches weakly and everywhere.
            val top = copies.map { it.second }.sortedDescending().take(3)
            val score = if (top.size < 2) 0f else top.sum() / top.size
            if (score >= MARK_SCORE && copies.size <= MAX_COPIES && score > bestScore) { best = listOf(c) + copies.map { it.first }; bestScore = score }
        }
        // Copies on a very different background (a dark corner) match the first mark poorly but match each other:
        // search again from every copy found, so the whole tiling is covered.
        if (best.isNotEmpty()) {
            val all = best.toMutableList()
            for (t in best.drop(1).take(MAX_RESEARCH)) all += findCopies(luma, w, h, t, all)
            best = all
        }
        return best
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
    private const val ALIGN = 4
    private const val SIDE = 5
    private const val NONE = Int.MIN_VALUE
    private const val MAX_FAINT = 12
    private const val FAINT_RELAX = 0.6f
    private const val FAINT_CENTRE = 1.6f
    private const val ANGLES = 180
    private const val MAX_LINES = 12
    private const val MAX_LINE_TRIES = 30
    private const val LINE_RADIUS_PX = 1.5f
    private const val CANDIDATES = 12
    private const val COPY_NCC = 0.27
    private const val MARK_SCORE = 0.65f
    private const val MAX_RESEARCH = 6
    private const val INK_DELTA = 12
    private const val MIN_INK = 0.02f
    private const val SHARP = 0.0001f
}
