package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SilencesTest {
    private val sec = 1_000_000L

    /** 50 peaks per second: loud 0-1 s, silent 1-3 s, loud 3-4 s. */
    private val wf = Waveform(50, ByteArray(200) { i -> if (i in 50 until 150) 0 else 200.toByte() })

    @Test
    fun findsPaddedSilence() {
        val clip = Clip("c", "m", 0, 0, 4 * sec)
        val cuts = Silences.inClip(clip, wf)
        assertEquals(1, cuts.size)
        assertEquals(1_120_000L, cuts[0].startUs)
        assertEquals(2_880_000L, cuts[0].endUs)
        assertTrue(Silences.inClip(clip, wf, Silences.Settings(minSilenceUs = 3 * sec)).isEmpty())
    }

    @Test
    fun applyRipplesEveryUnlockedTrack() {
        val t = Timeline(
            listOf(
                Track("v1", TrackKind.VIDEO, listOf(Clip("c", "m", 0, 0, 4 * sec))),
                Track("a1", TrackKind.AUDIO, listOf(Clip("music", "s", 3 * sec + sec / 2, 0, sec))),
            ),
        )
        val cuts = Silences.find(t, { wf })
        var n = 0
        val after = Silences.apply(t, cuts, { "n${n++}" })
        val main = after.tracks[0].sortedClips
        assertEquals(2, main.size)
        val removed = 4 * sec - main.sumOf { it.durationUs }
        assertTrue(removed in 1_700_000L..1_800_000L, "removed $removed")
        assertEquals(3 * sec + sec / 2 - removed, after.tracks[1].clips.single().startUs)
    }
}
