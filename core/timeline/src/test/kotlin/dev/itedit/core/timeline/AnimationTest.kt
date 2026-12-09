package dev.itedit.core.timeline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AnimationTest {
    private val sec = US_PER_SECOND

    @Test fun easingCurvesHitEndpointsAndShape() {
        for (e in Easing.entries.filter { it != Easing.HOLD }) {
            assertEquals(0f, e.apply(0f), 1e-4f)
            assertEquals(1f, e.apply(1f), 1e-4f)
        }
        assertEquals(0.5f, Easing.EASE_IN_OUT.apply(0.5f), 1e-3f)
        assertTrue(Easing.EASE_IN.apply(0.25f) < 0.25f)
        assertTrue(Easing.EASE_OUT.apply(0.25f) > 0.25f)
        assertEquals(0f, Easing.HOLD.apply(0.9f))
    }

    @Test fun interpolatesBetweenKeyframesAndClampsOutside() {
        val a = Animated(0f, listOf(Keyframe(sec, 0f, Easing.LINEAR), Keyframe(3 * sec, 10f)))
        assertEquals(0f, a.at(0))
        assertEquals(5f, a.at(2 * sec), 1e-4f)
        assertEquals(10f, a.at(9 * sec))
    }

    @Test fun setUpdatesBaseOrKeyframe() {
        assertEquals(Animated(2f), Animated(1f).set(5, 2f, 10))
        val keyed = Animated(1f).toggleKeyframe(0, 10).set(sec, 3f, 10)
        assertEquals(listOf(0L to 1f, sec to 3f), keyed.keys.map { it.sourceUs to it.value })
        val updated = keyed.set(sec + 5, 4f, 10)
        assertEquals(4f, updated.keys.last().value)
        assertEquals(Animated(4f), updated.toggleKeyframe(0, 10).toggleKeyframe(sec, 10))
    }

    @Test fun keyframesLiveInSourceTimeSoSplitKeepsThem() {
        val t0 = Timeline(
            tracks = listOf(Track("v1", TrackKind.VIDEO, listOf(Clip("a", "m", 2 * sec, 10 * sec, 14 * sec)))),
            frameRate = FrameRate.FPS_30,
        )
        // Playhead at 3 s on the timeline is source 11 s.
        var t = Edits.toggleKeyframe(t0, "a", Prop.SCALE, 3 * sec)
        t = Edits.setProp(t, "a", Prop.SCALE, 5 * sec, 2f)
        assertEquals(listOf(11 * sec, 13 * sec), t.tracks[0].clips[0].props.scale.keys.map { it.sourceUs })
        val split = Edits.split(t, "a", 4 * sec, "b")
        val right = split.tracks[0].clips.single { it.id == "b" }
        assertEquals(1.5f, right.props.scale.at(right.sourceAt(4 * sec)), 0.2f)
        assertEquals(2f, right.props.scale.at(right.sourceAt(5 * sec)), 1e-4f)
    }

    @Test fun valuesAreClampedAndLocksRespected() {
        val t = Timeline(tracks = listOf(Track("v1", TrackKind.VIDEO, listOf(Clip("a", "m", 0, 0, sec)), locked = true)))
        assertFailsWith<EditException> { Edits.setProp(t, "a", Prop.OPACITY, 0, 0.5f) }
        val open = Edits.setTrackLocked(t, "v1", false)
        assertEquals(1f, Edits.setProp(open, "a", Prop.OPACITY, 0, 7f).tracks[0].clips[0].props.opacity.value)
    }
}
