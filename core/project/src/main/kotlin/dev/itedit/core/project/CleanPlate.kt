package dev.itedit.core.project

/**
 * Clean plate for removing a moving person or object from a locked-off shot: the per-pixel, per-channel median of
 * several frames of the same clip. Whatever moves is covered in fewer than half of the frames, so it drops out and the
 * background that was behind it stays. Pure math, no Android types.
 */
object CleanPlate {
    /** Median of equally sized ARGB [frames] (opaque result). */
    fun median(frames: List<IntArray>): IntArray {
        require(frames.isNotEmpty()) { "Need at least one frame" }
        val n = frames.size
        val size = frames[0].size
        require(frames.all { it.size == size }) { "Frames must have the same size" }
        val out = IntArray(size)
        val r = IntArray(n); val g = IntArray(n); val b = IntArray(n)
        for (i in 0 until size) {
            for (k in 0 until n) {
                val p = frames[k][i]
                r[k] = (p shr 16) and 0xFF; g[k] = (p shr 8) and 0xFF; b[k] = p and 0xFF
            }
            out[i] = (0xFF shl 24) or (mid(r) shl 16) or (mid(g) shl 8) or mid(b)
        }
        return out
    }

    private fun mid(a: IntArray): Int {
        a.sort()
        return if (a.size % 2 == 1) a[a.size / 2] else (a[a.size / 2 - 1] + a[a.size / 2]) / 2
    }

    /** [count] source times spread evenly over [startUs]..[endUs], away from the very edges. */
    fun sampleTimes(startUs: Long, endUs: Long, count: Int = 9): List<Long> =
        List(count) { startUs + (endUs - startUs) * (2 * it + 1) / (2L * count) }
}
