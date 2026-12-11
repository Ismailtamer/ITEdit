package dev.itedit.core.project

import dev.itedit.core.timeline.ColorAdjust
import kotlin.math.hypot
import kotlin.math.sqrt

/** Pure color math for P2-04, shared by preview and export through `core:media`. */
object ColorGrade {
    private const val LUM_R = 0.2126
    private const val LUM_G = 0.7152
    private const val LUM_B = 0.0722

    /** Mid grey in linear light: the pivot for contrast (Media3 color effects run on linear RGB). */
    const val PIVOT = 0.18

    /**
     * Brightness, contrast, saturation and temperature as one 4x4 column-major matrix (android.opengl.Matrix
     * layout, as Media3 `RgbMatrix` expects). Applied in that order.
     */
    fun matrix(c: ColorAdjust): FloatArray {
        val b = c.brightness * 0.25
        val bright = arrayOf(
            doubleArrayOf(1.0, 0.0, 0.0, b),
            doubleArrayOf(0.0, 1.0, 0.0, b),
            doubleArrayOf(0.0, 0.0, 1.0, b),
            doubleArrayOf(0.0, 0.0, 0.0, 1.0),
        )
        val k = 1.0 + c.contrast
        val off = PIVOT * (1 - k)
        val contrast = arrayOf(
            doubleArrayOf(k, 0.0, 0.0, off),
            doubleArrayOf(0.0, k, 0.0, off),
            doubleArrayOf(0.0, 0.0, k, off),
            doubleArrayOf(0.0, 0.0, 0.0, 1.0),
        )
        val s = 1.0 + c.saturation
        val lum = doubleArrayOf(LUM_R, LUM_G, LUM_B)
        val sat = Array(4) { row ->
            DoubleArray(4) { col ->
                when {
                    row == 3 || col == 3 -> if (row == col) 1.0 else 0.0
                    else -> lum[col] * (1 - s) + if (row == col) s else 0.0
                }
            }
        }
        val t = c.temperature * 0.12
        val temp = arrayOf(
            doubleArrayOf(1 + t, 0.0, 0.0, 0.0),
            doubleArrayOf(0.0, 1.0, 0.0, 0.0),
            doubleArrayOf(0.0, 0.0, 1 - t, 0.0),
            doubleArrayOf(0.0, 0.0, 0.0, 1.0),
        )
        val m = mul(temp, mul(sat, mul(contrast, bright)))
        return FloatArray(16) { i -> m[i % 4][i / 4].toFloat() }
    }

    const val TONE_LUT_SIZE = 33

