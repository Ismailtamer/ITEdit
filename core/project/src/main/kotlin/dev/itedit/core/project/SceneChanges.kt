package dev.itedit.core.project

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Sensitive scene analysis (N-41), offline and pure. Input is a stream of tiny luma thumbnails ([W]x[H]) sampled a few
 * times a second; output is every sudden change (hard cut, flash, fade, whip or motion spike) plus, per scene, the
 * camera move (pan, tilt, zoom, shake or static). Cuts are told from camera moves by compensating the previous
 * frame for the best global shift/zoom before comparing, so a pan is not mistaken for a cut.
 */
object SceneChanges {
    const val W = 32
    const val H = 18

    /** One sample: [luma] is W*H bytes (0..255), row by row. */
    class FrameSig(val timeUs: Long, val luma: ByteArray) {
        init { require(luma.size == W * H) { "thumbnail must be ${W}x$H" } }
    }

    enum class Kind(val label: String) { CUT("Cut"), FLASH("Flash"), FADE("Fade"), SPIKE("Sudden motion") }
    enum class Move(val label: String) {
        STATIC("Static"), PAN_LEFT("Pan left"), PAN_RIGHT("Pan right"), TILT_UP("Tilt up"), TILT_DOWN("Tilt down"),
        ZOOM_IN("Zoom in"), ZOOM_OUT("Zoom out"), SHAKY("Handheld / shaky"),
    }

    data class Change(val timeUs: Long, val kind: Kind, val strength: Float)
    data class Scene(val startUs: Long, val endUs: Long, val move: Move, val motion: Float, val brightness: Float) {
        val durationUs: Long get() = endUs - startUs
    }
    data class Result(val changes: List<Change>, val scenes: List<Scene>)

    private const val SHIFT = 3
    private const val STRIDE = 3 // camera moves are measured over this many samples: a slow zoom is invisible between neighbours
    private val ZOOMS = floatArrayOf(1.04f, 1.08f, 1.14f, 1.22f, 0.96f, 0.92f, 0.88f, 0.82f)
    private const val EDGE = 3

    private fun px(a: ByteArray, i: Int) = a[i].toInt() and 0xFF

    private fun mean(a: ByteArray): Float { var s = 0L; for (b in a) s += b.toInt() and 0xFF; return s / (a.size * 255f) }

    private fun hist(a: ByteArray): FloatArray {
        val h = FloatArray(16)
        for (b in a) h[(b.toInt() and 0xFF) shr 4]++
        for (i in h.indices) h[i] /= a.size
        return h
    }

    /** Mean absolute difference (0..1) of cur against prev sampled through [at]. */
    private inline fun sad(cur: ByteArray, at: (Int, Int) -> Int): Float {
        var s = 0L
        var n = 0
        for (y in EDGE until H - EDGE) for (x in EDGE until W - EDGE) {
            val p = at(x, y)
            if (p < 0) continue
            s += abs(px(cur, y * W + x) - p); n++
        }
        return if (n == 0) 1f else s / (n * 255f)
    }

    private class Cmp(val hist: Float, val zero: Float, val residual: Float, val dx: Int, val dy: Int, val zoom: Float, val moving: Boolean)

