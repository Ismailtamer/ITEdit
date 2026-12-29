package dev.itedit.core.project

import dev.itedit.core.timeline.ClipEffect
import dev.itedit.core.timeline.ColorAdjust
import dev.itedit.core.timeline.EffectKind
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Picker thumbnails: CPU versions of the clip effects ([EffectKind], same math as `FxEffects` in `core:media`) and
 * of looks ([CubeLut]) on a small ARGB picture. Animated effects show one telling moment. Matrices run in linear
 * light like the preview ([ColorGrade]); LUTs run on display values, the space `.cube` looks are made for.
 */
object FxPreview {
    /** Effects are previewed a bit stronger than the 0.6 they are added at, so small tiles show them clearly. */
    const val INTENSITY = 0.8f

    /** Pixel-sized effects (blur) are scaled as if the tile were this wide, so they read at thumbnail size. */
    private const val REF_WIDTH = 360f

    private val TO_LINEAR = FloatArray(256) { Scopes.toLinear(it / 255f) }

    /** A built-in stand-in picture (sky, sun, hills, a warm subject) used when no clip frame is available. */
    fun sample(w: Int, h: Int): IntArray = IntArray(w * h) { i ->
        val x = (i % w + 0.5f) / w
        val y = (i / w + 0.5f) / h
        val sky = mix(rgb(0.27f, 0.52f, 0.86f), rgb(0.98f, 0.70f, 0.42f), y / 0.62f)
        val sunD = sqrt((x - 0.72f) * (x - 0.72f) + (y - 0.30f) * (y - 0.30f))
        val hill = 0.62f + 0.06f * sin(x * 9f) + 0.03f * sin(x * 23f + 1f)
        val face = ((x - 0.30f) / 0.13f).let { it * it } + ((y - 0.55f) / 0.18f).let { it * it }
        val c = when {
            face < 1f -> mix(rgb(0.93f, 0.71f, 0.56f), rgb(0.62f, 0.38f, 0.28f), face)
            y > hill -> mix(rgb(0.36f, 0.62f, 0.25f), rgb(0.10f, 0.25f, 0.12f), (y - hill) / (1f - hill))
            sunD < 0.10f -> rgb(1f, 0.95f, 0.75f)
            else -> sky
        }
        pack(c[0], c[1], c[2])
    }

    /** [argb] graded by [lut] mixed with the original by [intensity] (trilinear, like the GPU LUT). */
    fun look(argb: IntArray, lut: CubeLut, intensity: Float = 1f): IntArray {
        val k = intensity.coerceIn(0f, 1f)
        val n = lut.size - 1
        val out = FloatArray(3)
        return IntArray(argb.size) { i ->
            val p = argb[i]
            val r = (p shr 16 and 0xFF) / 255f
            val g = (p shr 8 and 0xFF) / 255f
            val b = (p and 0xFF) / 255f
            sampleLut(lut, r * n, g * n, b * n, out)
            (p and ALPHA) or (pack(r + (out[0] - r) * k, g + (out[1] - g) * k, b + (out[2] - b) * k) and RGB)
        }
    }

