package dev.itedit.core.project

import dev.itedit.core.timeline.ClipEffect
import dev.itedit.core.timeline.EffectKind
import dev.itedit.core.timeline.FxParam
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class FxPreviewTest {
    private val w = 48
    private val h = 36
    private val sample = FxPreview.sample(w, h)

    private fun r(p: Int) = p shr 16 and 0xFF
    private fun g(p: Int) = p shr 8 and 0xFF
    private fun b(p: Int) = p and 0xFF

    @Test fun sampleIsOpaqueAndColorful() {
        assertEquals(w * h, sample.size)
        assertTrue(sample.all { it ushr 24 == 0xFF })
        assertTrue(sample.toSet().size > 50)
    }

    @Test fun everyEffectChangesTheSampleAndKeepsItsSize() {
        for (kind in EffectKind.entries - setOf(EffectKind.CUSTOM, EffectKind.SKIN_SMOOTH, EffectKind.SOFT_GLOW, EffectKind.SHARPEN, EffectKind.MOTION_BLUR, EffectKind.ZOOM_BLUR)) {
            val out = FxPreview.effect(sample, w, h, kind)
            assertEquals(sample.size, out.size, kind.name)
            assertTrue(out.indices.count { out[it] != sample[it] } > sample.size / 20, "${kind.name} shows no change")
        }
    }

    @Test fun skinSmoothSoftensNoisySkinButNotNonSkin() {
        val sw = 16
        val skin = IntArray(sw * sw) { if ((it % sw + it / sw) % 2 == 0) 0xFFEAB594.toInt() else 0xFFD9A07F.toInt() }
        val out = FxPreview.effect(skin, sw, sw, EffectKind.SKIN_SMOOTH, 1f)
        fun spread(a: IntArray) = (a.maxOf { r(it) } - a.minOf { r(it) })
        assertTrue(spread(out) < spread(skin), "skin texture is evened out")
        val sky = IntArray(sw * sw) { if ((it % sw + it / sw) % 2 == 0) 0xFF4585DB.toInt() else 0xFF3070C0.toInt() }
        assertEquals(sky.toList(), FxPreview.effect(sky, sw, sw, EffectKind.SKIN_SMOOTH, 1f).toList())
    }

    @Test fun relightBrightensTheLitSideAndDimsTheFarSide() {
        val sw = 16
        val flat = IntArray(sw * sw) { 0xFF808080.toInt() }
        val out = FxPreview.effect(flat, sw, sw, EffectKind.RELIGHT_LEFT, 1f)
        assertTrue(g(out[0]) > 0x80 && g(out[sw - 1]) < 0x80)
        val fill = FxPreview.effect(IntArray(4) { 0xFF202020.toInt() }, 2, 2, EffectKind.RELIGHT_FILL, 1f)
        assertTrue(g(fill[0]) > 0x20)
    }

    @Test fun sharpenSteepensAnEdgeAndLeavesFlatAreasAlone() {
        val sw = 8
        val edge = IntArray(sw * sw) { if (it % sw < sw / 2) 0xFF404040.toInt() else 0xFFC0C0C0.toInt() }
        val out = FxPreview.effect(edge, sw, sw, EffectKind.SHARPEN, 1f)
        assertTrue(g(out[sw / 2 - 1]) < g(edge[sw / 2 - 1]), "dark side of the edge gets darker")
        assertTrue(g(out[sw / 2]) > g(edge[sw / 2]), "bright side gets brighter")
        assertEquals(g(edge[0]), g(out[0]))
    }

    @Test fun motionBlurSmearsAnEdgeSidewaysAndZoomBlurTowardTheCentre() {
        val sw = 16
        val edge = IntArray(sw * sw) { if (it % sw < sw / 2) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val m = FxPreview.effect(edge, sw, sw, EffectKind.MOTION_BLUR, 1f)
        assertTrue(g(m[sw / 2 - 1]) > 0 && g(m[sw / 2]) < 255, "edge softens")
        assertEquals(g(edge[0]), g(m[0]))
        val zw = 64
        val offCentre = IntArray(zw * zw) { if (it % zw < zw / 4) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val z = FxPreview.effect(offCentre, zw, zw, EffectKind.ZOOM_BLUR, 1f)
        assertTrue(g(z[(zw / 2) * zw + zw / 4 - 1]) > 0, "dark side of an off-centre edge is pulled toward the centre")
    }

    @Test fun zeroIntensityIsNearlyTheOriginal() {
        for (kind in listOf(EffectKind.BLACK_WHITE, EffectKind.INVERT, EffectKind.FLASH, EffectKind.GRAIN, EffectKind.MIRROR)) {
            val out = FxPreview.effect(sample, w, h, kind, 0f)
            for (i in out.indices) assertTrue(kotlin.math.abs(g(out[i]) - g(sample[i])) <= 1, kind.name)
        }
    }

    @Test fun blackWhiteIsGrey() {
        val out = FxPreview.effect(sample, w, h, EffectKind.BLACK_WHITE, 1f)
        assertTrue(out.all { kotlin.math.abs(r(it) - g(it)) <= 2 && kotlin.math.abs(g(it) - b(it)) <= 2 })
    }

    @Test fun mirrorIsSymmetric() {
        val out = FxPreview.effect(sample, w, h, EffectKind.MIRROR, 1f)
        for (y in 0 until h) for (x in 0 until w / 2) assertEquals(out[y * w + x], out[y * w + w - 1 - x])
    }

    @Test fun identityLutKeepsColorsAndFullLutApplies() {
        val n = 5
        val step = 1f / (n - 1)
        val identity = FloatArray(n * n * n * 3).also { d ->
            for (bi in 0 until n) for (gi in 0 until n) for (ri in 0 until n) {
                val o = ((bi * n + gi) * n + ri) * 3
                d[o] = ri * step; d[o + 1] = gi * step; d[o + 2] = bi * step
            }
        }
        val same = FxPreview.look(sample, CubeLut(null, n, identity))
        for (i in sample.indices) assertTrue(kotlin.math.abs(r(same[i]) - r(sample[i])) <= 1 && kotlin.math.abs(b(same[i]) - b(sample[i])) <= 1)

        // Swap red and blue.
        val swap = identity.copyOf().also { d -> for (o in d.indices step 3) { val t = d[o]; d[o] = d[o + 2]; d[o + 2] = t } }
        val lut = CubeLut(null, n, swap)
        val full = FxPreview.look(sample, lut)
        for (i in sample.indices) assertTrue(kotlin.math.abs(r(full[i]) - b(sample[i])) <= 1)
        val none = FxPreview.look(sample, lut, 0f)
        assertEquals(sample.toList(), none.toList())
        assertNotEquals(full.toList(), FxPreview.look(sample, lut, 0.5f).toList())
    }

    @Test fun adjustmentsChangeTheLook() {
        val red = ClipEffect(EffectKind.BORDER, 1f, color = 0xFFFF0000.toInt())
        val out = FxPreview.effect(sample, w, h, EffectKind.BORDER, 1f, red)
        assertEquals(0xFF, r(out[0])); assertEquals(0, g(out[0]))
        val thin = FxPreview.effect(sample, w, h, EffectKind.BORDER, 1f, ClipEffect(EffectKind.BORDER, 1f, size = 0.1f))
        val wide = FxPreview.effect(sample, w, h, EffectKind.BORDER, 1f, ClipEffect(EffectKind.BORDER, 1f, size = 0.9f))
        fun white(a: IntArray) = a.count { it == 0xFFFFFFFF.toInt() }
        assertTrue(white(wide) > white(thin))
        val flat = IntArray(w * h) { if (it % w < w / 2) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val sideways = FxPreview.effect(flat, w, h, EffectKind.MOTION_BLUR, 1f, ClipEffect(EffectKind.MOTION_BLUR, 1f, angle = 0f))
        val upright = FxPreview.effect(flat, w, h, EffectKind.MOTION_BLUR, 1f, ClipEffect(EffectKind.MOTION_BLUR, 1f, angle = 90f))
        assertNotEquals(sideways.toList(), upright.toList())
        assertTrue(EffectKind.entries.all { k -> k.params.all { it != FxParam.COLOR } || ClipEffect(k).rgb.size == 3 })
    }
}