    private fun compare(a: FrameSig, b: FrameSig): Cmp {
        val prev = a.luma
        val cur = b.luma
        val ha = hist(prev)
        val hb = hist(cur)
        var hd = 0f
        for (i in 0 until 16) hd += abs(ha[i] - hb[i])
        hd /= 2f
        val zero = sad(cur) { x, y -> px(prev, y * W + x) }
        var best = zero
        var bdx = 0
        var bdy = 0
        for (dy in -SHIFT..SHIFT) for (dx in -SHIFT..SHIFT) {
            if (dx == 0 && dy == 0) continue
            val s = sad(cur) { x, y ->
                val xx = x + dx
                val yy = y + dy
                if (xx !in 0 until W || yy !in 0 until H) -1 else px(prev, yy * W + xx)
            }
            if (s < best) { best = s; bdx = dx; bdy = dy }
        }
        var bestZoom = 1f
        var zoomSad = Float.MAX_VALUE
        for (z in ZOOMS) {
            val cx = (W - 1) / 2f
            val cy = (H - 1) / 2f
            val s = sad(cur) { x, y ->
                val xx = (cx + (x - cx) / z).roundToInt()
                val yy = (cy + (y - cy) / z).roundToInt()
                if (xx !in 0 until W || yy !in 0 until H) -1 else px(prev, yy * W + xx)
            }
            if (s < zoomSad) { zoomSad = s; bestZoom = z }
        }
        val transBetter = best < zero * 0.65f && (bdx != 0 || bdy != 0)
        val zoomBetter = zoomSad < zero * 0.8f && zoomSad < best
        val residual = if (zoomBetter) zoomSad else if (transBetter) best else zero
        return Cmp(hd, zero, residual, if (transBetter && !zoomBetter) bdx else 0, if (transBetter && !zoomBetter) bdy else 0, if (zoomBetter) bestZoom else 1f, transBetter || zoomBetter)
    }

    private fun median(v: List<Float>): Float = if (v.isEmpty()) 0f else v.sorted()[v.size / 2]

    /**
     * [sensitivity] 0..1: higher finds subtler changes (more false alarms). The default is deliberately high.
     * Returns empty results for fewer than two samples.
     */
    fun analyze(sigs: List<FrameSig>, sensitivity: Float = 0.75f): Result {
        if (sigs.size < 2) return Result(emptyList(), sigs.firstOrNull()?.let { listOf(Scene(it.timeUs, it.timeUs, Move.STATIC, 0f, mean(it.luma))) } ?: emptyList())
        val s = sensitivity.coerceIn(0f, 1f)
        val floor = 0.30f - 0.22f * s // 0.30 .. 0.08
        val ratio = 6f - 3f * s // spike must beat the local background by this factor
        val pairs = (1 until sigs.size).map { compare(sigs[it - 1], sigs[it]) }
        val lum = sigs.map { mean(it.luma) }
        val movePairs = (STRIDE until sigs.size).map { it to compare(sigs[it - STRIDE], sigs[it]) }
        val score = pairs.map { 0.6f * it.residual + 0.4f * it.hist }

        val changes = mutableListOf<Change>()
        val taken = BooleanArray(sigs.size) // sample indexes already explained (flash or fade)

        // Flash: one bright sample that returns to where it was.
        for (i in 1 until sigs.size - 1) {
            if (lum[i] - lum[i - 1] > 0.2f && abs(lum[i + 1] - lum[i - 1]) < 0.1f) {
                changes += Change(sigs[i].timeUs, Kind.FLASH, lum[i] - lum[i - 1]); taken[i] = true; taken[i + 1] = true
            }
        }
        // Fade to or from black: a steady slide of brightness that ends (or starts) near black.
        for (i in 3 until sigs.size) {
            val toBlack = lum[i] < 0.06f && lum[i - 3] - lum[i] > 0.25f && lum[i - 3] > lum[i - 2] && lum[i - 2] > lum[i - 1] && lum[i - 1] >= lum[i]
            val fromBlack = lum[i - 3] < 0.06f && lum[i] - lum[i - 3] > 0.25f && lum[i - 3] < lum[i - 2] && lum[i - 2] < lum[i - 1] && lum[i - 1] <= lum[i]
            if (toBlack || fromBlack) {
                changes += Change(sigs[if (toBlack) i else i - 3].timeUs, Kind.FADE, abs(lum[i] - lum[i - 3]))
                for (j in max(0, i - 3)..i) taken[j] = true
            }
        }
        // Cuts and spikes: a peak well above both the floor and the local background.
        for (k in pairs.indices) {
            val i = k + 1
            if (taken[i]) continue
            val v = score[k]
            val around = (max(0, k - 8)..min(pairs.size - 1, k + 8)).filter { it != k }.map { score[it] }
            val thr = max(floor, ratio * median(around))
            val neighbourMax = max(if (k > 0) score[k - 1] else 0f, if (k < pairs.size - 1) score[k + 1] else 0f)
            if (v > thr && v >= neighbourMax) {
                val kind = if (neighbourMax > 0.6f * v) Kind.SPIKE else Kind.CUT
                changes += Change(sigs[i].timeUs, kind, v)
            }
        }
        changes.sortBy { it.timeUs }

        // Scenes split at cuts and fades; camera move comes from the compensated pairs inside each.
        val bounds = changes.filter { it.kind == Kind.CUT || it.kind == Kind.FADE }.map { it.timeUs }
        val starts = listOf(sigs.first().timeUs) + bounds
        val scenes = starts.mapIndexed { n, st ->
            val en = if (n + 1 < starts.size) starts[n + 1] else sigs.last().timeUs
            val idx = (1 until sigs.size).filter { sigs[it].timeUs > st && sigs[it].timeUs < en }
            val inScene = movePairs.filter { (i, _) -> sigs[i - STRIDE].timeUs >= st && sigs[i].timeUs < en }.map { it.second }
            Scene(st, en, moveOf(inScene), idx.map { pairs[it - 1].zero }.average().toFloat().takeIf { !it.isNaN() } ?: 0f,
                idx.map { lum[it] }.average().toFloat().takeIf { !it.isNaN() } ?: lum[0])
        }.filter { it.endUs > it.startUs }
        return Result(changes, scenes)
    }

