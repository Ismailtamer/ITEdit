package dev.itedit.core.timeline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UniversalKeysTest {
    private val sec = US_PER_SECOND
    private fun timeline(clip: Clip = Clip("a", "m", 0, 0, 10 * sec)) =
        Timeline(tracks = listOf(Track("v1", TrackKind.VIDEO, listOf(clip))), frameRate = FrameRate.FPS_30)
    private fun Timeline.a() = tracks[0].clips[0]

    @Test fun colorPropsKeyframeAndFallBackToStatic() {
        var t = Edits.setProp(timeline(), "a", Prop.BRIGHTNESS, 0, 0.2f)
        assertEquals(0.2f, t.a().color.brightness)
        assertTrue(t.a().props.more.isEmpty())
        t = Edits.toggleKeyframe(t, "a", Prop.BRIGHTNESS, 0)
        t = Edits.setProp(t, "a", Prop.BRIGHTNESS, 2 * sec, 0.8f)
        val c = t.a()
        assertEquals(0.8f, c.props.colorAt(c.color, 2 * sec).brightness, 1e-4f)
        assertEquals(0.5f, c.props.colorAt(c.color, sec).brightness, 0.01f)
        assertTrue(c.props.colorAnimated)
        // Removing both keyframes writes the remaining value back to the static grade.
        t = Edits.toggleKeyframe(Edits.toggleKeyframe(t, "a", Prop.BRIGHTNESS, 0), "a", Prop.BRIGHTNESS, 2 * sec)
        assertTrue(t.a().props.more.isEmpty())
        assertEquals(0.8f, t.a().color.brightness, 1e-4f)
    }

    @Test fun maskPropsNeedAMaskAndClampOnEvaluation() {
        assertFailsWith<EditException> { Edits.toggleKeyframe(timeline(), "a", Prop.MASK_X, 0) }
        var t = Edits.setMask(timeline(), "a", Mask(MaskShape.CIRCLE))
        t = Edits.toggleKeyframe(t, "a", Prop.MASK_WIDTH, 0)
        t = Edits.setProp(t, "a", Prop.MASK_WIDTH, sec, 1.2f)
        t = Edits.setEasing(t, "a", Prop.MASK_WIDTH, 0, Easing.OVERSHOOT)
        val c = t.a()
        // Overshoot goes past 1.2 mid-way but the mask stays valid.
        val mid = (1..9).map { c.props.maskAt(c.mask!!, it * sec / 10).width }
        assertTrue(mid.max() > 1.2f)
        assertTrue(mid.all { it >= Prop.MASK_WIDTH.min })
        assertTrue(c.props.maskAnimated)
        assertTrue(sec in c.props.keyframeTimes)
        // Removing the mask removes its keyframes.
        assertTrue(Edits.setMask(t, "a", null).a().props.more.isEmpty())
    }

    @Test fun customCurveOverridesPresetUntilEasingIsPicked() {
        var t = Edits.toggleKeyframe(timeline(), "a", Prop.SCALE, 0)
        t = Edits.setProp(t, "a", Prop.SCALE, sec, 2f)
        t = Edits.setCurve(t, "a", Prop.SCALE, 0, Bezier(0f, 1f, 0f, 1f))
        // Steep start: most of the change done by 10%.
        assertTrue(t.a().props.scale.at(sec / 10) > 1.6f)
        t = Edits.setEasing(t, "a", Prop.SCALE, 0, Easing.LINEAR)
        assertNull(t.a().props.scale.keys[0].curve)
        assertEquals(1.1f, t.a().props.scale.at(sec / 10), 1e-3f)
    }

    @Test fun bezierRejectsHandlesOutsideTime() {
        assertFailsWith<IllegalArgumentException> { Bezier(1.5f, 0f, 0.5f, 1f) }
        assertEquals(0.5f, Bezier.of(Easing.LINEAR).apply(0.5f), 1e-3f)
    }
}
