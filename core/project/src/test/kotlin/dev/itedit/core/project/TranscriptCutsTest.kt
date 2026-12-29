package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import kotlin.test.Test
import kotlin.test.assertEquals

class TranscriptCutsTest {
    private val s = 1_000_000L

    private fun w(text: String, atS: Double) = SpokenWord((atS * s).toLong(), ((atS + 0.4) * s).toLong(), text)

    private fun doc(words: List<SpokenWord>, clip: Clip) = ProjectDocument(
        id = "p", name = "p", createdAtMs = 0, modifiedAtMs = 0,
        timeline = Timeline(listOf(Track("v1", TrackKind.VIDEO, listOf(clip)))),
        media = listOf(MediaRef("m", MediaKind.VIDEO, "m", "content://m", durationUs = 60 * s)),
        words = mapOf("m" to words),
    )

    private val clip = Clip("c", "m", startUs = 0, sourceStartUs = 10 * s, sourceEndUs = 20 * s)
    private val spoken = listOf(w("Hello", 10.0), w("there.", 10.5), w("Second", 11.0), w("one", 11.5), w("now", 12.0), w("هلا", 15.0))

    @Test
    fun wordsAreOnTheTimelineAndSkipOutsideSource() {
        val words = TranscriptCuts.words(doc(spoken + w("outside", 30.0), clip))
        assertEquals(6, words.size)
        assertEquals(0L, words[0].startUs)
        assertEquals(5 * s, words[5].startUs)
    }

    @Test
    fun sentencesSplitOnPunctuationAndPauses() {
        val words = TranscriptCuts.words(doc(spoken, clip))
        assertEquals(
            listOf(TranscriptCuts.Sentence(0, 2), TranscriptCuts.Sentence(2, 5), TranscriptCuts.Sentence(5, 6)),
            TranscriptCuts.sentences(words),
        )
        assertEquals(TranscriptCuts.Sentence(2, 5), TranscriptCuts.sentenceOf(words, 3))
    }

    @Test
    fun neighbouringPickedWordsBecomeOneCutAtThePauseMiddle() {
        val words = TranscriptCuts.words(doc(spoken, clip))
        val cuts = TranscriptCuts.cuts(words, setOf(2, 3))
        assertEquals(1, cuts.size)
        // Between "there." (ends 0.9 s) and "Second" (starts 1.0 s): midpoint 0.95 s; after "one" (ends 1.9 s) next starts 2.0 s.
        assertEquals(950_000L, cuts[0].startUs)
        assertEquals(1_950_000L, cuts[0].endUs)
        assertEquals("Second one", cuts[0].text)
    }

    @Test
    fun firstAndLastWordsStayInsideTheClip() {
        val words = TranscriptCuts.words(doc(spoken, clip))
        val cuts = TranscriptCuts.cuts(words, setOf(0, 5))
        assertEquals(0L, cuts[0].startUs)
        assertEquals(3_700_000L, cuts[1].startUs) // middle of the pause after "now" (ends 2.4 s)
        assertEquals(5_400_000L, cuts[1].endUs)
    }

    @Test
    fun cutClosesUpAndMovesLaterWords() {
        val d = doc(spoken, clip)
        val words = TranscriptCuts.words(d)
        var n = 0
        val t = Fillers.apply(d.timeline, TranscriptCuts.cuts(words, setOf(2, 3, 4)), { "n${n++}" })
        val main = t.tracks.first().sortedClips
        assertEquals(2, main.size)
        assertEquals(main[0].endUs, main[1].startUs)
    }
}