    private fun moveOf(ps: List<Cmp>): Move {
        if (ps.size < 2) return Move.STATIC
        val moving = ps.filter { it.moving }
        if (moving.size < ps.size * 0.4f) return Move.STATIC
        val zin = moving.count { it.zoom > 1f }
        val zout = moving.count { it.zoom < 1f }
        val right = moving.count { it.dx > 0 }
        val left = moving.count { it.dx < 0 }
        val down = moving.count { it.dy > 0 }
        val up = moving.count { it.dy < 0 }
        val top = maxOf(zin, zout, right, left, down, up)
        // Direction flipping back and forth is handheld shake, not a deliberate move.
        val flips = moving.zipWithNext().count { (a, b) -> (a.dx * b.dx < 0) || (a.dy * b.dy < 0) }
        if (flips > moving.size * 0.4f || top < moving.size * 0.5f) return Move.SHAKY
        return when (top) {
            zin -> Move.ZOOM_IN
            zout -> Move.ZOOM_OUT
            right -> Move.PAN_RIGHT
            left -> Move.PAN_LEFT
            down -> Move.TILT_DOWN
            else -> Move.TILT_UP
        }
    }
}

/** Timeline markers for scene changes and B-roll spots (N-41). Marker labels start with a symbol so they can be cleared apart from user markers. */
object SceneMarks {
    const val CHANGE = "⚡"
    const val BROLL = "🎞"
    val COLOR = 0xFF00BCD4.toInt()

    fun isOurs(m: dev.itedit.core.timeline.Marker) = m.color == COLOR && (m.label.startsWith(CHANGE) || m.label.startsWith(BROLL))

    /** Replaces our markers starting with [prefix] in [fromUs, toUs) by [marks] (timeline time, label); user markers stay. */
    fun set(timeline: dev.itedit.core.timeline.Timeline, prefix: String, fromUs: Long, toUs: Long, marks: List<Pair<Long, String>>, newId: () -> String): dev.itedit.core.timeline.Timeline {
        val kept = timeline.markers.filterNot { isOurs(it) && it.label.startsWith(prefix) && it.timeUs in fromUs until toUs }
        val taken = kept.map { it.timeUs }.toMutableSet()
        val added = marks.map { (t, l) -> timeline.frameRate.snap(t) to l }.filter { taken.add(it.first) }
            .map { (t, l) -> dev.itedit.core.timeline.Marker(newId(), t, l, COLOR) }
        return timeline.copy(markers = (kept + added).sortedBy { it.timeUs })
    }

    fun clear(timeline: dev.itedit.core.timeline.Timeline) = timeline.copy(markers = timeline.markers.filterNot(::isOurs))
}
