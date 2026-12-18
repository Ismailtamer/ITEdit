package dev.itedit.core.project

import dev.itedit.core.timeline.BlendMode
import dev.itedit.core.timeline.EditException
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Timeline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class BlendTest {
    private fun assertRgb(expected: FloatArray, actual: FloatArray) {
        for (i in 0..2) assertEquals(expected[i], actual[i], 1e-4f, "channel $i")
    }

    @Test fun screenIsExactForGreyLayersAndOverBlack() {
        val bg = floatArrayOf(0.2f, 0.5f, 0.9f)
        val px = BlendMath.layerPixel(BlendMode.SCREEN, 0.4f, 0.4f, 0.4f, 1f)
        assertRgb(FloatArray(3) { 1 - (1 - bg[it]) * 0.6f }, BlendMath.over(px, bg))
        val fire = BlendMath.layerPixel(BlendMode.SCREEN, 1f, 0.5f, 0.1f, 1f)
        assertRgb(floatArrayOf(1f, 0.5f, 0.1f), BlendMath.over(fire, floatArrayOf(0f, 0f, 0f)))
        assertEquals(0f, BlendMath.layerPixel(BlendMode.SCREEN, 0f, 0f, 0f, 1f)[3], "black disappears")
    }

    @Test fun multiplyIsExactForGreyLayersAndOverWhite() {
        val bg = floatArrayOf(0.2f, 0.5f, 0.9f)
        val px = BlendMath.layerPixel(BlendMode.MULTIPLY, 0.5f, 0.5f, 0.5f, 1f)
        assertRgb(FloatArray(3) { bg[it] * 0.5f }, BlendMath.over(px, bg))
        val ink = BlendMath.layerPixel(BlendMode.MULTIPLY, 0.1f, 0.3f, 0.8f, 1f)
        assertRgb(floatArrayOf(0.1f, 0.3f, 0.8f), BlendMath.over(ink, floatArrayOf(1f, 1f, 1f)))
        assertEquals(0f, BlendMath.layerPixel(BlendMode.MULTIPLY, 1f, 1f, 1f, 1f)[3], "white disappears")
    }

    @Test fun hardLightIsExactForGreyLayers() {
        val bg = floatArrayOf(0.2f, 0.5f, 0.9f)
        val dark = BlendMath.layerPixel(BlendMode.HARD_LIGHT, 0.25f, 0.25f, 0.25f, 1f)
        assertRgb(FloatArray(3) { bg[it] * 0.5f }, BlendMath.over(dark, bg))
        val light = BlendMath.layerPixel(BlendMode.HARD_LIGHT, 0.75f, 0.75f, 0.75f, 1f)
        assertRgb(FloatArray(3) { 1 - (1 - bg[it]) * 0.5f }, BlendMath.over(light, bg))
        assertEquals(0f, BlendMath.layerPixel(BlendMode.HARD_LIGHT, 0.5f, 0.5f, 0.5f, 1f)[3], "mid grey is neutral")
    }

    @Test fun softerContrastModesStayCloserToNeutral() {
        val hard = BlendMath.layerPixel(BlendMode.HARD_LIGHT, 0.1f, 0.1f, 0.1f, 1f)[3]
        val overlay = BlendMath.layerPixel(BlendMode.OVERLAY, 0.1f, 0.1f, 0.1f, 1f)[3]
        val soft = BlendMath.layerPixel(BlendMode.SOFT_LIGHT, 0.1f, 0.1f, 0.1f, 1f)[3]
        assert(hard > overlay && overlay > soft && soft > 0f)
    }

    @Test fun aliasModesShareTheirBase() {
        for (m in listOf(BlendMode.ADD, BlendMode.LIGHTEN)) {
            assertEquals(BlendMath.layerPixel(BlendMode.SCREEN, 0.9f, 0.4f, 0.1f, 1f).toList(), BlendMath.layerPixel(m, 0.9f, 0.4f, 0.1f, 1f).toList())
        }
        assertEquals(BlendMath.layerPixel(BlendMode.MULTIPLY, 0.9f, 0.4f, 0.1f, 1f).toList(), BlendMath.layerPixel(BlendMode.DARKEN, 0.9f, 0.4f, 0.1f, 1f).toList())
    }

    @Test fun normalAndLayerAlphaPassThrough() {
        assertEquals(listOf(0.1f, 0.2f, 0.3f, 0.4f), BlendMath.layerPixel(BlendMode.NORMAL, 0.1f, 0.2f, 0.3f, 0.4f).toList())
        assertEquals(0.5f, BlendMath.layerPixel(BlendMode.SCREEN, 1f, 1f, 1f, 0.5f)[3], 1e-6f)
    }

    @Test fun onlyOverlayClipsTakeABlendMode() {
        val d = ImportPlanner.place(
            ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty()),
            listOf(MediaRef("a", MediaKind.VIDEO, "a.mp4", "content://a", durationUs = 1_000_000)),
            0,
        ) { "c1" }.document
        assertFailsWith<EditException> { Edits.setBlend(d.timeline, "c1", BlendMode.SCREEN) }
        val withLayer = ImportPlanner.placeOverlay(
            d, listOf(MediaRef("b", MediaKind.VIDEO, "b.mp4", "content://b", durationUs = 500_000)), 0,
        ) { "c2" }.document
        val t = Edits.setBlend(withLayer.timeline, "c2", BlendMode.SCREEN)
        val layer = RenderPlan.from(withLayer.copy(timeline = t)).overlays.single()
            .filterIsInstance<RenderPlan.Segment.Item>().single()
        assertEquals(BlendMode.SCREEN, layer.blend)
    }
}
