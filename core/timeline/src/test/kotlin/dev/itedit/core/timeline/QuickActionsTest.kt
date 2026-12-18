package dev.itedit.core.timeline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuickActionsTest {
    private val sec = US_PER_SECOND
    private fun timeline(ripple: Boolean = true) = Timeline(
        tracks = listOf(
            Track("v1", TrackKind.VIDEO, listOf(Clip("a", "m", 0, 0, 4 * sec), Clip("b", "m", 4 * sec, 0, 4 * sec))),
            Track("t1", TrackKind.TEXT, listOf(Clip("title", "title:1", sec, 0, 2 * sec))),
            Track("t2", TrackKind.TEXT, listOf(Clip("busy", "title:2", 2 * sec, 0, 2 * sec))),
            Track("t3", TrackKind.TEXT, emptyList()),
            Track("t4", TrackKind.TEXT, emptyList(), locked = true),
        ),
        frameRate = FrameRate.FPS_30,
        rippleEnabled = ripple,
    )

    @Test fun keyframeToggleAddsAllTransformKeysThenRemovesThem() {
        val on = Edits.toggleTransformKeyframes(timeline(), "a", sec)
        val clip = on.findClip("a").second
        for (p in listOf(Prop.X, Prop.Y, Prop.SCALE, Prop.ROTATION, Prop.OPACITY)) assertEquals(1, clip.animated(p).keys.size, "$p")
        val off = Edits.toggleTransformKeyframes(on, "a", sec)
        assertTrue(off.findClip("a").second.props.keyframeTimes.isEmpty())
    }

    @Test fun keyframeToggleRemovesWhenOnlySomeKeysAreHere() {
        val oneKey = Edits.toggleKeyframe(timeline(), "a", Prop.SCALE, sec)
        val off = Edits.toggleTransformKeyframes(oneKey, "a", sec)
        assertTrue(off.findClip("a").second.props.keyframeTimes.isEmpty())
    }

    @Test fun deleteLeftAndRightOfPlayheadRipple() {
        val right = Edits.trimToPlayhead(timeline(), "a", sec, keepRight = true)
        assertEquals(3 * sec, right.findClip("a").second.durationUs)
        assertEquals(3 * sec, right.findClip("b").second.startUs)
        val left = Edits.trimToPlayhead(timeline(), "a", sec, keepRight = false)
        assertEquals(sec, left.findClip("a").second.durationUs)
        assertEquals(sec, left.findClip("b").second.startUs)
        assertFailsWith<EditException> { Edits.trimToPlayhead(timeline(), "a", 5 * sec, keepRight = true) }
    }

    @Test fun laneUpDownSkipsBusyAndLockedLanes() {
        assertEquals("t3", Edits.neighbourLane(timeline(), "title", up = false))
        assertNull(Edits.neighbourLane(timeline(), "title", up = true))
        val moved = Edits.move(timeline(), "title", sec, "t3")
        assertEquals("t1", Edits.neighbourLane(moved, "title", up = true))
        assertNull(Edits.neighbourLane(moved, "title", up = false))
    }

    @Test fun replaceKeepsPlaceAndTrimsToShorterFile() {
        val same = Edits.replaceSource(timeline(), "a", "new", 10 * sec)
        val a = same.findClip("a").second
        assertEquals(listOf("new", 0L, 4 * sec), listOf(a.mediaId, a.startUs, a.durationUs))
        val short = Edits.replaceSource(timeline(), "a", "new", 3 * sec)
        assertEquals(3 * sec, short.findClip("a").second.durationUs)
        assertEquals(3 * sec, short.findClip("b").second.startUs)
    }

    @Test fun bringLaneReordersWithinItsKind() {
        val tl = Timeline(tracks = listOf(Track("v", TrackKind.VIDEO), Track("o1", TrackKind.OVERLAY), Track("o2", TrackKind.OVERLAY), Track("t", TrackKind.TEXT)))
        assertEquals(listOf("v", "o2", "o1", "t"), Edits.bringLane(tl, "o1", toFront = true).tracks.map { it.id })
        assertEquals(listOf("v", "o2", "o1", "t"), Edits.bringLane(tl, "o2", toFront = false).tracks.map { it.id })
        assertFailsWith<EditException> { Edits.bringLane(tl, "o2", toFront = true) }
        assertFailsWith<EditException> { Edits.bringLane(tl, "v", toFront = true) }
    }
}
