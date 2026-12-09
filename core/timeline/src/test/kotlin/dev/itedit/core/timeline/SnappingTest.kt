package dev.itedit.core.timeline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SnappingTest {
    private val sec = US_PER_SECOND
    private val timeline = Timeline(listOf(
        Track("v1", TrackKind.VIDEO, listOf(
            Clip("a", "m", 0, 0, 2 * sec),
            Clip("b", "m", 2 * sec, 0, 3 * sec),
            Clip("c", "m", 5 * sec, 0, 1 * sec),
        )),
    ))

    @Test fun snapsToNearestEdgeWithinThreshold() {
        val targets = Snapping.targets(timeline, playheadUs = 4 * sec, excludeClipId = "c")
        assertEquals(2 * sec, Snapping.snap(2 * sec + 40_000, targets, thresholdUs = 50_000))
        assertEquals(4 * sec, Snapping.snap(4 * sec - 10_000, targets, thresholdUs = 50_000))
        assertNull(Snapping.snap(3 * sec, targets, thresholdUs = 50_000))
    }

    @Test fun reorderRepacksTrackWithoutGaps() {
        val t = Edits.reorder(timeline, "c", 0)
        val clips = t.track("v1").sortedClips
        assertEquals(listOf("c", "a", "b"), clips.map { it.id })
        assertEquals(listOf(0L, 1 * sec, 3 * sec), clips.map { it.startUs })
        assertEquals(6 * sec, t.durationUs)
    }
}
