package dev.itedit.core.project

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Color scopes (P2-21) from one frame: RGB + luma histogram, luma waveform (level per column) and a
 * Cb/Cr vectorscope. Pure math on ARGB pixels; the UI draws the counts. Rec. 709 luma on display values.
 */
object Scopes {

    class Result(
        /** 4 x 256 bins: red, green, blue, luma. */
        val histogram: Array<IntArray>,
        val columns: Int,
        val levels: Int,
        /** columns x levels counts, row-major by column: index = column * levels + level (0 = black). */
        val waveform: IntArray,
        val vectorSize: Int,
        /** vectorSize x vectorSize counts; index = y * size + x, centre = neutral, +y = more red (Cr). */
        val vectorscope: IntArray,
    )

    /**
     * @param grade optional 4x4 column-major [ColorGrade.matrix], applied in linear light like the preview, so
     *   the scopes show the graded picture (LUTs and effects are not included).
     */
    fun analyze(
        argb: IntArray,
        width: Int,
        height: Int,
        grade: FloatArray? = null,
        columns: Int = 128,
        levels: Int = 100,
        vectorSize: Int = 128,
    ): Result {
        require(argb.size >= width * height && width > 0 && height > 0)
        val hist = Array(4) { IntArray(256) }
        val wave = IntArray(columns * levels)
        val vec = IntArray(vectorSize * vectorSize)
        val rgb = FloatArray(3)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val p = argb[y * width + x]
                rgb[0] = ((p shr 16) and 0xFF) / 255f
                rgb[1] = ((p shr 8) and 0xFF) / 255f
                rgb[2] = (p and 0xFF) / 255f
                if (grade != null) {
                    val lin = FloatArray(3) { toLinear(rgb[it]) }
                    val out = ColorGrade.apply(grade, lin)
                    for (i in 0..2) rgb[i] = toDisplay(out[i].coerceIn(0f, 1f))
                }
                val luma = 0.2126f * rgb[0] + 0.7152f * rgb[1] + 0.0722f * rgb[2]
                for (i in 0..2) hist[i][(rgb[i] * 255).roundToInt().coerceIn(0, 255)]++
                hist[3][(luma * 255).roundToInt().coerceIn(0, 255)]++
                val col = (x * columns / width).coerceIn(0, columns - 1)
                val lvl = (luma * (levels - 1)).roundToInt().coerceIn(0, levels - 1)
                wave[col * levels + lvl]++
                // Cb, Cr in -0.5..0.5 mapped onto the square.
                val cb = (rgb[2] - luma) / 1.8556f
                val cr = (rgb[0] - luma) / 1.5748f
                val vx = ((cb + 0.5f) * (vectorSize - 1)).roundToInt().coerceIn(0, vectorSize - 1)
                val vy = ((0.5f - cr) * (vectorSize - 1)).roundToInt().coerceIn(0, vectorSize - 1)
                vec[vy * vectorSize + vx]++
            }
        }
        return Result(hist, columns, levels, wave, vectorSize, vec)
    }

    /** sRGB transfer, display value to linear light. */
    fun toLinear(v: Float): Float = if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)

    /** Linear light to sRGB display value. */
    fun toDisplay(v: Float): Float = if (v <= 0.0031308f) v * 12.92f else 1.055f * v.pow(1f / 2.4f) - 0.055f
}
