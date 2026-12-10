package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CaptionWordsTest {

    @Test fun tokensSplitOnlyAtSpaces() {
        val text = "  مَرحباً بكم،  friends!"
        assertEquals(listOf("مَرحباً", "بكم،", "friends!"), CaptionWords.tokens(text).map { text.substring(it.first, it.last + 1) })
    }

    @Test fun usesSpokenWordsWhenCountsMatch() {
        val spoken = listOf(SpokenWord(100, 400, " Hello"), SpokenWord(500, 900, " world"))
        val t = CaptionWords.align("HELLO there", 0, 0, 1_000, spoken)
        assertEquals(listOf(100L to 400L, 500L to 900L), t.map { it.startUs to it.endUs })
    }

    @Test fun matchesByTextAndFillsTheRest() {
        // Arabic with diacritics in the caption, plain in the transcript; "big" was typed by hand.
        val spoken = listOf(SpokenWord(0, 200, "السلام"), SpokenWord(600, 1_000, "عليكم"), SpokenWord(2_100, 2_300, "later"))
        val t = CaptionWords.align("السَّلامُ big عليكم", 0, 0, 2_000, spoken)
        assertEquals(0L to 200L, t[0].startUs to t[0].endUs)
        assertEquals(200L to 600L, t[1].startUs to t[1].endUs)
        assertEquals(600L to 1_000L, t[2].startUs to t[2].endUs)
    }

    @Test fun spreadsByLengthWithoutWordsAndKeepsLabelFixed() {
        val t = CaptionWords.align("Ali: a bbb", 4, 1_000, 2_000, emptyList())
        assertTrue(t[0].fixed)
        assertEquals(listOf(1_000L to 1_333L, 1_333L to 2_000L), t.drop(1).map { it.startUs to it.endUs })
    }
}
