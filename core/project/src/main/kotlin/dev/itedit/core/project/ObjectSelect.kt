package dev.itedit.core.project

/**
 * Point-and-box object selection on a small picture (the smart cutout): an interactive colour-model segmenter that
 * runs anywhere, with no model file. A box or a tap names the thing; colour histograms of the thing and of its
 * surroundings are refined a few rounds and the result is kept connected to where the user pointed. [follow] then
 * carries a picked mask from one video sample to the next. Output is a 0..1 probability map, [side] x [side], top row
 * first: the same form as the person segmenter's, so it feeds the same matte file and the same edge sliders.
 */
object ObjectSelect {
    /** A box (corners 0..1 of the picture, y down) or a single tap. */
    sealed interface Prompt {
        data class Box(val x0: Float, val y0: Float, val x1: Float, val y1: Float) : Prompt
        data class Tap(val x: Float, val y: Float) : Prompt

        /** A line drawn around the thing: corner points 0..1 of the picture, y down, closed automatically. */
        data class Lasso(val points: List<Pair<Float, Float>>) : Prompt
    }

    /**
     * How readily the pick grabs pixels that only look a bit like the thing, 0..1: low keeps to the clear core, high
     * takes in shadows and blurry edges. 0.5 is the neutral setting.
     */
    internal fun threshold(sensitivity: Float): Float = 0.8f - 0.6f * sensitivity.coerceIn(0f, 1f)

    /** Edge pixels (indices) of the 0.5-level of [mask]: where an outline around the thing is drawn. */
    fun outline(mask: FloatArray, side: Int): IntArray {
        val out = ArrayList<Int>()
        for (y in 0 until side) for (x in 0 until side) {
            val i = y * side + x
            if (mask[i] <= 0.5f) continue
            if (x == 0 || y == 0 || x == side - 1 || y == side - 1 || mask[i - 1] <= 0.5f || mask[i + 1] <= 0.5f ||
                mask[i - side] <= 0.5f || mask[i + side] <= 0.5f) out += i
        }
        return out.toIntArray()
    }

    /** Pixels of a [side] x [side] grid inside the closed line through [points] (0..1, even-odd rule). */
    internal fun insideLine(points: List<Pair<Float, Float>>, side: Int): BooleanArray {
        val inside = BooleanArray(side * side)
        if (points.size < 3) return inside
        for (y in 0 until side) {
            val py = (y + 0.5f) / side
            for (x in 0 until side) {
                val px = (x + 0.5f) / side
                var odd = false
                var j = points.size - 1
                for (i in points.indices) {
                    val (xi, yi) = points[i]
                    val (xj, yj) = points[j]
                    if ((yi > py) != (yj > py) && px < (xj - xi) * (py - yi) / (yj - yi) + xi) odd = !odd
                    j = i
                }
                inside[y * side + x] = odd
            }
        }
        return inside
    }

