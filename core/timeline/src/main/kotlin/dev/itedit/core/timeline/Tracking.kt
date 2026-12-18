package dev.itedit.core.timeline

import kotlin.math.abs
import kotlin.math.sqrt

/** A grayscale picture, [px] holds 0..255 values row by row. */
class LumaFrame(val w: Int, val h: Int, val px: IntArray) {
    init {
        require(px.size == w * h) { "Luma size mismatch" }
    }
}

/**
 * Follows a small patch of picture from frame to frame (N-10): zero-mean normalised cross-correlation inside a search
 * window around the last position, then a sub-pixel refine. The patch is blended slowly toward its new look so
 * it survives gentle turns and light changes. Free and on-device; no model needed.
 *
 * [cx], [cy] is the patch center in pixels of [first], [half] its half-size, [search] how far it may move between
 * two frames.
 */
class PatchTracker(first: LumaFrame, cx: Float, cy: Float, private val half: Int = 12, private val search: Int = 24) {
    /** Where the patch is after a frame, in pixels, and how well it matched (1 = identical, <[LOST] = lost). */
    data class Step(val x: Float, val y: Float, val score: Float) {
        val lost: Boolean get() = score < LOST
    }

    private val side = 2 * half + 1
    private var tpl = FloatArray(side * side)
    private var x = cx.coerceIn(half.toFloat(), (first.w - 1 - half).toFloat())
    private var y = cy.coerceIn(half.toFloat(), (first.h - 1 - half).toFloat())

    init {
        require(first.w > side && first.h > side) { "Picture smaller than the patch" }
        cut(first, x.toInt(), y.toInt(), tpl)
        center(tpl)
    }

    /** Position after the first frame (the starting point). */
    val start: Step get() = Step(x, y, 1f)

    /** Finds the patch in [f] (same size as the first frame). While lost, the last position is held. */
    fun next(f: LumaFrame): Step {
        val tNorm = norm(tpl)
        val buf = FloatArray(side * side)
        val ix = x.toInt()
        val iy = y.toInt()
        fun score(px: Int, py: Int): Float {
            if (px < half || py < half || px > f.w - 1 - half || py > f.h - 1 - half) return -1f
            cut(f, px, py, buf)
            center(buf)
            val n = norm(buf)
            if (n < 1e-3f || tNorm < 1e-3f) return -1f
            var dot = 0f
            for (i in buf.indices) dot += buf[i] * tpl[i]
            return dot / (n * tNorm)
        }
        var best = -2f
        var bx = ix
        var by = iy
        for (dy in -search..search step 2) for (dx in -search..search step 2) {
            val s = score(ix + dx, iy + dy)
            if (s > best) { best = s; bx = ix + dx; by = iy + dy }
        }
        val cx0 = bx
        val cy0 = by
        for (dy in -1..1) for (dx in -1..1) {
            if (dx == 0 && dy == 0) continue
            val s = score(cx0 + dx, cy0 + dy)
            if (s > best) { best = s; bx = cx0 + dx; by = cy0 + dy }
        }
        if (best < LOST) return Step(x, y, best.coerceAtLeast(0f))
        val c = score(bx, by)
        val sub = Pair(
            parabola(score(bx - 1, by), c, score(bx + 1, by)),
            parabola(score(bx, by - 1), c, score(bx, by + 1)),
        )
        x = bx + sub.first
        y = by + sub.second
        if (best >= ADAPT) {
            cut(f, bx, by, buf)
            center(buf)
            for (i in tpl.indices) tpl[i] = tpl[i] * (1 - BLEND) + buf[i] * BLEND
        }
        return Step(x, y, best)
    }

    private fun parabola(a: Float, b: Float, c: Float): Float {
        if (a < 0 || c < 0) return 0f
        val d = a - 2 * b + c
        return if (abs(d) < 1e-6f) 0f else (0.5f * (a - c) / d).coerceIn(-0.5f, 0.5f)
    }

