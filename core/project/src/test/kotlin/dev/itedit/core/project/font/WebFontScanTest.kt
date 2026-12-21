package dev.itedit.core.project.font

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebFontScanTest {
    private val base = "https://site.com/fonts/index.html"

    @Test fun fontFacePrefersTtfAndResolvesRelative() {
        val css = """@font-face { font-family: "Amiri Quran"; src: url(a/q.woff2) format('woff2'), url('a/q.ttf') format('truetype'); }"""
        assertEquals(listOf(WebFont("Amiri Quran", "https://site.com/fonts/a/q.ttf")), WebFontScan.fonts(css, base))
    }

    @Test fun directLinksAndZipsAreFound() {
        val html = """<a href="/dl/Kufi-Bold.otf?v=2">x</a><a href='pack.zip'>zip</a><img src="logo.png">"""
        val found = WebFontScan.fonts(html, base)
        assertEquals(listOf(WebFont("Kufi-Bold", "https://site.com/dl/Kufi-Bold.otf?v=2"), WebFont("pack", "https://site.com/fonts/pack.zip", true)), found)
    }

    @Test fun duplicatesCollapseAndDataUrisAreSkipped() {
        val css = """@font-face{font-family:A;src:url(x.ttf)} @font-face{font-family:B;src:url(x.ttf)} @font-face{font-family:C;src:url(data:font/ttf;base64,AAA)}"""
        assertEquals(1, WebFontScan.fonts(css, base).size)
        assertNull(WebFontScan.resolve(base, "data:font/ttf;base64,AAA"))
    }

    @Test fun stylesheetsAreListed() {
        val html = """<link rel="stylesheet" href="/s/main.css"><link rel="icon" href="f.ico">"""
        assertEquals(listOf("https://site.com/s/main.css"), WebFontScan.stylesheets(html, base))
        assertTrue(WebFontScan.fonts("<p>nothing</p>", base).isEmpty())
    }
}
