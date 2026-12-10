package dev.itedit.core.project

import dev.itedit.core.timeline.ColorAdjust
import dev.itedit.core.timeline.ColorControl
import dev.itedit.core.timeline.HslBand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ToneTest {
    private val grey = floatArrayOf(0.5f, 0.5f, 0.5f)
    private val red = floatArrayOf(0.8f, 0.2f, 0.2f)
    private val blue = floatArrayOf(0.2f, 0.2f, 0.8f)
    private fun sat(c: FloatArray) = c.max() - c.min()

    @Test fun neutralHasNoLutAndCurveDefaultsClear() {
        assertNull(ColorGrade.toneLut(ColorAdjust()))
        val c = ColorAdjust().withCurve(1, 0.7f).withCurve(1, 0.5f)
        assertTrue(c.curve.isEmpty() && c.isIdentity)
        assertTrue(ColorAdjust().withHsl(HslBand.RED, 0f, 0f, 0f).hsl.isEmpty())
    }

    @Test fun exposureAndCurveBrighten() {
        assertTrue(ColorGrade.tone(ColorAdjust().with(ColorControl.EXPOSURE, 0.5f), grey)[0] > 0.6f)
        assertTrue(ColorGrade.tone(ColorAdjust().with(ColorControl.EXPOSURE, -0.5f), grey)[0] < 0.4f)
        val curved = ColorGrade.tone(ColorAdjust().withCurve(1, 0.65f), grey)
        assertEquals(0.65f, curved[0], 0.01f)
        assertEquals(0f, ColorGrade.tone(ColorAdjust().withCurve(1, 0.65f), floatArrayOf(0f, 0f, 0f))[0], 1e-4f)
    }

    @Test fun shadowsLiftDarksMoreThanBrights() {
        val c = ColorAdjust().with(ColorControl.SHADOWS, 1f)
        val dark = ColorGrade.tone(c, floatArrayOf(0.1f, 0.1f, 0.1f))[0] - 0.1f
        val bright = ColorGrade.tone(c, floatArrayOf(0.9f, 0.9f, 0.9f))[0] - 0.9f
        assertTrue(dark > bright && dark > 0.1f)
    }

    @Test fun hslTouchesOnlyItsBandAndVibranceSparesSaturated() {
        val c = ColorAdjust().withHsl(HslBand.RED, 0f, -1f, 0f)
        assertTrue(sat(ColorGrade.tone(c, red)) < 0.2f)
        assertEquals(sat(blue), sat(ColorGrade.tone(c, blue)), 0.01f)
        val v = ColorAdjust().with(ColorControl.VIBRANCE, 1f)
        val muted = floatArrayOf(0.55f, 0.5f, 0.45f)
        val gainMuted = sat(ColorGrade.tone(v, muted)) / sat(muted)
        val gainVivid = sat(ColorGrade.tone(v, red)) / sat(red)
        assertTrue(gainMuted > gainVivid)
    }

    @Test fun lutMatchesToneAtGridPoints() {
        val c = ColorAdjust().with(ColorControl.TINT, 0.5f)
        val lut = assertNotNull(ColorGrade.toneLut(c))
        val n = ColorGrade.TONE_LUT_SIZE - 1
        val expect = ColorGrade.tone(c, floatArrayOf(1f, 0.5f, 0f))
        val got = lut.at(n, n / 2, 0)
        for (k in 0 until 3) assertEquals(expect[k], got[k], 1e-5f)
    }
}