    private fun cut(f: LumaFrame, cx: Int, cy: Int, out: FloatArray) {
        var i = 0
        for (yy in cy - half..cy + half) for (xx in cx - half..cx + half) out[i++] = f.px[yy * f.w + xx].toFloat()
    }

    private fun center(a: FloatArray) {
        var m = 0f
        for (v in a) m += v
        m /= a.size
        for (i in a.indices) a[i] -= m
    }

    private fun norm(a: FloatArray): Float {
        var s = 0f
        for (v in a) s += v * v
        return sqrt(s)
    }

    companion object {
        /** Below this match the patch counts as lost (hidden, left the picture, changed too much). */
        const val LOST = 0.4f
        private const val ADAPT = 0.6f
        private const val BLEND = 0.15f
    }
}

/** One tracked position: [timelineUs] on the timeline, [x], [y] in 0..1 of the picture (y down). */
data class TrackSample(val timelineUs: Long, val x: Float, val y: Float)

/** Turns tracked positions into a few editable keyframes (N-10). */
object Tracking {
    /** Frame units (-1..1 across the frame) moved per picture fraction. */
    private const val UNITS = 2f

    /** Averages each position with its neighbours; the ends stay put. */
    fun smooth(s: List<TrackSample>): List<TrackSample> = s.mapIndexed { i, p ->
        if (i == 0 || i == s.lastIndex) p
        else TrackSample(p.timelineUs, (s[i - 1].x + p.x + s[i + 1].x) / 3f, (s[i - 1].y + p.y + s[i + 1].y) / 3f)
    }

    /** Drops samples that lie within [eps] (picture fraction) of the straight line between the kept ones. */
    fun simplify(s: List<TrackSample>, eps: Float = 0.004f): List<TrackSample> {
        if (s.size <= 2) return s
        val keep = BooleanArray(s.size).also { it[0] = true; it[s.lastIndex] = true }
        fun rec(a: Int, b: Int) {
            var worst = -1
            var err = eps
            for (i in a + 1 until b) {
                val t = (s[i].timelineUs - s[a].timelineUs).toFloat() / (s[b].timelineUs - s[a].timelineUs)
                val e = maxOf(abs(s[a].x + (s[b].x - s[a].x) * t - s[i].x), abs(s[a].y + (s[b].y - s[a].y) * t - s[i].y))
                if (e > err) { err = e; worst = i }
            }
            if (worst >= 0) { keep[worst] = true; rec(a, worst); rec(worst, b) }
        }
        rec(0, s.lastIndex)
        return s.filterIndexed { i, _ -> keep[i] }
    }

    /**
     * X and Y keyframes that move [clip] along [samples] (timeline order), starting from where it sits at the first
     * sample, so place the layer on the subject first. [yDown] is true for text and sticker layers, whose Y grows
     * downward; picture layers use Y up.
     */
    fun keys(clip: Clip, samples: List<TrackSample>, yDown: Boolean): Pair<Animated, Animated> {
        val pts = simplify(smooth(samples)).distinctBy { it.timelineUs }
        val first = pts.first()
        val src0 = clip.sourceAt(first.timelineUs)
        val x0 = clip.props.x.at(src0)
        val y0 = clip.props.y.at(src0)
        val sign = if (yDown) 1f else -1f
        fun key(src: Long, v: Float, p: Prop) = Keyframe(src, v.coerceIn(p.min, p.max), Easing.LINEAR)
        val xs = pts.map { key(clip.sourceAt(it.timelineUs), x0 + (it.x - first.x) * UNITS, Prop.X) }.distinctBy { it.sourceUs }
        val ys = pts.map { key(clip.sourceAt(it.timelineUs), y0 + sign * (it.y - first.y) * UNITS, Prop.Y) }.distinctBy { it.sourceUs }
        return Animated(x0, xs) to Animated(y0, ys)
    }
}
