package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals

class FontIndexTest {
    @Test fun parsesFamilyAndStyle() {
        assertEquals("Inter" to "Bold Italic", FontIndex.entry("k", "Inter-BoldItalic.ttf").let { it.family to it.style })
        assertEquals("Open Sans" to "Regular", FontIndex.entry("k", "OpenSans-Regular.otf").let { it.family to it.style })
        assertEquals("Lobster" to "Regular", FontIndex.entry("k", "Lobster.ttf").let { it.family to it.style })
        assertEquals("Roboto" to "Semi Bold", FontIndex.entry("k", "RobotoSemiBold.TTF").let { it.family to it.style })
        assertEquals("Bebas Neue" to "Regular", FontIndex.entry("k", "Bebas_Neue.ttf").let { it.family to it.style })
    }

    @Test fun filtersSortsAndDedupes() {
        val files = listOf(
            "1" to "Zilla-Bold.ttf",
            "2" to "notes.txt",
            "3" to "Abel-Regular.ttf",
            "4" to "Zilla-Regular.ttf",
            "5" to "abel-regular.TTF",
            "6" to ".hidden.otf",
        )
        assertEquals(listOf("3", "4", "1"), FontIndex.build(files).map { it.key })
    }

    @Test fun indexesManyFontsQuickly() {
        val files = (1..5_000).map { "$it" to "Family$it-Bold.ttf" }
        val start = System.nanoTime()
        assertEquals(5_000, FontIndex.build(files).size)
        assert((System.nanoTime() - start) / 1_000_000 < 2_000)
    }
}