    /** Picks the object named by [prompt] in [rgb] (packed 0xRRGGBB or ARGB ints, [side] x [side]). */
    fun pick(rgb: IntArray, side: Int, prompt: Prompt, sensitivity: Float = 0.5f): FloatArray {
        require(rgb.size == side * side) { "Picture must be square" }
        val n = side * side
        val fg = BooleanArray(n)
        val allowed = BooleanArray(n) { true }
        val bg = BooleanArray(n)
        val seeds: IntArray
        val wholePictureAsBackground: Boolean
        when (prompt) {
            is Prompt.Box -> {
                val x0 = (minOf(prompt.x0, prompt.x1) * side).toInt().coerceIn(0, side - 1)
                val x1 = (maxOf(prompt.x0, prompt.x1) * side).toInt().coerceIn(x0 + 1, side)
                val y0 = (minOf(prompt.y0, prompt.y1) * side).toInt().coerceIn(0, side - 1)
                val y1 = (maxOf(prompt.y0, prompt.y1) * side).toInt().coerceIn(y0 + 1, side)
                val mx = (x1 - x0) * 3 / 10
                val my = (y1 - y0) * 3 / 10
                val list = ArrayList<Int>()
                for (y in 0 until side) for (x in 0 until side) {
                    val i = y * side + x
                    val inside = x in x0 until x1 && y in y0 until y1
                    allowed[i] = inside
                    bg[i] = !inside
                    if (inside && x in (x0 + mx) until maxOf(x0 + mx + 1, x1 - mx) && y in (y0 + my) until maxOf(y0 + my + 1, y1 - my)) {
                        fg[i] = true
                        list += i
                    }
                }
                seeds = list.toIntArray()
                wholePictureAsBackground = false
            }
            is Prompt.Lasso -> {
                val inside = insideLine(prompt.points, side)
                var x0 = side; var x1 = 0; var y0 = side; var y1 = 0
                for (i in 0 until n) if (inside[i]) {
                    x0 = minOf(x0, i % side); x1 = maxOf(x1, i % side); y0 = minOf(y0, i / side); y1 = maxOf(y1, i / side)
                }
                if (x1 < x0) return FloatArray(n)
                // The solid middle of the loop names the thing; its rim, where the line was drawn loosely, is for colour to decide.
                val core = boxBlur(FloatArray(n) { if (inside[it]) 1f else 0f }, side, maxOf(1, minOf(x1 - x0, y1 - y0) / 6))
                val list = ArrayList<Int>()
                for (i in 0 until n) {
                    allowed[i] = inside[i]
                    bg[i] = !inside[i]
                    fg[i] = inside[i] && core[i] >= 0.999f
                    if (fg[i]) list += i
                }
                if (list.isEmpty()) for (i in 0 until n) if (inside[i]) { fg[i] = true; list += i }
                seeds = list.toIntArray()
                wholePictureAsBackground = false
            }
            is Prompt.Tap -> {
                val cx = (prompt.x * side).toInt().coerceIn(0, side - 1)
                val cy = (prompt.y * side).toInt().coerceIn(0, side - 1)
                val r = maxOf(2, side / 32)
                val list = ArrayList<Int>()
                for (y in maxOf(0, cy - r)..minOf(side - 1, cy + r)) for (x in maxOf(0, cx - r)..minOf(side - 1, cx + r)) {
                    if ((x - cx) * (x - cx) + (y - cy) * (y - cy) <= r * r) {
                        fg[y * side + x] = true
                        list += y * side + x
                    }
                }
                seeds = list.toIntArray()
                wholePictureAsBackground = true
            }
        }
        val p = refine(rgb, side, fg, bg, allowed, seeds, wholePictureAsBackground, ROUNDS, forceSeeds = true, threshold(sensitivity))
        return if (seeds.isEmpty()) FloatArray(n) else p
    }

    /**
     * Carries [prior] (the pick at the previous video sample) onto the next picture [rgb]: the solid core of the old
     * mask is the object, everything beyond [REACH] pixels of it is background, and the band between is decided by
     * colour. An empty result means the object left the picture.
     */
    fun follow(rgb: IntArray, side: Int, prior: FloatArray): FloatArray {
        val n = side * side
        val on = FloatArray(n) { if (prior[it] > 0.5f) 1f else 0f }
        val core = boxBlur(on, side, CORE)
        val reach = boxBlur(on, side, REACH)
        val fg = BooleanArray(n) { core[it] >= 0.999f }
        val seeds = (0 until n).filter { fg[it] }.toIntArray()
        if (seeds.size < MIN_SEEDS) return FloatArray(n)
        val allowed = BooleanArray(n) { reach[it] > 0.001f }
        val bg = BooleanArray(n) { !allowed[it] }
        // Seeds only teach the colour model here: after movement some of them may no longer be on the object.
        return refine(rgb, side, fg, bg, allowed, seeds, false, 3, forceSeeds = false, 0.5f)
    }

