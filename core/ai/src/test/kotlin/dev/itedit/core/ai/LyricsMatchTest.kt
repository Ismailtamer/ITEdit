package dev.itedit.core.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LyricsMatchTest {
    // The bad LRCLIB entry from the phone test: right title, another song's lyrics, scraped page text.
    private val bad = LyricsLookup.Found(
        "اذكر الايام يا حلو الهوى", "فيروز",
        "اسمع موسيقى\nالهوى هوايا\nعبد الحليم حافظ\nبحلم بيك\n706.9 إستماع K\n22.0 إعجاب K\nاسمع الآن مجاناً\nالهوى هوايا ابني لك قصر عالي\nوأشغل لك عقد غالي",
    )
    private val good = LyricsLookup.Found(
        "جادك الغيث", "فيروز",
        "أذكر الأيام يا حلو الهوى\nفي ليالي الغاب عند الجدول\nوالهوى يسقي بقلبي ما يشاء",
    )
    private val clues = listOf("أذكر الأيام يا حلو الهوى فيروز")

    @Test fun rejectsRightTitleWrongLyrics() {
        assertNull(LyricsMatch.best(clues, listOf(bad)))
    }

    @Test fun picksTheEntryWhoseBodyHasTheClueWords() {
        assertEquals("جادك الغيث", LyricsMatch.best(clues, listOf(bad, good))?.title)
    }

    @Test fun oneWrongClueDoesNotSinkTheMatch() {
        val captions = "ادور الايام يحول"
        assertEquals("جادك الغيث", LyricsMatch.best(listOf(captions) + clues, listOf(good))?.title)
    }

    @Test fun cleanStripsPageJunkOnly() {
        val c = LyricsMatch.clean(bad.lyrics)
        assertTrue("706.9" !in c && "اسمع" !in c && "الهوى هوايا ابني لك قصر عالي" in c)
    }

    @Test fun foldsHamzaYaAndMarks() {
        assertTrue(LyricsMatch.coverage("أذكُر الأيّام", "اذكر الايام") == 1.0)
    }

    @Test fun noUsableClueAcceptsFirst() {
        assertEquals("جادك الغيث", LyricsMatch.best(listOf("x"), listOf(good))?.title)
    }

    @Test fun othersListsLowerRankedEntriesWithoutTheMain() {
        val main = LyricsLookup.Found("a", "", "أذكر الأيام يا حلو الهوى\nفي ليالي الغاب عند الجدول")
        val alt = LyricsLookup.Found("b", "", "أذكر الأيام يا حلو الهوى\nلحن آخر مختلف تماما هنا")
        val other = LyricsLookup.Found("c", "", "كلمات مختلفة كليا لا علاقة لها")
        val got = LyricsMatch.others(listOf("أذكر الأيام يا حلو الهوى"), listOf(main, alt, other), main)
        assertEquals(listOf("b"), got.map { it.title })
    }
}
