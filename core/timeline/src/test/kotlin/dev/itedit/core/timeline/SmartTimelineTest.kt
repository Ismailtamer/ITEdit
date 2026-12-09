package dev.itedit.core.timeline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SmartTimelineTest {
    private val sec = US_PER_SECOND
    private var n = 0
    private val newId = { "n${n++}" }
    private fun timeline() = Timeline(
        tracks = listOf(
            Track("v1", TrackKind.VIDEO, listOf(Clip("a", "m", 0, 0, 4 * sec), Clip("b", "m", 4 * sec, 0, 4 * sec))),
            Track("a1", TrackKind.AUDIO, listOf(Clip("music", "s", 0, 0, 10 * sec))),
            Track("a2", TrackKind.AUDIO, listOf(Clip("sfx", "s", 3 * sec, 0, 2 * sec)), locked = true),
        ),
        frameRate = FrameRate.FPS_30,
    )
    private fun Timeline.spans(track: String) = track(track).sortedClips.map { it.startUs / 1000 to it.endUs / 1000 }

    @Test fun insertGapSplitsCrossingClipsAndPushesUnlockedTracks() {
        val t = Edits.insertGap(timeline(), 2 * sec, 3 * sec, newId)
        assertEquals(listOf(0L to 2000L, 5000L to 7000L, 7000L to 11000L), t.spans("v1"))
        assertEquals(listOf(0L to 2000L, 5000L to 13000L), t.spans("a1"))
        // Locked track does not move.
        assertEquals(listOf(3000L to 5000L), t.spans("a2"))
    }

    @Test fun clearRangeCutsOnlyThatTrack() {
        val t = Edits.clearRange(timeline(), "v1", 3 * sec, 5 * sec, newId)
        assertEquals(listOf(0L to 3000L, 5000L to 8000L), t.spans("v1"))
        assertEquals(listOf(0L to 10000L), t.spans("a1"))
        // A range inside one clip leaves both ends.
        val inner = Edits.clearRange(timeline(), "v1", sec, 2 * sec, newId)
        assertEquals(listOf(0L to 1000L, 2000L to 4000L, 4000L to 8000L), inner.spans("v1"))
    }

    @Test fun markersToggleSnapAndNavigate() {
        var t = Edits.toggleMarker(timeline(), 2 * sec + 10, "m1")
        t = Edits.toggleMarker(t, 6 * sec, "m2")
        assertEquals(listOf(2 * sec, 6 * sec), t.markers.map { it.timeUs })
        assertEquals("m2", Edits.adjacentMarker(t, 2 * sec, forward = true)?.id)
        assertEquals("m1", Edits.adjacentMarker(t, 6 * sec, forward = false)?.id)
        assertNull(Edits.adjacentMarker(t, 6 * sec, forward = true))
        assertTrue(6 * sec in Snapping.targets(t, 0))
        assertTrue(Snapping.targets(Edits.setSnap(t, false), 0).isEmpty())
        assertEquals(listOf("m2"), Edits.toggleMarker(t, 2 * sec, "x").markers.map { it.id })
        assertEquals("Intro", Edits.renameMarker(t, "m1", " Intro ").markers[0].label)
    }

    @Test fun tagsAreStored() {
        val t = Edits.setTag(timeline(), "a", ClipTags.COLORS[2])
        assertEquals(ClipTags.COLORS[2], t.findClip("a").second.tag)
    }
}
