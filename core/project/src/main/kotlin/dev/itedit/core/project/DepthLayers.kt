package dev.itedit.core.project

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Splits a photo into depth layers for 2.5D parallax (P3-07). Input is the picture (ARGB) and a nearness map
 * (0 far .. 1 near, same size) from the on-device depth model. Each layer keeps the pixels of its depth band with
 * soft edges; whatever nearer layers cover is filled in (push-pull inpainting) so moving them reveals a plausible
 * background instead of a hole.
 */
object DepthLayers {

    /** One layer, back to front: unpremultiplied ARGB and the representative depth it moves at. */
    class Layer(val depth: Float, val argb: IntArray)

    /**
     * Raw model output to nearness 0..1, robust to outliers (2nd..98th percentile). The model's sign convention is
     * guessed from the photo: the bottom of a picture is almost always nearer than the top. [flip] then inverts it.
     */
    fun nearness(raw: FloatArray, w: Int, h: Int, flip: Boolean): FloatArray {
        require(raw.size == w * h) { "Depth map size mismatch" }
        val step = max(1, raw.size / 65_536)
        val sample = FloatArray((raw.size + step - 1) / step) { raw[it * step] }.apply { sort() }
        val lo = sample[(sample.size * 0.02f).toInt()]
        val hi = sample[((sample.size - 1) * 0.98f).toInt()]
        val span = (hi - lo).takeIf { it > 1e-6f } ?: 1f
        val n = FloatArray(raw.size) { ((raw[it] - lo) / span).coerceIn(0f, 1f) }
        val band = max(1, h * 15 / 100)
        val top = (0 until band * w).sumOf { n[it].toDouble() }
        val bottom = ((h - band) * w until h * w).sumOf { n[it].toDouble() }
        val invert = (bottom < top) != flip
        if (invert) for (i in n.indices) n[i] = 1 - n[i]
        return n
    }

    /** Bilinear resize of a [sw] x [sh] map to [dw] x [dh]. */
    fun resample(src: FloatArray, sw: Int, sh: Int, dw: Int, dh: Int): FloatArray = FloatArray(dw * dh) { i ->
        val fx = ((i % dw + 0.5f) * sw / dw - 0.5f).coerceIn(0f, sw - 1f)
        val fy = ((i / dw + 0.5f) * sh / dh - 0.5f).coerceIn(0f, sh - 1f)
        val x0 = fx.toInt()
        val y0 = fy.toInt()
        val x1 = min(x0 + 1, sw - 1)
        val y1 = min(y0 + 1, sh - 1)
        val ax = fx - x0
        val ay = fy - y0
        val top = src[y0 * sw + x0] * (1 - ax) + src[y0 * sw + x1] * ax
        val bot = src[y1 * sw + x0] * (1 - ax) + src[y1 * sw + x1] * ax
        top * (1 - ay) + bot * ay
    }

    /** Depth of each of [count] layers (ascending): 1D k-means over the nearness histogram. */
    fun centers(nearness: FloatArray, count: Int): FloatArray {
        val hist = IntArray(BINS)
        for (v in nearness) hist[(v * (BINS - 1)).roundToInt().coerceIn(0, BINS - 1)]++
        // Start at quantiles so every layer begins with pixels.
        val c = FloatArray(count)
        var acc = 0L
        var k = 0
        for (b in 0 until BINS) {
            acc += hist[b]
            while (k < count && acc >= nearness.size * (k + 0.5) / count) c[k++] = b / (BINS - 1f)
        }
        repeat(30) {
            val sum = DoubleArray(count)
            val num = LongArray(count)
            for (b in 0 until BINS) {
                if (hist[b] == 0) continue
                val v = b / (BINS - 1f)
                var best = 0
                for (j in 1 until count) if (abs(v - c[j]) < abs(v - c[best])) best = j
                sum[best] += v.toDouble() * hist[b]
                num[best] += hist[b].toLong()
            }
            for (j in 0 until count) if (num[j] > 0) c[j] = (sum[j] / num[j]).toFloat()
        }
        c.sort()
        return c
    }

    /** Boundaries between layers: midpoints of neighboring [centers]. */
    fun thresholds(centers: FloatArray): FloatArray = FloatArray(centers.size - 1) { (centers[it] + centers[it + 1]) / 2 }

