package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WordEmphasisTest {
    private val on = WordEmphasis(keywords = true, emoji = true)

    @Test fun offPicksNothing() {
        assertFalse(WordEmphasisMath.isKeyword(WordEmphasis(), "AMAZING"))
        assertNull(WordEmphasisMath.emojiFor(WordEmphasis(), "love"))
    }

    @Test fun autoPicksNumbersShoutingAndLongWords() {
        assertTrue(WordEmphasisMath.isKeyword(on, "100%"))
        assertTrue(WordEmphasisMath.isKeyword(on, "NOW"))
        assertTrue(WordEmphasisMath.isKeyword(on, "incredible,"))
        assertFalse(WordEmphasisMath.isKeyword(on, "because"))
        assertFalse(WordEmphasisMath.isKeyword(on, "the"))
    }

    @Test fun listOverridesAuto() {
        val e = on.copy(list = listOf("Cat"))
        assertTrue(WordEmphasisMath.isKeyword(e, "cat."))
        assertFalse(WordEmphasisMath.isKeyword(e, "incredible"))
    }

    @Test fun emojiEnglishAndArabic() {
        assertEquals("❤️", WordEmphasisMath.emojiFor(on, "Love!"))
        assertEquals("🔥", WordEmphasisMath.emojiFor(on, "النار"))
        assertEquals("💰", WordEmphasisMath.emojiFor(on, "المَال"))
        assertNull(WordEmphasisMath.emojiFor(on, "table"))
    }
}
