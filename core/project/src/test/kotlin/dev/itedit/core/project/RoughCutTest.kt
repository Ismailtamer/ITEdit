package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.EditException
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoughCutTest {
    private val s = 1_000_000L

    /** Words spoken one every 0.5 s (0.4 s long), starting at [fromS]. */
    private fun said(text: String, fromS: Double = 0.0): List<SpokenWord> = text.split(' ').mapIndexed { i, w ->
        val t = ((fromS + i * 0.5) * s).toLong()
        SpokenWord(t, t + 400_000, w)
    }

    private fun media(id: String) = MediaRef(id, MediaKind.VIDEO, id, "content://$id", durationUs = 60 * s)

    private fun doc(words: Map<String, List<SpokenWord>>, clips: List<Clip> = emptyList()) = ProjectDocument(
        id = "p", name = "p", createdAtMs = 0, modifiedAtMs = 0,
        timeline = Timeline(listOf(Track("v1", TrackKind.VIDEO, clips), Track("o1", TrackKind.OVERLAY))),
        media = words.keys.map(::media),
        words = words,
    )

    @Test
    fun splitsScriptIntoSentenceBeats() {
        val beats = RoughCut.beats("Hello there. How are you?\n\n[B-roll of the beach]\nWe start now!")
        assertEquals(listOf("Hello there.", "How are you?", "We start now!"), beats)
    }

    @Test
    fun findsEachBeatWithFuzzyWordsAndFillers() {
        // Take A fluffs the line, take B says it right with an "um" and a typo-level difference.
        val a = said("so welcome to my kitchen today we cook pasta")
        val b = said("hi welcome to my um kitchen today we will cook pasta thanks for watching", fromS = 20.0)
        val plan = RoughCut.plan(doc(mapOf("a" to a, "b" to b)), "Welcome to my kitchen. Today we'll cook pasta. Thanks for watching!")
        assertEquals(3, plan.size)
        val first = plan[0].takes
        assertEquals(2, first.size)
        assertTrue(first.all { it.matched == 4 })
        // The "um" stays inside the take's time range.
        val inB = first.single { it.mediaId == "b" }
        assertTrue(inB.spoken.contains("um"))
        // "we'll" vs "we will" still matches most of the beat.
        assertTrue(plan[1].takes.first().coverage >= RoughCut.MIN_COVERAGE)
        val last = plan[2].takes.single()
        assertEquals("b", last.mediaId)
        assertEquals("thanks for watching", last.spoken)
    }

    @Test
    fun padsTakesWithoutEatingNeighbours() {
        val w = said("one two three four five")
        val take = RoughCut.takesIn("m", w, RoughCut.tokens("two three four"), 60 * s).single()
        // Word "two" starts at 0.5 s, "one" ends at 0.4 s: pad stops there.
        assertEquals(400_000L, take.sourceStartUs)
        // Word "four" ends at 1.9 s, "five" starts at 2.0 s.
        assertEquals(2_000_000L, take.sourceEndUs)
    }

    @Test
    fun repeatedTakesDoNotOverlapAndUnrelatedTextDoesNotMatch() {
        val w = said("buy it now buy it now really buy it now")
        val takes = RoughCut.takesIn("m", w, RoughCut.tokens("buy it now"), 60 * s)
        assertEquals(3, takes.size)
        assertTrue(takes.all { it.spoken == "buy it now" })
        assertEquals(3, takes.map { it.sourceStartUs }.distinct().size)
        assertTrue(RoughCut.takesIn("m", w, RoughCut.tokens("the weather is lovely in spring"), 60 * s).isEmpty())
    }

    @Test
    fun buildsMainTrackInScriptOrderKeepingTheLook() {
        val a = said("first line here", fromS = 10.0)
        val b = said("second line here")
        val old = Clip("old", "a", 0, 0, 30 * s, tag = 3)
        val linked = Clip("l", "a", 0, 0, s, anchorId = "old")
        val d = doc(mapOf("a" to a, "b" to b), listOf(old)).let { it.copy(timeline = it.timeline.copy(tracks = listOf(it.timeline.tracks[0], it.timeline.tracks[1].copy(clips = listOf(linked))))) }
        val plan = RoughCut.plan(d, "Second line here. First line here.")
        var n = 0
        val t = RoughCut.build(d, plan.map { it.takes.first() }, replace = true) { "n${n++}" }
        val main = t.tracks[0].sortedClips
        assertEquals(listOf("b", "a"), main.map { it.mediaId })
        assertEquals(0L, main[0].startUs)
        assertEquals(main[0].endUs, main[1].startUs)
        assertEquals(3, main[1].tag)
        assertNull(t.tracks[1].clips.single().anchorId)
        // Frame-snapped source points (30 fps).
        assertTrue(main.all { t.frameRate.snap(it.sourceStartUs) == it.sourceStartUs })

        val appended = RoughCut.build(d, plan.map { it.takes.first() }, replace = false) { "m${n++}" }
        assertEquals(3, appended.tracks[0].clips.size)
        assertEquals(30 * s, appended.tracks[0].sortedClips[1].startUs)
    }

    @Test
    fun lockedMainTrackIsRefused() {
        val d = doc(mapOf("a" to said("hi there"))).let { it.copy(timeline = it.timeline.copy(tracks = it.timeline.tracks.mapIndexed { i, tr -> if (i == 0) tr.copy(locked = true) else tr })) }
        val take = RoughCut.plan(d, "Hi there.").single().takes.single()
        assertFailsWith<EditException> { RoughCut.build(d, listOf(take), replace = true) { "x" } }
        // A locked layer linked to a main clip that would be replaced is refused too.
        val linked = d.copy(timeline = d.timeline.copy(tracks = listOf(
            d.timeline.tracks[0].copy(locked = false, clips = listOf(Clip("c", "a", 0, 0, s))),
            d.timeline.tracks[1].copy(locked = true, clips = listOf(Clip("l", "a", 0, 0, s, anchorId = "c"))),
        )))
        assertFailsWith<EditException> { RoughCut.build(linked, listOf(take), replace = true) { "x" } }
    }

    @Test
    fun phrasesAndAiTakes() {
        val d = doc(mapOf("a" to said("we went to the sea. it was cold and windy but fun")))
        val ph = RoughCut.phrases(d)
        assertEquals(listOf("we went to the sea.", "it was cold and windy but fun"), ph.map { it.text })
        val take = RoughCut.takeFromPhrases(d, ph, 1, 1, "It was freezing but fun")!!
        assertTrue(take.byAi)
        assertEquals(4, take.matched)
        assertNull(RoughCut.takeFromPhrases(d, ph, 1, 0, "x"))
    }
}