    /** Builds [count] layers from [argb] and [nearness] ([w] x [h]), back (opaque background) to front. */
    fun build(argb: IntArray, nearness: FloatArray, w: Int, h: Int, count: Int): List<Layer> {
        require(argb.size == w * h && nearness.size == w * h) { "Picture and depth sizes differ" }
        val c = centers(nearness, count)
        val t = thresholds(c)
        val longest = max(w, h)
        val dilate = max(2, longest / 150)
        val soften = max(1, longest / 400)
        return (0 until count).map { k ->
            // Pixels hidden behind nearer layers (plus a margin, so their edge colors don't bleed in) get filled.
            val hole = if (k < count - 1) dilate(BooleanArray(w * h) { nearness[it] >= t[k] - FEATHER }, w, h, dilate) else BooleanArray(w * h)
            val known = BooleanArray(w * h) { !hole[it] && (k == 0 || nearness[it] >= t[k - 1] - FEATHER) }
            val color = if (known.all { it }) argb else fill(argb, known, w, h)
            val alpha = if (k == 0) null else boxBlur(FloatArray(w * h) { smoothstep(t[k - 1] - FEATHER, t[k - 1] + FEATHER, nearness[it]) }, w, h, soften)
            val out = IntArray(w * h) { i ->
                val a = alpha?.let { (it[i] * 255).roundToInt().coerceIn(0, 255) } ?: 255
                (a shl 24) or (color[i] and 0xFFFFFF)
            }
            Layer(c[k], out)
        }
    }

    /** Push-pull inpainting: unknown pixels get a smooth blend of the known ones around them. */
    fun fill(argb: IntArray, known: BooleanArray, w: Int, h: Int): IntArray {
        if (known.none { it }) return argb.copyOf()
        // Pyramid of (r, g, b, weight); colors are stored unpremultiplied.
        val levels = mutableListOf(Level(w, h).also { l ->
            for (i in argb.indices) if (known[i]) l.set(i, argb[i] shr 16 and 255, argb[i] shr 8 and 255, argb[i] and 255, 1f)
        })
        while (levels.last().w > 1 || levels.last().h > 1) levels += levels.last().down()
        for (li in levels.size - 2 downTo 0) levels[li].pullFrom(levels[li + 1])
        val l0 = levels[0]
        return IntArray(w * h) { i ->
            if (known[i]) argb[i] else (0xFF shl 24) or (px(l0.r[i]) shl 16) or (px(l0.g[i]) shl 8) or px(l0.b[i])
        }
    }

    private class Level(val w: Int, val h: Int) {
        val r = FloatArray(w * h)
        val g = FloatArray(w * h)
        val b = FloatArray(w * h)
        val wt = FloatArray(w * h)

        fun set(i: Int, rr: Int, gg: Int, bb: Int, ww: Float) {
            r[i] = rr.toFloat(); g[i] = gg.toFloat(); b[i] = bb.toFloat(); wt[i] = ww
        }

        fun down(): Level {
            val d = Level((w + 1) / 2, (h + 1) / 2)
            for (y in 0 until d.h) for (x in 0 until d.w) {
                var sr = 0f; var sg = 0f; var sb = 0f; var sw = 0f
                for (dy in 0..1) for (dx in 0..1) {
                    val sx = min(2 * x + dx, w - 1)
                    val sy = min(2 * y + dy, h - 1)
                    val i = sy * w + sx
                    val k = wt[i]
                    sr += r[i] * k; sg += g[i] * k; sb += b[i] * k; sw += k
                }
                val o = y * d.w + x
                if (sw > 0f) { d.r[o] = sr / sw; d.g[o] = sg / sw; d.b[o] = sb / sw }
                d.wt[o] = min(1f, sw)
            }
            return d
        }