    /** [argb] (size [w] x [h]) with one effect applied at [intensity]. */
    fun effect(
        argb: IntArray, w: Int, h: Int, kind: EffectKind, intensity: Float = INTENSITY,
        fx: ClipEffect = ClipEffect(kind, intensity.coerceIn(0f, 1f)),
    ): IntArray {
        require(argb.size >= w * h && w > 0 && h > 0)
        val i = intensity.coerceIn(0f, 1f)
        val src = Linear(argb, w, h)
        val col = fx.rgb
        val sz = fx.sizeFactor.coerceAtLeast(0.1f)
        val time = FX_TIME * fx.speed
        val ang = Math.toRadians(fx.angle.toDouble()).toFloat()
        val dst = when (kind) {
            EffectKind.BLUR -> src.blur((1f + 14f * i) * sz * w / REF_WIDTH)
            EffectKind.SHAKE -> {
                // Two moments of the shake blended, so the tile reads as camera motion.
                val z = EffectMath.shakeZoom(i)
                val (dx1, dy1, r1) = EffectMath.shake(SHAKE_A_US, i)
                val (dx2, dy2, r2) = EffectMath.shake(SHAKE_B_US, i)
                src.transform(z, r1, dx1 * 2.5f, dy1 * 2.5f).blend(src.transform(z, r2, dx2 * 2.5f, dy2 * 2.5f), 0.5f)
            }
            EffectKind.ZOOM_PULSE -> {
                // The peak of the pulse over the resting frame: a zoom trail.
                val z = EffectMath.zoomPulse(0L, i)
                src.transform(1f + (z - 1f) * 2f, 0f, 0f, 0f).blend(src, 0.4f)
            }
            EffectKind.FLASH -> EffectMath.flash(0L, i).let { f -> src.matrix(floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, f * 0.6f * col[0], f * 0.6f * col[1], f * 0.6f * col[2], 1f)) }
            EffectKind.BLACK_WHITE -> src.matrix(ColorGrade.matrix(ColorAdjust(saturation = -i)))
            EffectKind.INVERT -> {
                val k = 1f - 2f * i
                src.matrix(floatArrayOf(k, 0f, 0f, 0f, 0f, k, 0f, 0f, 0f, 0f, k, 0f, i, i, i, 1f))
            }
            EffectKind.GLITCH -> src.glitch(i)
            EffectKind.RGB_SPLIT -> src.rgbSplit(0.004f + 0.02f * i, ang)
            EffectKind.GRAIN -> src.grain(i)
            EffectKind.PIXELATE -> src.pixelate((mix(160f, 14f, i) / sz).coerceIn(2f, w / 8f))
            EffectKind.MIRROR -> if (i < 0.01f) src else src.mirror()
            EffectKind.SHARPEN -> src.sharpen(i)
            EffectKind.FADE -> src.matrix(floatArrayOf(1f - 0.3f * i, 0f, 0f, 0f, 0f, 1f - 0.3f * i, 0f, 0f, 0f, 0f, 1f - 0.3f * i, 0f, 0.3f * i * col[0], 0.3f * i * col[1], 0.3f * i * col[2], 1f))
            EffectKind.BORDER -> src.border((0.01f + 0.05f * i) * sz, col)
            EffectKind.FLIP_H -> src.flip(horizontal = true)
            EffectKind.FLIP_V -> src.flip(horizontal = false)
            EffectKind.MOTION_BLUR -> src.streak(0.06f * i * sz, zoom = false, angle = ang)
            EffectKind.ZOOM_BLUR -> src.streak(0.12f * i, zoom = true)
            EffectKind.SKIN_SMOOTH -> src.skinSmooth(i)
            EffectKind.SOFT_GLOW -> src.softGlow(i, sz, col)
            EffectKind.RELIGHT_LEFT -> src.relight(i) { u, _ -> 1f - u }
            EffectKind.RELIGHT_RIGHT -> src.relight(i) { u, _ -> u }
            EffectKind.RELIGHT_TOP -> src.relight(i) { _, v -> v }
            EffectKind.RELIGHT_FILL -> src.fillLight(i)
            EffectKind.VIGNETTE -> src.pixel { u, v, c -> val k = 0.9f * i * smooth(0.25f, 0.8f, hypot(u - 0.5f, v - 0.5f) / sz); FloatArray(3) { mix(c[it], col[it], k) } }
            EffectKind.SEPIA -> src.pixel { _, _, c ->
                val s = floatArrayOf(0.393f * c[0] + 0.769f * c[1] + 0.189f * c[2], 0.349f * c[0] + 0.686f * c[1] + 0.168f * c[2], 0.272f * c[0] + 0.534f * c[1] + 0.131f * c[2])
                FloatArray(3) { mix(c[it], s[it], i) }
            }
            EffectKind.WARM -> src.pixel { _, _, c -> floatArrayOf(c[0] * (1f + 0.18f * i), c[1] * (1f + 0.04f * i), c[2] * (1f - 0.18f * i)) }
            EffectKind.COOL -> src.pixel { _, _, c -> floatArrayOf(c[0] * (1f - 0.18f * i), c[1] * (1f + 0.02f * i), c[2] * (1f + 0.18f * i)) }
            EffectKind.TEAL_ORANGE -> src.pixel { _, _, c ->
                val t = smooth(0f, 1f, 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2])
                floatArrayOf(c[0] + mix(-0.06f, 0.09f, t) * i, c[1] + mix(0.03f, 0.02f, t) * i, c[2] + mix(0.07f, -0.09f, t) * i)
            }
            EffectKind.POSTERIZE -> src.pixel { _, _, c -> val n = mix(16f, 3f, i); FloatArray(3) { floor(c[it] * n + 0.5f) / n } }
            EffectKind.SCANLINES -> src.pixel { _, v, c -> val k = 1f - 0.45f * i * (0.5f + 0.5f * sin(v * 180f * 6.2832f)); floatArrayOf(c[0] * k, c[1] * k, c[2] * k) }
            EffectKind.VHS -> src.warp(3) { u, v, ch ->
                val band = if (hash(floor(v * 40f), floor(time * 6f)) >= 0.97f) 1f else 0f
                val off = (sin(v * 60f + time * 8f) * 0.004f + band * 0.03f) * i
                (u + off + (1 - ch) * 0.02f * i) to v
            }
            EffectKind.WAVE -> src.warp(1) { u, v, _ -> (u + sin(v * 18f / sz + time * 3f) * 0.02f * i) to (v + sin(u * 14f / sz + time * 2.5f) * 0.014f * i) }
            EffectKind.FISHEYE -> src.warp(1) { u, v, _ ->
                val px = u - 0.5f
                val py = v - 0.5f
                val k = 1f - i * 0.6f * (1f - (px * px + py * py) * 4f)
                (0.5f + px * k) to (0.5f + py * k)
            }
            EffectKind.QUAD_MIRROR -> if (i < 0.01f) src else src.warp(1) { u, v, _ -> (if (u < 0.5f) u * 2f else (1f - u) * 2f) to (if (v < 0.5f) v * 2f else (1f - v) * 2f) }
            EffectKind.EDGES -> src.edges(i, col)
            EffectKind.CUSTOM -> src
            EffectKind.NIGHT_VISION -> src.pixel { u, v, c ->
                val l = (0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]) * 1.5f + 0.05f
                val vig = 1f - 0.5f * smooth(0.3f, 0.8f, hypot(u - 0.5f, v - 0.5f))
                FloatArray(3) { mix(c[it], col[it] * l.coerceIn(0f, 1f) * vig, i) }
            }
        }
        return dst.toArgb(argb)
    }

    /** Linear-light float RGB, origin top left. Shader UVs (origin bottom left) are flipped where they matter. */
    private class Linear(val w: Int, val h: Int, val px: FloatArray) {
        constructor(argb: IntArray, w: Int, h: Int) : this(w, h, FloatArray(w * h * 3).also { f ->
            for (j in 0 until w * h) {
                val p = argb[j]
                f[j * 3] = TO_LINEAR[p shr 16 and 0xFF]
                f[j * 3 + 1] = TO_LINEAR[p shr 8 and 0xFF]
                f[j * 3 + 2] = TO_LINEAR[p and 0xFF]
            }
        })

        fun toArgb(alphaFrom: IntArray) = IntArray(w * h) { j ->
            (alphaFrom[j] and ALPHA) or (pack(
                Scopes.toDisplay(px[j * 3].coerceIn(0f, 1f)),
                Scopes.toDisplay(px[j * 3 + 1].coerceIn(0f, 1f)),
                Scopes.toDisplay(px[j * 3 + 2].coerceIn(0f, 1f)),
            ) and RGB)
        }

        private fun map(f: (x: Int, y: Int, out: FloatArray, o: Int) -> Unit) =
            Linear(w, h, FloatArray(w * h * 3).also { out -> for (y in 0 until h) for (x in 0 until w) f(x, y, out, (y * w + x) * 3) })

        /** Clamp-to-edge nearest sample at UV (0..1, v up) into [out] at [o], channel [c] only or all when -1. */
        private fun tex(u: Float, v: Float, out: FloatArray, o: Int, c: Int = -1) {
            val x = (u.coerceIn(0f, 1f) * w).toInt().coerceAtMost(w - 1)
            val y = ((1f - v.coerceIn(0f, 1f)) * h).toInt().coerceAtMost(h - 1)
            val s = (y * w + x) * 3
            if (c >= 0) out[o + c] = px[s + c] else for (k in 0..2) out[o + k] = px[s + k]
        }

        private fun uv(x: Int, y: Int) = (x + 0.5f) / w to 1f - (y + 0.5f) / h

        fun matrix(m: FloatArray) = map { x, y, out, o ->
            val s = (y * w + x) * 3
            for (row in 0..2) {
                out[o + row] = m[row] * px[s] + m[4 + row] * px[s + 1] + m[8 + row] * px[s + 2] + m[12 + row]
            }
        }

        fun blend(other: Linear, k: Float) = Linear(w, h, FloatArray(px.size) { px[it] + (other.px[it] - px[it]) * k })

        /** Scale about the center, rotate (degrees, counterclockwise) and move (NDC), as the preview's matrix effect. */
        fun transform(scale: Float, degrees: Float, dx: Float, dy: Float): Linear {
            val a = Math.toRadians(degrees.toDouble())
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            val aspect = w.toFloat() / h
            return map { x, y, out, o ->
                // Output NDC back to input NDC: undo the move, the aspect-corrected rotation, then the scale.
                val (u, v) = uv(x, y)
                val nx = (u * 2f - 1f - dx) * aspect
                val ny = v * 2f - 1f - dy
                val ix = (c * nx + s * ny) / aspect / scale
                val iy = (-s * nx + c * ny) / scale
                tex(ix * 0.5f + 0.5f, iy * 0.5f + 0.5f, out, o)
            }
        }

        /** Three box blurs approximate a Gaussian of [sigma] pixels. */
        fun blur(sigma: Float): Linear {
            val r = (sigma * 0.85f).roundToInt().coerceAtLeast(1)
            var cur = this
            repeat(3) { cur = cur.box(r, horizontal = true).box(r, horizontal = false) }
            return cur
        }

        private fun box(r: Int, horizontal: Boolean) = map { x, y, out, o ->
            for (k in 0..2) {
                var sum = 0f
                for (d in -r..r) {
                    val sx = if (horizontal) (x + d).coerceIn(0, w - 1) else x
                    val sy = if (horizontal) y else (y + d).coerceIn(0, h - 1)
                    sum += px[(sy * w + sx) * 3 + k]
                }
                out[o + k] = sum / (2 * r + 1)
            }
        }

        fun glitch(i: Float) = map { x, y, out, o ->
            val (u, v) = uv(x, y)
            val burst = i // the strongest moment of a burst
            val row = floor(v * 24f)
            val hh = hash(row, GLITCH_SLOT)
            val shift = (hh - 0.5f) * 0.15f * burst * (if (hh >= 0.55f) 1f else 0f)
            val off = 0.015f * burst
            tex(u + shift + off, v, out, o, 0)
            tex(u + shift, v, out, o, 1)
            tex(u + shift - off, v, out, o, 2)
        }

        fun rgbSplit(off: Float, angle: Float = 0f) = map { x, y, out, o ->
            val (u, v) = uv(x, y)
            val du = cos(angle) * off
            val dv = sin(angle) * off * w / h
            tex(u + du, v + dv, out, o, 0)
            tex(u, v, out, o, 1)
            tex(u - du, v - dv, out, o, 2)
        }

        fun sharpen(i: Float) = map { x, y, out, o ->
            val s = (y * w + x) * 3
            for (k in 0..2) {
                val l = px[(y * w + (x - 1).coerceAtLeast(0)) * 3 + k]
                val r = px[(y * w + (x + 1).coerceAtMost(w - 1)) * 3 + k]
                val u = px[((y - 1).coerceAtLeast(0) * w + x) * 3 + k]
                val d = px[((y + 1).coerceAtMost(h - 1) * w + x) * 3 + k]
                out[o + k] = (px[s + k] + (px[s + k] - (l + r + u + d) * 0.25f) * i * 2.5f).coerceIn(0f, 1f)
            }
        }

        /** White frame [width] frame-heights wide, as the shader. */
        fun border(width: Float, col: FloatArray) = map { x, y, out, o ->
            val (u, v) = uv(x, y)
            val aspect = w.toFloat() / h
            val d = minOf(u * aspect, (1f - u) * aspect, v, 1f - v)
            val s = (y * w + x) * 3
            for (k in 0..2) out[o + k] = if (d < width) col[k] else px[s + k]
        }

        /** Averages 13 (sideways) or 12 (toward the centre, when [zoom]) taps over [reach] of the frame, as the shader. */
        fun streak(reach: Float, zoom: Boolean, angle: Float = 0f) = map { x, y, out, o ->
            val (u, v) = uv(x, y)
            val taps = if (zoom) 12 else 13
            val acc = FloatArray(3)
            for (k in 0 until taps) {
                if (zoom) tex(u + (0.5f - u) * reach * k / 11f, v + (0.5f - v) * reach * k / 11f, out, o)
                else tex(u + cos(angle) * (k - 6) / 6f * reach, v + sin(angle) * (k - 6) / 6f * reach * w / h, out, o)
                for (c in 0..2) acc[c] += out[o + c]
            }
            for (c in 0..2) out[o + c] = acc[c] / taps
        }

        private fun luma(s: Int) = 0.2126f * px[s] + 0.7152f * px[s + 1] + 0.0722f * px[s + 2]

        /** Skin-tone weight 0..1, as the shader (colour tested in display values, gamma 2.2). */
        private fun skin(s: Int): Float {
            val r = px[s].coerceAtLeast(0f).pow(1f / 2.2f)
            val g = px[s + 1].coerceAtLeast(0f).pow(1f / 2.2f)
            val b = px[s + 2].coerceAtLeast(0f).pow(1f / 2.2f)
            return smooth(0.02f, 0.08f, r - g) * smooth(0f, 0.04f, g - b) * (1f - smooth(0.25f, 0.4f, r - g)) * smooth(0.2f, 0.35f, r)
        }

        /** 16 taps in two rings, weighted by luma similarity so edges stay; only skin-toned pixels change. Tile radius is at least 1 px. */
        fun skinSmooth(i: Float) = map { x, y, out, o ->
            val s = (y * w + x) * 3
            val rad = (0.006f + 0.012f * i) * h
            val acc = floatArrayOf(px[s], px[s + 1], px[s + 2])
            var wsum = 1f
            for (k in 0 until 16) {
                val a = k * 0.7854f
                val rr = maxOf(1f, if (k < 8) rad else rad * 0.5f)
                val sx = (x + cos(a) * rr).roundToInt().coerceIn(0, w - 1)
                val sy = (y - sin(a) * rr).roundToInt().coerceIn(0, h - 1)
                val t = (sy * w + sx) * 3
                val dl = luma(t) - luma(s)
                val wt = kotlin.math.exp(-dl * dl * 100f)
                for (c in 0..2) acc[c] += px[t + c] * wt
                wsum += wt
            }
            val m = skin(s) * minOf(1f, i * 1.2f)
            for (c in 0..2) out[o + c] = px[s + c] + (acc[c] / wsum - px[s + c]) * m
        }

        fun softGlow(i: Float, size: Float = 1f, col: FloatArray = floatArrayOf(1f, 1f, 1f)) = map { x, y, out, o ->
            val s = (y * w + x) * 3
            val glow = FloatArray(3)
            for (k in 0 until 16) {
                val a = k * 0.7854f
                val rr = maxOf(1f, (if (k < 8) 0.03f else 0.015f) * size * h)
                val t = ((y - sin(a) * rr).roundToInt().coerceIn(0, h - 1) * w + (x + cos(a) * rr).roundToInt().coerceIn(0, w - 1)) * 3
                for (c in 0..2) glow[c] += px[t + c] / 16f
            }
            for (c in 0..2) out[o + c] = 1f - (1f - px[s + c]) * (1f - glow[c] * col[c] * 0.6f * i)
        }

        /** Directional light: gain rises along [axis] (0..1 over the frame), the far side dims a little, the lit side warms. */
        fun relight(i: Float, axis: (u: Float, v: Float) -> Float) = map { x, y, out, o ->
            val (u, v) = uv(x, y)
            val t = smooth(0f, 1f, axis(u, v))
            val gain = 1f + i * (t - 0.4f * (1f - t))
            val s = (y * w + x) * 3
            val warm = floatArrayOf(1f, 1f - 0.04f * t * i, 1f - 0.1f * t * i)
            for (c in 0..2) out[o + c] = (px[s + c] * gain * warm[c]).coerceIn(0f, 1f)
        }

        fun fillLight(i: Float) = map { x, y, out, o ->
            val s = (y * w + x) * 3
            val dark = 1f - luma(s)
            for (c in 0..2) out[o + c] = (px[s + c] * (1f + i * 1.2f * dark * dark)).coerceIn(0f, 1f)
        }

        /** Per-pixel colour function of the UV (v up) and the pixel's linear RGB. */
        fun pixel(f: (u: Float, v: Float, c: FloatArray) -> FloatArray) = map { x, y, out, o ->
            val (u, v) = uv(x, y)
            val s = (y * w + x) * 3
            val r = f(u, v, floatArrayOf(px[s], px[s + 1], px[s + 2]))
            for (k in 0..2) out[o + k] = r[k].coerceIn(0f, 1f)
        }

        /** Resamples at a moved UV; [channels] = 3 asks [f] per colour channel (0..2, for chromatic splits), else once. */
        fun warp(channels: Int, f: (u: Float, v: Float, channel: Int) -> Pair<Float, Float>) = map { x, y, out, o ->
            val (u, v) = uv(x, y)
            if (channels == 3) for (k in 0..2) f(u, v, k).let { (tu, tv) -> tex(tu, tv, out, o, k) }
            else f(u, v, 1).let { (tu, tv) -> tex(tu, tv, out, o) }
        }

        /** Sobel outline in cyan over the dimmed picture, as the shader. */
        fun edges(i: Float, glow: FloatArray) = map { x, y, out, o ->
            fun l(dx: Int, dy: Int) = luma((((y + dy).coerceIn(0, h - 1)) * w + (x + dx).coerceIn(0, w - 1)) * 3)
            val gx = (l(1, -1) + 2 * l(1, 0) + l(1, 1)) - (l(-1, -1) + 2 * l(-1, 0) + l(-1, 1))
            val gy = (l(-1, -1) + 2 * l(0, -1) + l(1, -1)) - (l(-1, 1) + 2 * l(0, 1) + l(1, 1))
            val e = (sqrt(gx * gx + gy * gy) * 3f).coerceIn(0f, 1f)
            val s = (y * w + x) * 3
            for (k in 0..2) out[o + k] = px[s + k] * (1f - 0.7f * i) + glow[k] * e * i
        }

        fun flip(horizontal: Boolean) = map { x, y, out, o ->
            val s = ((if (horizontal) y else h - 1 - y) * w + (if (horizontal) w - 1 - x else x)) * 3
            for (k in 0..2) out[o + k] = px[s + k]
        }

        fun grain(i: Float) = map { x, y, out, o ->
            val n = hash(x.toFloat(), (h - 1 - y).toFloat() + 3f)
            val s = (y * w + x) * 3
            for (k in 0..2) out[o + k] = (px[s + k] + (n - 0.5f) * 0.3f * i).coerceIn(0f, 1f)
        }

        fun pixelate(cells: Float) = map { x, y, out, o ->
            val (u, v) = uv(x, y)
            val gx = cells.coerceAtLeast(2f)
            val gy = gx * h / w
            tex((floor(u * gx) + 0.5f) / gx, (floor(v * gy) + 0.5f) / gy, out, o)
        }

        fun mirror() = map { x, y, out, o ->
            val (u, v) = uv(x, y)
            tex(if (u < 0.5f) u else 1f - u, v, out, o)
        }
    }

    private fun smooth(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** The shader's hash: fract(sin(dot(p, (12.9898, 78.233))) * 43758.5453). */
    private fun hash(x: Float, y: Float): Float {
        val s = sin(x * 12.9898 + y * 78.233) * 43758.5453
        return abs(s - floor(s)).toFloat()
    }

    private fun sampleLut(lut: CubeLut, r: Float, g: Float, b: Float, out: FloatArray) {
        val n = lut.size - 1
        val r0 = r.toInt().coerceIn(0, n - 1)
        val g0 = g.toInt().coerceIn(0, n - 1)
        val b0 = b.toInt().coerceIn(0, n - 1)
        val fr = r - r0
        val fg = g - g0
        val fb = b - b0
        out.fill(0f)
        for (corner in 0 until 8) {
            val dr = corner and 1
            val dg = corner shr 1 and 1
            val db = corner shr 2 and 1
            val wgt = (if (dr == 1) fr else 1 - fr) * (if (dg == 1) fg else 1 - fg) * (if (db == 1) fb else 1 - fb)
            if (wgt == 0f) continue
            val c = lut.at(r0 + dr, g0 + dg, b0 + db)
            for (k in 0..2) out[k] += c[k] * wgt
        }
    }

    private fun rgb(r: Float, g: Float, b: Float) = floatArrayOf(r, g, b)

    private fun mix(a: FloatArray, b: FloatArray, t: Float): FloatArray {
        val k = t.coerceIn(0f, 1f)
        return FloatArray(3) { a[it] + (b[it] - a[it]) * k }
    }

    private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

    private fun pack(r: Float, g: Float, b: Float): Int =
        ALPHA or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)

    private fun ch(v: Float) = (v.coerceIn(0f, 1f) * 255f).roundToInt()

    private const val ALPHA = 0xFF shl 24
    private const val RGB = 0xFFFFFF
    private const val SHAKE_A_US = 180_000L
    private const val SHAKE_B_US = 420_000L
    private const val GLITCH_SLOT = 3f

    /** The moment (seconds) animated effects are frozen at in a tile. */
    private const val FX_TIME = 0.5f
}
