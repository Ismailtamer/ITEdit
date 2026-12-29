package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShortsTest {
    private val s = 1_000_000L

    /** 20 sentences of 5 words (0.4 s each) every 10 s: sentence i spans i*10 .. i*10+2 s. */
    private val spoken = (0 until 20).flatMap { i ->
        (0 until 5).map { k -> SpokenWord(i * 10 * s + k * 500_000L, i * 10 * s + k * 500_000L + 400_000L, if (k == 4) "w$i." else "w$i") }
    }
    private val clip = Clip("c", "m", startUs = 0, sourceStartUs = 0, sourceEndUs = 200 * s)
    private val doc = ProjectDocument(
        id = "p", name = "p", createdAtMs = 0, modifiedAtMs = 0,
        timeline = Timeline(listOf(Track("v1", TrackKind.VIDEO, listOf(clip)))),
        media = listOf(MediaRef("m", MediaKind.VIDEO, "m", "content://m", durationUs = 200 * s)),
        words = mapOf("m" to spoken),
    )
    private val words = TranscriptCuts.words(doc)
    private val sentences = TranscriptCuts.sentences(words)

    @Test
    fun momentSpansWholeSentences() {
        val m = Shorts.moment(words, sentences, 2, 4, "")!!
        assertEquals(20 * s, m.startUs)
        assertEquals(32_400_000L, m.endUs)
        assertEquals("w2 w2 w2 w2 w2", m.title)
    }

    @Test
    fun rangesAreTrimmedCheckedAndDeduplicated() {
        val length = Shorts.Length(30 * s)
        val got = Shorts.fromRanges(words, sentences, listOf(Triple(0, 8, "A"), Triple(2, 4, "overlap"), Triple(10, 12, "B"), Triple(15, 15, "short")), length, 5)
        assertEquals(listOf("A", "B"), got.map { it.title })
        assertTrue(got[0].durationUs <= length.maxUs)
        assertEquals(0, got[0].from)
    }

    @Test
    fun fallbackGivesNonOverlappingMomentsInOrder() {
        val got = Shorts.fallback(words, sentences, Shorts.Length(30 * s), 3)
        assertTrue(got.isNotEmpty())
        got.zipWithNext().forEach { (a, b) -> assertTrue(a.to <= b.from) }
        got.forEach { assertTrue(it.durationUs in Shorts.Length(30 * s).minUs..Shorts.Length(30 * s).maxUs) }
    }

    @Test
    fun cutsKeepOnlyTheMomentWithPad() {
        val m = Shorts.moment(words, sentences, 2, 4, "x")!!
        val cuts = Shorts.cuts(words, sentences, m, 200 * s)
        assertEquals(2, cuts.size)
        assertEquals(0L, cuts[0].startUs)
        assertEquals(m.startUs - 150_000L, cuts[0].endUs)
        assertEquals(m.endUs + 150_000L, cuts[1].startUs)
        assertEquals(200 * s, cuts[1].endUs)
    }

    @Test
    fun cutsAtTheVeryStartHaveNoLeadingCut() {
        val m = Shorts.moment(words, sentences, 0, 2, "x")!!
        assertEquals(1, Shorts.cuts(words, sentences, m, 200 * s).size)
    }
}
