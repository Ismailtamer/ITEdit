package dev.itedit.core.project

import dev.itedit.core.timeline.ColorAdjust
import dev.itedit.core.timeline.ColorControl
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ColorTest {
    private fun identityCube(n: Int): String = buildString {
        append("# test\nTITLE \"Id\"\nLUT_3D_SIZE $n\nDOMAIN_MIN 0 0 0\nDOMAIN_MAX 1 1 1\n")
        for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) {
            append("${r / (n - 1f)} ${g / (n - 1f)} ${b / (n - 1f)}\n")
        }
    }

    @Test fun parsesCubeWithRedFastest() {
        val lut = CubeLut.parse(identityCube(3))
        assertEquals("Id", lut.title)
        assertEquals(3, lut.size)
        assertContentEquals(floatArrayOf(1f, 0f, 0.5f), lut.at(2, 0, 1))
        val argb = lut.toArgbCube()
        assertEquals(0xFFFF0080.toInt(), argb[2][0][1])
    }

    @Test fun intensityMixesWithIdentity() {
        val n = 2
        val invert = buildString {
            append("LUT_3D_SIZE $n\n")
            for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) append("${1 - r} ${1 - g} ${1 - b}\n")
        }
        val lut = CubeLut.parse(invert)
        assertEquals(0xFF000000.toInt(), lut.toArgbCube(0f)[0][0][0])
        assertEquals(0xFFFFFFFF.toInt(), lut.toArgbCube(1f)[0][0][0])
        assertEquals(0xFF808080.toInt(), lut.toArgbCube(0.5f)[0][0][0])
    }

    @Test fun rejectsBadCubes() {
        assertFailsWith<IllegalArgumentException> { CubeLut.parse("0 0 0\n") }
        assertFailsWith<IllegalArgumentException> { CubeLut.parse("LUT_1D_SIZE 4\n") }
        assertFailsWith<IllegalArgumentException> { CubeLut.parse("LUT_3D_SIZE 2\n0 0 0\n") }
        assertFailsWith<IllegalArgumentException> { CubeLut.parse("LUT_3D_SIZE 2\nDOMAIN_MAX 2 2 2\n") }
        assertFailsWith<IllegalArgumentException> { CubeLut.parse("LUT_3D_SIZE 2\n0 x 0\n") }
    }

    @Test fun bundledLooksParse() {
        val dir = File("../media/src/main/assets/luts")
        val files = dir.listFiles { f -> f.extension == "cube" }.orEmpty()
        assertTrue(files.size >= 5, "bundled LUTs missing in ${dir.absolutePath}")
        for (f in files) assertEquals(17, CubeLut.parse(f.readText()).size)
    }

    @Test fun neutralGradeIsIdentityMatrix() {
        val m = ColorGrade.matrix(ColorAdjust())
        val id = FloatArray(16) { if (it % 5 == 0) 1f else 0f }
        for (i in 0 until 16) assertEquals(id[i], m[i], 1e-6f)
    }

    @Test fun adjustmentsMoveColorsTheRightWay() {
        val grey = floatArrayOf(0.4f, 0.4f, 0.4f)
        fun out(c: ColorAdjust, rgb: FloatArray = grey) = ColorGrade.apply(ColorGrade.matrix(c), rgb)
        assertTrue(out(ColorAdjust().with(ColorControl.BRIGHTNESS, 0.5f))[0] > 0.4f)
        assertTrue(out(ColorAdjust(contrast = 0.5f))[0] > 0.4f) // above the pivot gets brighter
        assertEquals(ColorGrade.PIVOT.toFloat(), out(ColorAdjust(contrast = 0.8f), FloatArray(3) { 0.18f })[1], 1e-5f)
        val mono = out(ColorAdjust(saturation = -1f), floatArrayOf(1f, 0f, 0f))
        assertEquals(mono[0], mono[1], 1e-5f)
        assertEquals(mono[1], mono[2], 1e-5f)
        val warm = out(ColorAdjust(temperature = 1f))
        assertTrue(warm[0] > warm[2])
    }

    @Test fun vignetteIsClearInCenterAndDarkInCorners() {
        assertEquals(0f, ColorGrade.vignetteAlpha(0f, 0f, 1f))
        assertEquals(0.9f, ColorGrade.vignetteAlpha(1f, 1f, 1f), 1e-5f)
        assertEquals(0f, ColorGrade.vignetteAlpha(1f, 1f, 0f))
    }
}
