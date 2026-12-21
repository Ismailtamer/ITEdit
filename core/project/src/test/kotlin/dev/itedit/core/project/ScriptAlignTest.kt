package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScriptAlignTest {
    private fun heard(vararg w: Triple<Long, Long, String>) =
        listOf(Transcripts.Segment(w.first().first, w.last().second, w.joinToString(" ") { it.third }, w.map { Transcripts.Word(it.first, it.second, " " + it.third) }))

    @Test fun keepsScriptWordingAndTakesHeardTimes() {
        val h = heard(Triple(0, 400, "hello"), Triple(500, 900, "big"), Triple(1000, 1500, "world"))
        val out = ScriptAlign.align("Hello, big World!", h)
        val ws = out.single().words
        assertEquals(listOf(" Hello,", " big", " World!"), ws.map { it.text })
        assertEquals(listOf(0L, 500L, 1000L), ws.map { it.startMs })
    }

    @Test fun wordsTheEngineMissedAreTimedBetweenNeighbours() {
        val h = heard(Triple(0, 400, "one"), Triple(2000, 2400, "four"))
        val ws = ScriptAlign.align("one two three four", h).single().words
        assertTrue(ws[1].startMs >= 400 && ws[2].endMs <= 2000 && ws[1].endMs <= ws[2].startMs + 1)
        assertEquals(2000L, ws[3].startMs)
    }

    @Test fun arabicMarksAndAlefVariantsStillMatch() {
        val h = heard(Triple(0, 500, "اهلا"), Triple(600, 1000, "بكم"))
        val ws = ScriptAlign.align("أَهلًا بِكم", h).single().words
        assertEquals(0L, ws[0].startMs)
        assertEquals(600L, ws[1].startMs)
    }

    @Test fun linesBecomeSegmentsAndSrtTimingsAreIgnored() {
        val h = heard(Triple(0, 300, "a"), Triple(400, 700, "b"))
        val out = ScriptAlign.align("1\n00:00:01,000 --> 00:00:02,000\na\nb", h)
        assertEquals(listOf("a", "b"), out.map { it.text })
    }

    @Test fun nothingHeardGivesNothing() {
        assertTrue(ScriptAlign.align("hi", emptyList()).isEmpty())
    }
}
