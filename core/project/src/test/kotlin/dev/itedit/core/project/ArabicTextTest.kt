package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ArabicTextTest {
    private val k = ArabicText.TATWEEL

    @Test fun stretchesBeforeTheLastJoinableLetter() {
        assertEquals("س${k}لام", ArabicText.stretch("سلام", 1))
        assertEquals("محم${k}${k}د", ArabicText.stretch("محمد", 2))
    }

    @Test fun neverBreaksLamAlefOrNonJoiners() {
        // "سلام": س-ل joins, ل-ا is the lam-alef ligature, ا does not join left; so only after س.
        assertEquals(listOf(1), ArabicText.kashidaSlots("سلام"))
        assertTrue(ArabicText.kashidaSlots("ورد").isEmpty())
        assertEquals("ورد", ArabicText.stretch("ورد", 3))
    }

    @Test fun keepsDiacriticsOnTheirLetter() {
        // Tatweel goes after the shadda+fatha of م, not between them.
        assertEquals("مُحَمَّ${k}دٌ", ArabicText.stretch("مُحَمَّدٌ", 1))
    }

    @Test fun latinIsUntouched() {
        assertEquals("hello", ArabicText.stretch("hello", 2))
    }
}
