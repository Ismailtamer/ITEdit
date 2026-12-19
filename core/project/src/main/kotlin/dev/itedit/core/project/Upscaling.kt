package dev.itedit.core.project

import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.sqrt

/** Output size of an upscale: the short side in pixels. */
enum class UpscaleTarget(val label: String, val shortSide: Int) {
    HD("HD 1080p", 1080),
    UHD("UHD 4K", 2160),
}

/**
 * Plans for upscaling (N-27). Fast: FFmpeg Lanczos plus a light unsharp mask. AI: a 4x super-resolution network
 * (EDSR, LiteRT) run on 128 px tiles, then fitted to the target. Pure maths, no Android.
 */
object Upscaling {

    const val TILE = 128
    const val SCALE = 4
    /** AI video runs frame by frame: frame rate and clip length are capped so a job finishes in minutes, not hours. */
    const val MAX_AI_FPS = 30

    fun maxAiVideoUs(target: UpscaleTarget): Long = if (target == UpscaleTarget.UHD) 10_000_000L else 20_000_000L

    private const val MARGIN = 8
    private const val STRIDE = TILE - 2 * MARGIN

    /** A square network window at ([x], [y]) in the source; only the [keep] area is written to the result. */
    data class Tile(val x: Int, val y: Int, val keepX: Int, val keepY: Int, val keepW: Int, val keepH: Int)

    /** Windows that cover a [w] x [h] picture, each keeping its middle so tile seams fall away from the edges. */
    fun tiles(w: Int, h: Int): List<Tile> {
        require(w > 0 && h > 0)
        val xs = axis(w)
        val ys = axis(h)
        return ys.flatMap { (oy, ky, kh) -> xs.map { (ox, kx, kw) -> Tile(ox, oy, kx, ky, kw, kh) } }
    }

    /** (window origin, keep start, keep length) along one axis. A picture under [TILE] gets origin 0 (padded by the caller). */
    private fun axis(size: Int): List<Triple<Int, Int, Int>> {
        val out = mutableListOf<Triple<Int, Int, Int>>()
        var start = 0
        while (start < size) {
            val end = min(size, start + STRIDE)
            val origin = (start - MARGIN).coerceIn(0, maxOf(0, size - TILE))
            out += Triple(origin, start, end - start)
            start = end
        }
        return out
    }

    /** Final size for a [w] x [h] source at [target]: the short side becomes the target, both sides even. Null when already big enough. */
    fun targetSize(w: Int, h: Int, target: UpscaleTarget): Pair<Int, Int>? {
        if (w <= 0 || h <= 0 || min(w, h) >= target.shortSide) return null
        val k = target.shortSide.toDouble() / min(w, h)
        return even(w * k) to even(h * k)
    }

    /** Size to feed the network for a photo: whole source, shrunk only when the 4x result would pass [maxOutPixels]. */
    fun photoInputSize(w: Int, h: Int, maxOutPixels: Long = 16_000_000L): Pair<Int, Int> {
        val outPixels = w.toLong() * h * SCALE * SCALE
        if (outPixels <= maxOutPixels) return w to h
        val k = sqrt(maxOutPixels.toDouble() / outPixels)
        return maxOf(1, (w * k).toInt()) to maxOf(1, (h * k).toInt())
    }

    /** Frame size for video: the short side never above a quarter of the target (the network adds 4x), never enlarged. */
    fun videoInputSize(w: Int, h: Int, target: UpscaleTarget): Pair<Int, Int> {
        val cap = target.shortSide / SCALE
        if (min(w, h) <= cap) return even(w.toDouble()) to even(h.toDouble())
        val k = cap.toDouble() / min(w, h)
        return even(w * k) to even(h * k)
    }

    /** Tiles the network runs for a [w] x [h] picture, for a progress estimate. */
    fun tileCount(w: Int, h: Int): Int = ceil(w / STRIDE.toDouble()).toInt() * ceil(h / STRIDE.toDouble()).toInt()

    /** Fast video/photo filter: Lanczos to the target, then a gentle unsharp mask to bring back edge detail. */
    fun fastFilter(w: Int, h: Int, target: UpscaleTarget): String {
        val (tw, th) = targetSize(w, h, target) ?: (even(w.toDouble()) to even(h.toDouble()))
        return "scale=$tw:$th:flags=lanczos,unsharp=5:5:0.8:5:5:0.0"
    }

    private fun even(v: Double): Int = (v.toInt() / 2 * 2).coerceAtLeast(2)
}