    /**
     * Exposure, whites/blacks, highlights/shadows, tint, vibrance, 8-band HSL and the tone curve (N-28) as one
     * [TONE_LUT_SIZE]^3 LUT, or null when none is set. Exposure works in linear light; the rest in display gamma.
     */
    fun toneLut(c: ColorAdjust): CubeLut? {
        if (!c.hasTone) return null
        val n = TONE_LUT_SIZE
        val data = FloatArray(n * n * n * 3)
        var i = 0
        for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
            val out = tone(c, floatArrayOf(r / (n - 1f), g / (n - 1f), b / (n - 1f)))
            data[i++] = out[0]; data[i++] = out[1]; data[i++] = out[2]
        }
        return CubeLut("tone", n, data)
    }

    /** One RGB (0..1) through the N-28 tone controls. */
    fun tone(c: ColorAdjust, rgb: FloatArray): FloatArray {
        var r = rgb[0].toDouble(); var g = rgb[1].toDouble(); var b = rgb[2].toDouble()
        if (c.exposure != 0f) {
            val k = Math.pow(2.0, 2.0 * c.exposure)
            r = enc(dec(r) * k); g = enc(dec(g) * k); b = enc(dec(b) * k)
        }
        if (c.whites != 0f || c.blacks != 0f) {
            val bp = -0.12 * c.blacks
            val wp = 1.0 - 0.15 * c.whites
            fun lv(x: Double) = (x - bp) / (wp - bp)
            r = lv(r); g = lv(g); b = lv(b)
        }
        if (c.highlights != 0f || c.shadows != 0f) {
            val l = lum(r, g, b).coerceIn(0.0, 1.0)
            val delta = 0.35 * c.shadows * (1 - l) * (1 - l) + 0.35 * c.highlights * l * l
            r += delta; g += delta; b += delta
        }
        if (c.tint != 0f) {
            g -= 0.08 * c.tint; r += 0.04 * c.tint; b += 0.04 * c.tint
        }
        if (c.vibrance != 0f) {
            val sat = maxOf(r, g, b) - minOf(r, g, b)
            val k = 1 + c.vibrance * (1 - sat.coerceIn(0.0, 1.0))
            val l = lum(r, g, b)
            r = l + (r - l) * k; g = l + (g - l) * k; b = l + (b - l) * k
        }
        if (c.hsl.any { it != 0f }) {
            val hsv = hsv(r.coerceIn(0.0, 1.0), g.coerceIn(0.0, 1.0), b.coerceIn(0.0, 1.0))
            var dh = 0.0; var ds = 0.0; var dl = 0.0
            for (band in dev.itedit.core.timeline.HslBand.entries) {
                val (h, s, lum) = c.hslOf(band)
                if (h == 0f && s == 0f && lum == 0f) continue
                val w = bandWeight(hsv[0], band.hue.toDouble()) * hsv[1].coerceIn(0.0, 1.0).let { Math.sqrt(it) }
                dh += w * h * 30; ds += w * s; dl += w * lum
            }
            val h = ((hsv[0] + dh) % 360 + 360) % 360
            val sat = (hsv[1] * (1 + ds)).coerceIn(0.0, 1.0)
            val v = (hsv[2] * (1 + 0.5 * dl)).coerceIn(0.0, 1.0)
            val back = rgbOf(h, sat, v)
            r = back[0]; g = back[1]; b = back[2]
        }
        if (c.curve.isNotEmpty()) {
            val ys = doubleArrayOf(0.0, c.curvePoint(0).toDouble(), c.curvePoint(1).toDouble(), c.curvePoint(2).toDouble(), 1.0)
            r = curve(ys, r); g = curve(ys, g); b = curve(ys, b)
        }
        return floatArrayOf(r.coerceIn(0.0, 1.0).toFloat(), g.coerceIn(0.0, 1.0).toFloat(), b.coerceIn(0.0, 1.0).toFloat())
    }

    private fun dec(x: Double) = Math.pow(x.coerceAtLeast(0.0), 2.2)
    private fun enc(x: Double) = Math.pow(x.coerceAtLeast(0.0), 1 / 2.2)
    private fun lum(r: Double, g: Double, b: Double) = LUM_R * r + LUM_G * g + LUM_B * b

    /** Triangular weight: 1 at the band's hue, 0 at 45 degrees away. */
    private fun bandWeight(hue: Double, centre: Double): Double {
        val d = Math.abs(((hue - centre) % 360 + 540) % 360 - 180)
        return (1 - d / 45).coerceAtLeast(0.0)
    }

    /** Monotone-ish Catmull-Rom through 5 evenly spaced points at x = 0, .25, .5, .75, 1. */
    private fun curve(ys: DoubleArray, x: Double): Double {
        val t = x.coerceIn(0.0, 1.0) * 4
        val i = minOf(t.toInt(), 3)
        val f = t - i
        val p0 = ys[maxOf(i - 1, 0)]; val p1 = ys[i]; val p2 = ys[i + 1]; val p3 = ys[minOf(i + 2, 4)]
        val v = 0.5 * (2 * p1 + (-p0 + p2) * f + (2 * p0 - 5 * p1 + 4 * p2 - p3) * f * f + (-p0 + 3 * p1 - 3 * p2 + p3) * f * f * f)
        return v.coerceIn(minOf(p1, p2), maxOf(p1, p2))
    }

    private fun hsv(r: Double, g: Double, b: Double): DoubleArray {
        val max = maxOf(r, g, b); val min = minOf(r, g, b); val d = max - min
        val h = when {
            d == 0.0 -> 0.0
            max == r -> 60 * (((g - b) / d) % 6)
            max == g -> 60 * ((b - r) / d + 2)
            else -> 60 * ((r - g) / d + 4)
        }
        return doubleArrayOf((h + 360) % 360, if (max == 0.0) 0.0 else d / max, max)
    }

    private fun rgbOf(h: Double, s: Double, v: Double): DoubleArray {
        val c = v * s; val x = c * (1 - Math.abs((h / 60) % 2 - 1)); val m = v - c
        val (r, g, b) = when ((h / 60).toInt()) {
            0 -> Triple(c, x, 0.0); 1 -> Triple(x, c, 0.0); 2 -> Triple(0.0, c, x)
            3 -> Triple(0.0, x, c); 4 -> Triple(x, 0.0, c); else -> Triple(c, 0.0, x)
        }
        return doubleArrayOf(r + m, g + m, b + m)
    }

    /** Applies a column-major [matrix] to an RGB triple (for tests and the color preview swatch). */
    fun apply(matrix: FloatArray, rgb: FloatArray): FloatArray =
        FloatArray(3) { row -> (0 until 3).sumOf { col -> (matrix[col * 4 + row] * rgb[col]).toDouble() }.toFloat() + matrix[12 + row] }

    /**
     * Vignette darkness (0..1 alpha of black) at normalized position [nx], [ny] in -1..1. Clear in the middle,
     * strongest in the corners.
     */
    fun vignetteAlpha(nx: Float, ny: Float, strength: Float): Float {
        val r = (hypot(nx, ny) / sqrt(2f)).coerceIn(0f, 1f)
        val x = ((r - 0.3f) / 0.7f).coerceIn(0f, 1f)
        return strength.coerceIn(0f, 1f) * 0.9f * x * x * (3 - 2 * x)
    }

    private fun mul(a: Array<DoubleArray>, b: Array<DoubleArray>) =
        Array(4) { r -> DoubleArray(4) { c -> (0 until 4).sumOf { a[r][it] * b[it][c] } } }
}