    /**
     * Makes a pick of people whole. Colour alone loses faces and hair on old grey photos, so a person-shaped prior
     * ([person]: probability 0..1 per pixel from a person segmenter) is merged in: every person blob in the area the
     * user marked that mostly overlaps the pick joins it, then holes inside are filled and small gaps closed. A pick
     * that is not a person (no blob overlaps it) only gets the hole fill.
     */
    fun withPeople(pick: FloatArray, person: FloatArray, side: Int, prompt: Prompt): FloatArray {
        val n = side * side
        if (pick.none { it > 0.5f }) return pick
        val region = BooleanArray(n)
        when (prompt) {
            is Prompt.Box -> {
                val x0 = (minOf(prompt.x0, prompt.x1) * side).toInt(); val x1 = (maxOf(prompt.x0, prompt.x1) * side).toInt()
                val y0 = (minOf(prompt.y0, prompt.y1) * side).toInt(); val y1 = (maxOf(prompt.y0, prompt.y1) * side).toInt()
                for (i in 0 until n) region[i] = i % side in x0..x1 && i / side in y0..y1
            }
            is Prompt.Lasso -> insideLine(prompt.points, side).copyInto(region)
            is Prompt.Tap -> {
                var x0 = side; var x1 = 0; var y0 = side; var y1 = 0
                for (i in 0 until n) if (pick[i] > 0.5f) { x0 = minOf(x0, i % side); x1 = maxOf(x1, i % side); y0 = minOf(y0, i / side); y1 = maxOf(y1, i / side) }
                val mx = (x1 - x0) / 4; val my = (y1 - y0) / 4
                for (i in 0 until n) region[i] = i % side in (x0 - mx)..(x1 + mx) && i / side in (y0 - my)..(y1 + my)
            }
        }
        val out = FloatArray(n) { if (region[it] || pick[it] > 0.5f) pick[it] else 0f }
        val seen = BooleanArray(n)
        val queue = IntArray(n)
        for (start in 0 until n) {
            if (seen[start] || person[start] <= 0.5f || !region[start]) continue
            var head = 0; var tail = 0
            queue[tail++] = start; seen[start] = true
            var overlap = 0
            while (head < tail) {
                val i = queue[head++]
                if (pick[i] > 0.5f) overlap++
                val x = i % side; val y = i / side
                for (j in intArrayOf(if (x > 0) i - 1 else -1, if (x < side - 1) i + 1 else -1, if (y > 0) i - side else -1, if (y < side - 1) i + side else -1)) {
                    if (j >= 0 && !seen[j] && person[j] > 0.5f && region[j]) { seen[j] = true; queue[tail++] = j }
                }
            }
            if (overlap >= 0.3f * tail) for (k in 0 until tail) out[queue[k]] = maxOf(out[queue[k]], person[queue[k]])
        }
        // Close small gaps (grow then shrink), then fill whatever is fully enclosed.
        val on = FloatArray(n) { if (out[it] > 0.5f) 1f else 0f }
        val grown = boxBlur(on, side, 2)
        val closed = boxBlur(FloatArray(n) { if (grown[it] > 0.05f) 1f else 0f }, side, 2)
        val solid = BooleanArray(n) { out[it] > 0.5f || (closed[it] > 0.95f && region[it]) }
        val outside = BooleanArray(n)
        var head = 0; var tail = 0
        for (i in 0 until n) if ((i % side == 0 || i % side == side - 1 || i / side == 0 || i / side == side - 1) && !solid[i]) { outside[i] = true; queue[tail++] = i }
        while (head < tail) {
            val i = queue[head++]
            val x = i % side; val y = i / side
            for (j in intArrayOf(if (x > 0) i - 1 else -1, if (x < side - 1) i + 1 else -1, if (y > 0) i - side else -1, if (y < side - 1) i + side else -1)) {
                if (j >= 0 && !outside[j] && !solid[j]) { outside[j] = true; queue[tail++] = j }
            }
        }
        // Enclosed holes are filled only while small: a big one is the gap between an arm and a body, not a face.
        val limit = (0.06 * solid.count { it }).toInt()
        val fill = BooleanArray(n) { solid[it] }
        val visited = BooleanArray(n) { solid[it] || outside[it] }
        for (start in 0 until n) {
            if (visited[start]) continue
            head = 0; tail = 0
            queue[tail++] = start; fill[start] = true; visited[start] = true
            while (head < tail) {
                val i = queue[head++]
                val x = i % side; val y = i / side
                for (j in intArrayOf(if (x > 0) i - 1 else -1, if (x < side - 1) i + 1 else -1, if (y > 0) i - side else -1, if (y < side - 1) i + side else -1)) {
                    if (j >= 0 && !visited[j]) { fill[j] = true; visited[j] = true; queue[tail++] = j }
                }
            }
            if (tail > limit) for (k in 0 until tail) fill[queue[k]] = false
        }
        return boxBlur(FloatArray(n) { if (fill[it]) 1f else 0f }, side, 1)
    }

    /** Mean and standard deviation (0..1) of each colour channel, weighted by [weight]: [mr, mg, mb, sr, sg, sb]. */
    fun weightedStats(rgb: IntArray, weight: FloatArray?): FloatArray {
        val sum = DoubleArray(3)
        val sq = DoubleArray(3)
        var total = 0.0
        for (i in rgb.indices) {
            val w = (weight?.get(i) ?: 1f).toDouble()
            if (w <= 0.0) continue
            total += w
            for (c in 0..2) {
                val v = (rgb[i] shr (16 - 8 * c) and 255) / 255.0
                sum[c] += v * w
                sq[c] += v * v * w
            }
        }
        if (total <= 0.0) return floatArrayOf(0.5f, 0.5f, 0.5f, 0.2f, 0.2f, 0.2f)
        val out = FloatArray(6)
        for (c in 0..2) {
            val m = sum[c] / total
            out[c] = m.toFloat()
            out[3 + c] = kotlin.math.sqrt(maxOf(0.0, sq[c] / total - m * m)).toFloat()
        }
        return out
    }

