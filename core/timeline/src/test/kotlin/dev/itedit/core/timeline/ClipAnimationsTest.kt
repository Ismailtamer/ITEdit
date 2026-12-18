package dev.itedit.core.timeline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClipAnimationsTest {
    private val sec = US_PER_SECOND
    private val clip = Clip("a", "m", startUs = 0, sourceStartUs = 0, sourceEndUs = 4 * sec)

    @Test fun fadeInStartsClearAndEndsAtTheStaticValue() {
        val c = ClipAnimations.apply(clip, ClipAnim.FADE_IN)
        assertEquals(0f, c.props.opacity.at(0))
        assertEquals(1f, c.props.opacity.at(ClipAnimations.DEFAULT_US))
        assertEquals(1f, c.props.opacity.at(3 * sec))
    }

    @Test fun inAndOutShareAProp() {
        val c = ClipAnimations.apply(ClipAnimations.apply(clip, ClipAnim.FADE_IN), ClipAnim.FADE_OUT)
        assertEquals(0f, c.props.opacity.at(0))
        assertEquals(1f, c.props.opacity.at(2 * sec))
        assertEquals(0f, c.props.opacity.at(4 * sec))
    }

    @Test fun replacingAnInRemovesTheOldKeysButKeepsTheOut() {
        val c = ClipAnimations.apply(ClipAnimations.apply(ClipAnimations.apply(clip, ClipAnim.FADE_OUT), ClipAnim.ZOOM_IN), ClipAnim.SLIDE_IN_LEFT)
        assertEquals(0f, c.props.opacity.at(4 * sec))
        assertTrue(c.props.scale.keys.none { it.sourceUs < sec }, "zoom in is gone")
        assertEquals(-1.2f, c.props.x.at(0), 1e-5f)
    }

    @Test fun clearOnlyTouchesItsOwnWindow() {
        val both = ClipAnimations.apply(ClipAnimations.apply(clip, ClipAnim.FADE_IN), ClipAnim.FADE_OUT)
        val c = ClipAnimations.clear(both, AnimPhase.IN)
        assertEquals(1f, c.props.opacity.at(0))
        assertEquals(0f, c.props.opacity.at(4 * sec))
    }

    @Test fun shortClipUsesAtMostHalfEachSide() {
        val short = clip.copy(sourceEndUs = 600_000)
        val c = ClipAnimations.apply(ClipAnimations.apply(short, ClipAnim.FADE_IN), ClipAnim.FADE_OUT)
        assertTrue(c.props.opacity.keys.all { it.sourceUs in 0..600_000 })
        assertEquals(0f, c.props.opacity.at(0))
    }

    @Test fun pulseLoopsAcrossTheClipAndEndsAtRest() {
        val c = ClipAnimations.apply(clip, ClipAnim.PULSE)
        assertEquals(1f, c.props.scale.at(0))
        assertEquals(1.08f, c.props.scale.at(500_000), 1e-5f)
        assertEquals(1f, c.props.scale.at(4 * sec))
    }

    @Test fun slideInDownStartsBelowAndSlideOutUpEndsAbove() {
        val c = ClipAnimations.apply(ClipAnimations.apply(clip, ClipAnim.SLIDE_IN_DOWN), ClipAnim.SLIDE_OUT_UP)
        assertEquals(1.2f, c.props.y.at(0), 1e-5f)
        assertEquals(-1.2f, c.props.y.at(4 * sec), 1e-5f)
    }

    @Test fun editRefusesLockedTracks() {
        val t = Timeline(listOf(Track("v", TrackKind.VIDEO, listOf(clip), locked = true)))
        assertTrue(runCatching { Edits.setClipAnimation(t, "a", AnimPhase.IN, ClipAnim.FADE_IN) }.exceptionOrNull() is EditException)
    }
}
