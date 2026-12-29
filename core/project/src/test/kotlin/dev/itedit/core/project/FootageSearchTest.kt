package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FootageSearchTest {
    private val s = 1_000_000L

    private fun words(vararg sentences: String): List<TranscriptCuts.Word> {
        var t = 0.0
        val out = mutableListOf<TranscriptCuts.Word>()
        for (sentence in sentences) {
            for (w in sentence.split(" ")) {
                out += TranscriptCuts.Word(w, (t * s).toLong(), ((t + 0.4) * s).toLong(), "c", out.size)
                t += 0.5
            }
            t += 1.0 // pause ends the sentence
        }
        return out
    }

    @Test
    fun englishPhraseFindsSentenceAndLandsOnFirstMatchedWord() {
        val w = words("We went to the sea yesterday", "Then we ate dinner")
        val hits = FootageSearch.search(w, "the sea")
        assertEquals(1, hits.size)
        assertEquals(w[3].startUs, hits[0].startUs)
    }

    @Test
    fun arabicSpellingVariantsAndArticleMatch() {
        val w = words("ذهبنا إلى البحر اليوم", "ثم أكلنا العشاء")
        assertEquals(1, FootageSearch.search(w, "بحر").size)
        assertEquals(w[2].startUs, FootageSearch.search(w, "والبحر")[0].startUs)
        assertEquals(1, FootageSearch.search(w, "الى").size) // إلى vs الى
        assertEquals("ا", FootageSearch.normalize("أ"))
        assertEquals("مدرسه", FootageSearch.normalize("مَدْرَسَـة"))
    }

    @Test
    fun arabicIndicDigitsBecomeAscii() {
        assertEquals("2026", FootageSearch.normalize("٢٠٢٦"))
        assertEquals(1, FootageSearch.search(words("سنة ٢٠٢٦ كانت جيدة"), "2026").size)
    }

    @Test
    fun betterMatchesComeFirstAndWeakOnesAreDropped() {
        val w = words("red car in the street", "a red bike", "blue house")
        val hits = FootageSearch.search(w, "red car")
        assertEquals(listOf("red car in the street", "a red bike"), hits.map { it.text })
        assertTrue(FootageSearch.search(w, "green boat").isEmpty())
        assertTrue(FootageSearch.search(w, "  ").isEmpty())
    }
}