    private fun refine(
        rgb: IntArray, side: Int, fgSeed: BooleanArray, bgSeed: BooleanArray, allowed: BooleanArray, seeds: IntArray,
        wholePictureAsBackground: Boolean, rounds: Int, forceSeeds: Boolean, thr: Float,
    ): FloatArray {
        val n = side * side
        val bin = IntArray(n) { val c = rgb[it]; ((c shr 20 and 15) shl 8) or ((c shr 12 and 15) shl 4) or (c shr 4 and 15) }
        var label = BooleanArray(n) { fgSeed[it] }
        var p = FloatArray(n) { if (fgSeed[it]) 1f else 0f }
        val all = DoubleArray(BINS)
        if (wholePictureAsBackground) for (i in 0 until n) all[bin[i]] += 1.0
        repeat(rounds) {
            val f = DoubleArray(BINS)
            val b = if (wholePictureAsBackground) all else DoubleArray(BINS)
            var fTot = 0.0
            var bTot = 0.0
            for (i in 0 until n) {
                if (label[i]) { f[bin[i]] += 1.0; fTot += 1.0 }
                else if (!wholePictureAsBackground && (bgSeed[i] || (!allowed[i]))) { b[bin[i]] += 1.0; bTot += 1.0 }
            }
            if (wholePictureAsBackground) bTot = n.toDouble()
            if (fTot < 1.0 || bTot < 1.0) return FloatArray(n)
            val raw = FloatArray(n)
            for (i in 0 until n) {
                val q = bin[i]
                val pf = (f[q] + 0.1) / fTot
                val pb = (b[q] + 0.1) / bTot
                raw[i] = (pf / (pf + pb)).toFloat()
            }
            val smooth = boxBlur(boxBlur(raw, side, 1), side, 1)
            val shift = 0.5f - thr
            for (i in 0 until n) {
                smooth[i] = when {
                    forceSeeds && fgSeed[i] -> 1f
                    !allowed[i] || bgSeed[i] -> 0f
                    else -> (smooth[i] + shift).coerceIn(0f, 1f)
                }
            }
            p = connected(smooth, side, seeds)
            label = BooleanArray(n) { p[it] > 0.5f }
        }
        return boxBlur(p, side, 1)
    }

    /** Zeroes everything not 4-connected, through pixels above one half, to one of [seeds]. */
    private fun connected(p: FloatArray, side: Int, seeds: IntArray): FloatArray {
        val n = side * side
        val keep = BooleanArray(n)
        val queue = IntArray(n)
        var head = 0
        var tail = 0
        for (s in seeds) if (p[s] > 0.5f && !keep[s]) { keep[s] = true; queue[tail++] = s }
        while (head < tail) {
            val i = queue[head++]
            val x = i % side
            val y = i / side
            if (x > 0 && !keep[i - 1] && p[i - 1] > 0.5f) { keep[i - 1] = true; queue[tail++] = i - 1 }
            if (x < side - 1 && !keep[i + 1] && p[i + 1] > 0.5f) { keep[i + 1] = true; queue[tail++] = i + 1 }
            if (y > 0 && !keep[i - side] && p[i - side] > 0.5f) { keep[i - side] = true; queue[tail++] = i - side }
            if (y < side - 1 && !keep[i + side] && p[i + side] > 0.5f) { keep[i + side] = true; queue[tail++] = i + side }
        }
        return FloatArray(n) { if (keep[it]) p[it] else 0f }
    }

    /** Separable box blur of radius [r] (outside the picture counts as 0, so a mask touching the border erodes there). */
    internal fun boxBlur(src: FloatArray, side: Int, r: Int): FloatArray {
        val tmp = FloatArray(src.size)
        val out = FloatArray(src.size)
        for (y in 0 until side) for (x in 0 until side) {
            var s = 0f
            val lo = maxOf(0, x - r)
            val hi = minOf(side - 1, x + r)
            for (k in lo..hi) s += src[y * side + k]
            tmp[y * side + x] = s / (2 * r + 1)
        }
        for (y in 0 until side) for (x in 0 until side) {
            var s = 0f
            val lo = maxOf(0, y - r)
            val hi = minOf(side - 1, y + r)
            for (k in lo..hi) s += tmp[k * side + x]
            out[y * side + x] = s / (2 * r + 1)
        }
        return out
    }

    private const val BINS = 4096
    private const val ROUNDS = 4
    private const val CORE = 5
    private const val REACH = 20
    private const val MIN_SEEDS = 12
}
