package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Marker
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HighlightsTest {
    private val sec = 1_000_000L

    /** 10 s at 50 peaks/s: quiet hum, with a lively burst at 4-6 s. */
    private val wf = Waveform(50, ByteArray(500) { i -> if (i in 200 until 300) (if (i % 10 < 3) 250 else 90).toByte() else 20 })

    @Test
    fun keepsTheLivelyWindowAndCutsTheRest() {
        val t = Timeline(listOf(Track("v1", TrackKind.VIDEO, listOf(Clip("c", "m", 0, 0, 10 * sec)))))
        val cuts = Highlights.removals(t, { wf }, 2 * sec)
        assertEquals(listOf(0L to 4 * sec, 6 * sec to 10 * sec), cuts.map { it.startUs to it.endUs })
    }

    @Test
    fun shortFootageIsLeftAlone() {
        val t = Timeline(listOf(Track("v1", TrackKind.VIDEO, listOf(Clip("c", "m", 0, 0, 10 * sec)))))
        assertTrue(Highlights.removals(t, { wf }, 20 * sec).isEmpty())
    }

    @Test
    fun cutsMoveToTheNearestBeatWithoutChangingLength() {
        val clips = listOf(Clip("a", "m", 0, 0, 4 * sec), Clip("b", "m", 4 * sec, 0, 4 * sec))
        val t = Timeline(
            listOf(Track("v1", TrackKind.VIDEO, clips)),
            markers = listOf(Marker("k", 4 * sec + 300_000, Beats.LABEL, Beats.COLOR)),
        )
        val (after, moved) = Beats.snapCuts(t, 500_000)
        assertEquals(1, moved)
        val (a, b) = after.tracks[0].sortedClips
        assertEquals(a.endUs, b.startUs)
        assertEquals(8 * sec, b.endUs)
        assertTrue(kotlin.math.abs(a.endUs - (4 * sec + 300_000)) < 40_000)
        assertEquals(0, Beats.snapCuts(t, 100_000).second)
    }
}
