package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FillersTest {
    private val ms = 1_000L

    private fun seg(vararg w: Triple<Long, Long, String>) =
        Transcripts.Segment(w.first().first, w.last().second, w.joinToString("") { it.third }, w.map { Transcripts.Word(it.first, it.second, it.third) })

    private fun doc(clip: Clip) = ProjectDocument(
        id = "p", name = "p", createdAtMs = 0, modifiedAtMs = 0,
        timeline = Timeline(listOf(Track("v1", TrackKind.VIDEO, listOf(clip)))),
    )

    private val speech = seg(
        Triple(0L, 400L, " So,"), Triple(500L, 800L, " um,"), Triple(900L, 1200L, " we"),
        Triple(1300L, 1500L, " like"), Triple(1600L, 2000L, " Uhh"), Triple(2000L, 2300L, " start."),
    )

    @Test
    fun recognizesHesitationsNotWords() {
        listOf("um", "Umm,", "uh.", "Uhm", "erm", "hmm", "Mm", "ähm", "euh", "امم").forEach { assertTrue(Fillers.isHesitation(it), it) }
        listOf("us", "er", "a", "him", "uber", "summer", "", "...", "am", "ham").forEach { assertFalse(Fillers.isHesitation(it), it) }
    }

    @Test
    fun recordsInSourceTimeAndFindsCuts() {
        // Clip shows source 10 s.. of its media, placed at 2 s on the timeline.
        val clip = Clip("c", "m", 2_000 * ms, 10_000 * ms, 13_000 * ms)
        val d = Fillers.record(doc(clip), clip, listOf(speech))
        assertEquals(10_500 * ms, d.words.getValue("m")[1].startUs)
        val cuts = Fillers.find(d)
        assertEquals(listOf("um", "Uhh"), cuts.map { it.text })
        // "um" padded 30 ms each side, timeline = source - 8 s.
        assertEquals(2_470 * ms, cuts[0].startUs)
        assertEquals(2_830 * ms, cuts[0].endUs)
        // "Uhh" touches the next word: no padding on that side.
        assertEquals(3_570 * ms, cuts[1].startUs)
        assertEquals(4_000 * ms, cuts[1].endUs)
        assertEquals(listOf("um", "like", "Uhh"), Fillers.find(d, includeTics = true).map { it.text })
    }

    @Test
    fun recordReplacesOnlyTheClipRange() {
        val clip = Clip("c", "m", 0, 0, 3_000 * ms)
        val later = Clip("c2", "m", 3_000 * ms, 5_000 * ms, 6_000 * ms)
        var d = Fillers.record(doc(clip), later, listOf(seg(Triple(100L, 300L, " uh"))))
        d = Fillers.record(d, clip, listOf(speech))
        d = Fillers.record(d, clip, listOf(seg(Triple(0L, 300L, " hello"))))
        assertEquals(listOf("hello", "uh"), d.words.getValue("m").map { it.text })
    }

    @Test
    fun applyCutsAndCloses() {
        val clip = Clip("c", "m", 0, 0, 3_000 * ms)
        val d = Fillers.record(doc(clip), clip, listOf(speech))
        val cuts = Fillers.find(d)
        var n = 0
        val after = Fillers.apply(d.timeline, cuts, { "n${n++}" })
        val main = after.tracks[0].sortedClips
        assertEquals(3, main.size)
        assertTrue(main.sumOf { it.durationUs } < 3_000 * ms - 700 * ms)
        assertTrue(Fillers.find(d.copy(timeline = after)).isEmpty())
    }

    @Test
    fun stripsHesitationsFromCaptionText() {
        assertEquals("So, we start.", Fillers.stripHesitations("So, um, we start."))
        assertEquals("So we start", Fillers.stripHesitations("Um, so we start"))
        val clip = Clip("c", "m", 0, 0, 3_000 * ms)
        assertEquals("So, we like start.", Transcripts.cues(clip, listOf(speech), dropFillers = true).joinToString(" ") { it.text })
    }
}
