package dev.itedit.core.ai

import dev.itedit.core.project.TranscriptCuts
import kotlin.test.Test
import kotlin.test.assertEquals

class ShortsAiTest {
    @Test
    fun parsesRangesTitlesAndDropsBadLines() {
        val reply = "Here you go:\n1-3| \"Why sleep matters\"\n**5|** One liner\n9-30| out of range\n4-2| backwards"
        assertEquals(
            listOf(Triple(0, 2, "Why sleep matters"), Triple(4, 4, "One liner")),
            ShortsAi.parse(reply, 10),
        )
    }

    @Test
    fun longTranscriptsSplitIntoChunksThatCoverEverySentence() {
        val words = (0 until 400).map { TranscriptCuts.Word("word".repeat(10), it * 1000L, it * 1000L + 500, "c", it) }
        val sentences = (0 until 400 step 2).map { TranscriptCuts.Sentence(it, it + 2) }
        val chunks = ShortsAi.chunks(words, sentences)
        assertEquals((0 until sentences.size).toList(), chunks.flatMap { it.toList() })
        assertEquals(true, chunks.size > 1)
    }
}
