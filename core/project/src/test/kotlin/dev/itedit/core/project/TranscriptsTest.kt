package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Speed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TranscriptsTest {
    private val native = """
        S	0	2000	 Hello there. How are you?
        W	0	400	 Hello
        W	400	900	 there.
        W	1000	1500	 How
        W	1500	1700	 are
        W	1700	2000	 you?
        S	2500	2600	 
        bad line
    """.trimIndent()

    @Test fun parseGroupsWordsUnderSegmentsAndSkipsJunk() {
        val segs = Transcripts.parse(native)
        assertEquals(1, segs.size)
        assertEquals(5, segs[0].words.size)
        assertEquals("Hello there. How are you?", segs[0].text)
    }

    @Test fun cuesBreakAtSentencesAndLandOnTheTimeline() {
        val clip = Clip(id = "c", mediaId = "m", startUs = 10_000_000, sourceStartUs = 3_000_000, sourceEndUs = 8_000_000)
        val cues = Transcripts.cues(clip, Transcripts.parse(native))
        assertEquals(listOf("Hello there.", "How are you?"), cues.map { it.text })
        assertEquals(10_000_000L, cues[0].startUs)
        assertEquals(10_900_000L, cues[0].endUs)
        assertEquals(11_000_000L, cues[1].startUs)
    }

    @Test fun speedStretchesCueTimes() {
        val clip = Clip(id = "c", mediaId = "m", startUs = 0, sourceStartUs = 0, sourceEndUs = 8_000_000, speed = Speed(factor = 2f))
        val cues = Transcripts.cues(clip, Transcripts.parse(native))
        assertEquals(500_000L, cues[1].startUs, "1 s of source at 2x is 0.5 s")
    }

    @Test fun longSentencesSplitByLength() {
        val words = (0 until 20).map { Transcripts.Word(it * 300L, it * 300L + 250, " word$it") }
        val clip = Clip(id = "c", mediaId = "m", startUs = 0, sourceStartUs = 0, sourceEndUs = 60_000_000)
        val cues = Transcripts.cues(clip, listOf(Transcripts.Segment(0, 6000, "x", words)))
        assertTrue(cues.size > 1)
        assertTrue(cues.all { it.text.length <= 42 })
        assertTrue(cues.zipWithNext().all { (a, b) -> a.endUs <= b.startUs })
    }

    @Test fun resampleToMono16k() {
        val rate = 48_000
        val stereo = FloatArray(rate * 2) { i -> if (i % 2 == 0) 0.5f else -0.5f }
        val mono = Transcripts.toMono16k(stereo, 2, rate)
        assertEquals(16_000, mono.size)
        assertTrue(mono.all { abs(it) < 1e-6f }, "opposite channels cancel")
        val tone = FloatArray(rate) { i -> sin(2 * PI * 440 * i / rate).toFloat() }
        val down = Transcripts.toMono16k(tone, 1, rate)
        assertEquals(16_000, down.size)
        assertEquals(sin(2 * PI * 440 * 100 / 16_000).toFloat(), down[100], 0.1f)
    }

    @Test fun languageLineTagsSegmentsAndSpeakerReachesCues() {
        val segs = Transcripts.parse("L\t0\t0\tar\nS\t0\t1000\t Salam")
        assertEquals("ar", segs.single().language)
        val clip = Clip("c", "m", 0, 0, 5_000_000)
        val cues = Transcripts.cues(clip, listOf(segs.single().copy(speaker = "Speaker 2")))
        assertEquals("Speaker 2", cues.single().speaker)
    }

    @Test fun chunksCutInPausesAndCoverEverything() {
        val rate = Transcripts.WHISPER_RATE
        // 70 s of tone with a silent 0.2 s gap at 25 s and at 50 s.
        val pcm = FloatArray(70 * rate) { i ->
            val t = i / rate.toDouble()
            if (t in 25.0..25.2 || t in 50.0..50.2) 0f else sin(2 * PI * 200 * t).toFloat()
        }
        val parts = Transcripts.chunks(pcm)
        assertEquals(0, parts.first().first)
        assertEquals(pcm.size - 1, parts.last().last)
        parts.zipWithNext().forEach { (a, b) -> assertEquals(a.last + 1, b.first) }
        assertTrue(parts.all { it.count() <= 28 * rate })
        assertTrue(abs(parts[0].last / rate.toDouble() - 25.1) < 0.2, "cut at ${parts[0].last / rate.toDouble()}")
        assertEquals(listOf(0 until 100), Transcripts.chunks(FloatArray(100)))
    }

    @Test fun speakersAreAssignedPerWordAndNamedInOrder() {
        val words = listOf(Transcripts.Word(0, 400, " Hi"), Transcripts.Word(500, 900, " Sam."), Transcripts.Word(1200, 1600, " Hey"))
        val segs = listOf(
            Transcripts.Segment(0, 1600, "Hi Sam. Hey", words),
            Transcripts.Segment(2000, 3000, "Bye", emptyList()),
        )
        val turns = listOf(Transcripts.Turn(0, 1000, 3), Transcripts.Turn(1100, 1700, 0), Transcripts.Turn(1900, 3000, 3))
        val out = Transcripts.assignSpeakers(segs, turns)
        assertEquals(listOf("Hi Sam.", "Hey", "Bye"), out.map { it.text })
        assertEquals(listOf("Speaker 1", "Speaker 2", "Speaker 1"), out.map { it.speaker })
        assertEquals(1200L, out[1].startMs)
        assertEquals(segs, Transcripts.assignSpeakers(segs, emptyList()))
    }

    private fun tone(ms: Int) = FloatArray(ms * 16) { (0.3 * sin(2 * PI * 440 * it / 16_000.0)).toFloat() }

    @Test fun skipSilenceCutsLongPausesAndMapsTimesBack() {
        // 2 s speech, 5 s silence, 2 s speech.
        val pcm = tone(2_000) + FloatArray(5_000 * 16) + tone(2_000)
        val sq = Transcripts.skipSilence(pcm)
        // The 5 s gap shrinks to 2 x 300 ms padding.
        assertEquals((4_600 * 16), sq.pcm.size)
        assertEquals(1_000L, sq.toOriginalMs(1_000))
        assertEquals(2_200L, sq.toOriginalMs(2_200))
        // 2.6 s into the squeezed audio is the start of the second tone at 7 s.
        assertEquals(7_000L, sq.toOriginalMs(2_600))
        val seg = Transcripts.Segment(2_700, 3_000, "hi", listOf(Transcripts.Word(2_700, 3_000, "hi")))
        val back = sq.restore(listOf(seg)).single()
        assertEquals(7_100L, back.startMs)
        assertEquals(7_400L, back.words.single().endMs)
    }

    @Test fun skipSilenceKeepsShortPausesAndSoftSpeech() {
        val soft = tone(1_000).map { it * 0.02f }.toFloatArray()
        val pcm = soft + FloatArray(1_000 * 16) + soft
        val sq = Transcripts.skipSilence(pcm)
        assertEquals(pcm.size, sq.pcm.size)
        assertEquals(1_500L, sq.toOriginalMs(1_500))
        assertTrue(Transcripts.skipSilence(FloatArray(48_000)).pcm.isEmpty())
    }

    @Test fun timeLeftEstimates() {
        assertEquals(null, Transcripts.timeLeft(60_000, 0.01))
        assertEquals("about 3 min left", Transcripts.timeLeft(60_000, 0.25))
        assertEquals("under a minute left", Transcripts.timeLeft(60_000, 0.9))
    }
}