        /** Fills the uncertain part of each pixel from the coarser level, sampled bilinearly. */
        fun pullFrom(c: Level) {
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                val k = wt[i]
                if (k >= 1f) continue
                val fx = ((x + 0.5f) / 2 - 0.5f).coerceIn(0f, c.w - 1f)
                val fy = ((y + 0.5f) / 2 - 0.5f).coerceIn(0f, c.h - 1f)
                val x0 = fx.toInt(); val y0 = fy.toInt()
                val x1 = min(x0 + 1, c.w - 1); val y1 = min(y0 + 1, c.h - 1)
                val ax = fx - x0; val ay = fy - y0
                fun s(a: FloatArray) = (a[y0 * c.w + x0] * (1 - ax) + a[y0 * c.w + x1] * ax) * (1 - ay) +
                    (a[y1 * c.w + x0] * (1 - ax) + a[y1 * c.w + x1] * ax) * ay
                r[i] = r[i] * k + s(c.r) * (1 - k)
                g[i] = g[i] * k + s(c.g) * (1 - k)
                b[i] = b[i] * k + s(c.b) * (1 - k)
                wt[i] = 1f
            }
        }
    }

    /** Square dilation by [radius] pixels, separable. */
    fun dilate(mask: BooleanArray, w: Int, h: Int, radius: Int): BooleanArray {
        fun pass(src: BooleanArray, n: Int, lines: Int, at: (line: Int, j: Int) -> Int): BooleanArray {
            val out = BooleanArray(src.size)
            val dist = IntArray(n)
            for (line in 0 until lines) {
                var last = -1_000_000
                for (j in 0 until n) { if (src[at(line, j)]) last = j; dist[j] = j - last }
                last = 1_000_000
                for (j in n - 1 downTo 0) { if (src[at(line, j)]) last = j; out[at(line, j)] = min(dist[j], last - j) <= radius }
            }
            return out
        }
        val rows = pass(mask, w, h) { y, x -> y * w + x }
        return pass(rows, h, w) { x, y -> y * w + x }
    }

    /** Separable box blur of radius [r]. */
    fun boxBlur(src: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        fun pass(a: FloatArray, n: Int, lines: Int, at: (line: Int, j: Int) -> Int): FloatArray {
            val out = FloatArray(a.size)
            for (line in 0 until lines) {
                var sum = 0f
                for (j in -r..r) sum += a[at(line, j.coerceIn(0, n - 1))]
                for (j in 0 until n) {
                    out[at(line, j)] = sum / (2 * r + 1)
                    sum += a[at(line, min(j + r + 1, n - 1))] - a[at(line, max(j - r, 0))]
                }
            }
            return out
        }
        return pass(pass(src, w, h) { y, x -> y * w + x }, h, w) { x, y -> y * w + x }
    }

    private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    private fun px(v: Float) = v.roundToInt().coerceIn(0, 255)

    private const val BINS = 256
    /** Half-width of the soft edge between layers, in nearness units. */
    private const val FEATHER = 0.03f
}

/**
 * Splits a photo into a background and one subject layer from a subject matte (P3-07b). The subject keeps its own pixels
 * (soft edge); the background is the photo with the subject area filled in from its surroundings, so
 * nothing new is invented, it only matters where the subject moves off its old spot.
 */
object SubjectLayers {
    class Split(val background: IntArray, val subject: IntArray, val cx: Float, val cy: Float)

    /** [alpha] is the matte already resampled to [w] x [h]; null when it holds no subject. */
    fun split(argb: IntArray, alpha: FloatArray, w: Int, h: Int): Split? {
        var minX = w; var minY = h; var maxX = -1; var maxY = -1
        for (i in alpha.indices) if (alpha[i] > 0.5f) {
            val x = i % w; val y = i / w
            if (x < minX) minX = x; if (x > maxX) maxX = x
            if (y < minY) minY = y; if (y > maxY) maxY = y
        }
        if (maxX < 0) return null
        val soft = DepthLayers.boxBlur(alpha, w, h, maxOf(1, maxOf(w, h) / 400))
        val a = FloatArray(soft.size) { smooth(soft[it]) }
        // Fill under a slightly grown mask so the subject's old edge pixels don't bleed into the background.
        val grown = DepthLayers.dilate(BooleanArray(a.size) { a[it] > 0.02f }, w, h, maxOf(2, maxOf(w, h) / 150))
        val bg = DepthLayers.fill(argb, BooleanArray(a.size) { !grown[it] }, w, h)
        // Straight (unpremultiplied) colour, like the depth layers; Android premultiplies on load.
        val subject = IntArray(argb.size) { i -> ((a[i] * 255 + 0.5f).toInt().coerceIn(0, 255) shl 24) or (argb[i] and 0xFFFFFF) }
        return Split(bg, subject, (minX + maxX + 1) / 2f / w, (minY + maxY + 1) / 2f / h)
    }

    private fun smooth(x: Float): Float {
        val t = ((x - 0.3f) / 0.4f).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }
}
