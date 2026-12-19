package dev.itedit.core.project.font


import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

import org.junit.Test

class OpenArabicFontsTest {
    @Test
    fun `entries are unique direct https ttf links`() {
        val all = OpenArabicFonts.all
        assertEquals(all.size, all.map { it.family }.toSet().size)
        assertEquals(all.size, all.map { it.url }.toSet().size)
        all.forEach { assertTrue(it.family, it.url.startsWith("https://raw.githubusercontent.com/") && it.url.endsWith(".ttf")) }
    }
}
