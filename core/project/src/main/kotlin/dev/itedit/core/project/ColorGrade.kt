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
