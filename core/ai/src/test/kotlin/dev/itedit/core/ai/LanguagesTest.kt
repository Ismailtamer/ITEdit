package dev.itedit.core.ai

import dev.itedit.core.subtitle.SubtitleCue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LanguagesTest {

    @Test
    fun listIsLongUniqueAndArabicFirst() {
        assertTrue(Languages.ALL.size >= 120)
        assertEquals(Languages.ALL.size, Languages.ALL.map { it.code.lowercase() }.toSet().size)
        assertEquals(Languages.ALL.size, Languages.ALL.map { it.name.lowercase() }.toSet().size)
        assertEquals("ar", Languages.ALL.first().code)
        assertTrue(Languages.ARABIC.drop(1).all { it.dialect && it.base == "ar" })
    }

    @Test
    fun findAndSearch() {
        assertEquals("ar", Languages.find("Arabic")?.code)
        assertEquals("ar-EG", Languages.find("المصرية")?.code)
        assertEquals("fr", Languages.find("FR")?.code)
        assertNull(Languages.find("Klingon"))
        assertEquals("ar-MA", Languages.search("darija").first().code)
        assertEquals("de", Languages.search("Deu").first().code)
        assertTrue(Languages.isArabic("Lebanese Arabic"))
        assertFalse(Languages.isArabic("Hebrew"))
    }

    @Test
    fun dialectPromptAndSourceHint() {
        val cues = listOf(SubtitleCue(0, 1_000_000, "Hello"))
        val r = CaptionAi.request(CaptionAi.Task.TRANSLATE, cues, "Egyptian Arabic", from = "English")
        assertTrue("into Egyptian Arabic (colloquial Egyptian dialect" in r.system)
        assertTrue("not Modern Standard Arabic" in r.system)
        assertTrue("mainly in English" in r.system)
        val typed = CaptionAi.request(CaptionAi.Task.TRANSLATE, cues, "Klingon")
        assertTrue("into Klingon." in typed.system && "mainly in" !in typed.system)
    }
}
