package dev.itedit.core.project

/** A pixel position. */
class Pt(val x: Int, val y: Int)

/**
 * Centre lines of letters, for the calligraphy write-on: thins a filled letter mask to one pixel wide and walks it
 * into pen strokes in writing order. Pure maths on a bitmap-like mask, so it is tested on the JVM.
 */
object Skeleton {
    /** Zhang-Suen thinning of [mask] (row-major, [w] x [h]); returns a new mask. */
    fun thin(mask: BooleanArray, w: Int, h: Int): BooleanArray {
        val m = mask.copyOf()
        fun at(x: Int, y: Int) = x in 0 until w && y in 0 until h && m[y * w + x]
        val drop = ArrayList<Int>()
        var changed = true
        while (changed) {
            changed = false
            for (step in 0..1) {
                drop.clear()
                for (y in 0 until h) for (x in 0 until w) {
                    if (!m[y * w + x]) continue
                    val p2 = at(x, y - 1); val p3 = at(x + 1, y - 1); val p4 = at(x + 1, y); val p5 = at(x + 1, y + 1)
                    val p6 = at(x, y + 1); val p7 = at(x - 1, y + 1); val p8 = at(x - 1, y); val p9 = at(x - 1, y - 1)
                    val n = listOf(p2, p3, p4, p5, p6, p7, p8, p9).count { it }
                    if (n < 2 || n > 6) continue
                    val seq = listOf(p2, p3, p4, p5, p6, p7, p8, p9, p2)
                    var transitions = 0
                    for (i in 0 until 8) if (!seq[i] && seq[i + 1]) transitions++
                    if (transitions != 1) continue
                    val ok = if (step == 0) !(p2 && p4 && p6) && !(p4 && p6 && p8) else !(p2 && p4 && p8) && !(p2 && p6 && p8)
                    if (ok) drop.add(y * w + x)
                }
                if (drop.isNotEmpty()) { changed = true; for (i in drop) m[i] = false }
            }
        }
        return m
    }

    /**
     * Walks a thinned mask into strokes. Strokes start at line ends (the rightmost first when [rtl], else the leftmost),
     * so a joined word is written in one go before the next word; each continues as straight as it can.
     * Strokes shorter than [minLen] pixels are dropped (they are spurs the brush covers anyway).
     */
    fun strokes(skel: BooleanArray, w: Int, h: Int, rtl: Boolean, minLen: Int = 3): List<List<Pt>> {
        fun on(x: Int, y: Int) = x in 0 until w && y in 0 until h && skel[y * w + x]
        fun degree(x: Int, y: Int): Int { var n = 0; for (dy in -1..1) for (dx in -1..1) if ((dx != 0 || dy != 0) && on(x + dx, y + dy)) n++; return n }
        val starts = ArrayList<Int>()
        for (i in skel.indices) if (skel[i]) starts.add(i)
        val dir = if (rtl) -1 else 1
        starts.sortWith(compareBy({ if (degree(it % w, it / w) <= 1) 0 else 1 }, { dir * (it % w) }, { it / w }))
        val seen = BooleanArray(w * h)
        val out = ArrayList<List<Pt>>()
        for (s in starts) {
            if (seen[s]) continue
            var x = s % w
            var y = s / w
            seen[s] = true
            val path = arrayListOf(Pt(x, y))
            var dx = 0
            var dy = 0
            while (true) {
                var bx = 0; var by = 0; var best = Int.MIN_VALUE; var join: Pt? = null
                for (oy in -1..1) for (ox in -1..1) {
                    if (ox == 0 && oy == 0) continue
                    val nx = x + ox; val ny = y + oy
                    if (!on(nx, ny)) continue
                    if (seen[ny * w + nx]) { if (join == null && path.size > 1 && (path[path.size - 2].x != nx || path[path.size - 2].y != ny)) join = Pt(nx, ny); continue }
                    val score = ox * dx + oy * dy + (if (ox == 0 || oy == 0) 1 else 0)
                    if (score > best) { best = score; bx = ox; by = oy }
                }
                if (best == Int.MIN_VALUE) { join?.let { path.add(it) }; break }
                x += bx; y += by; dx = bx; dy = by
                seen[y * w + x] = true
                path.add(Pt(x, y))
            }
            if (path.size >= minLen) out.add(path)
        }
        return out
    }
}
