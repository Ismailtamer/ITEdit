package dev.itedit.core.project.font

import org.junit.Assert.assertEquals
import org.junit.Test

class GoogleFontsTest {

    private val feed = """)]}'
        {"familyMetadataList":[
          {"family":"Roboto","category":"Sans Serif","subsets":["menu","cyrillic","greek","latin"],
           "fonts":{"100":{},"400":{},"400i":{},"700":{}},"popularity":1,"primaryScript":""},
          {"family":"Cairo","category":"Sans Serif","subsets":["arabic","latin","latin-ext"],
           "fonts":{"200":{},"400":{},"1000":{}},"popularity":40,"primaryScript":"Arab"},
          {"family":"Buda","category":"Display","subsets":["latin"],"fonts":{"300":{}},"popularity":900},
          {"family":"Molle","category":"Handwriting","subsets":["latin"],"fonts":{"400i":{}},"popularity":0},
          {"family":"Noto Sans JP","category":"Sans Serif","subsets":["japanese","latin"],"fonts":{"400":{}},
           "popularity":20,"primaryScript":"Jpan","newField":{"x":1}}
        ]}"""

    @Test fun `parses the feed, most popular first, with each family's script`() {
        val list = GoogleFonts.parseCatalog(feed)
        assertEquals(listOf("Roboto", "Noto Sans JP", "Cairo", "Buda", "Molle"), list.map { it.family })
        assertEquals(
            listOf(FontScript.LATIN, FontScript.JAPANESE, FontScript.ARABIC, FontScript.LATIN, FontScript.LATIN),
            list.map { it.script },
        )
        assertEquals(listOf(100, 400, 700), list[0].weights)
        assertEquals(listOf(400), list[0].italicWeights)
    }

    @Test fun `css url asks for the regular face, or the nearest one`() {
        val list = GoogleFonts.parseCatalog(feed).associateBy { it.family }
        assertEquals("https://fonts.googleapis.com/css2?family=Noto+Sans+JP", GoogleFonts.cssUrl(list.getValue("Noto Sans JP")))
        assertEquals("https://fonts.googleapis.com/css2?family=Buda:wght@300", GoogleFonts.cssUrl(list.getValue("Buda")))
        assertEquals("https://fonts.googleapis.com/css2?family=Molle:ital,wght@1,400", GoogleFonts.cssUrl(list.getValue("Molle")))
        assertEquals(
            "https://fonts.googleapis.com/css2?family=Cairo&text=%D9%85%D8%B1%D8%AD%D8%A8%D8%A7+%D8%A8%D8%A7%D9%84%D8%B9%D8%A7%D9%84%D9%85",
            GoogleFonts.cssUrl(list.getValue("Cairo"), text = FontScript.ARABIC.sample),
        )
    }

    @Test fun `finds the font url in a css2 response`() {
        val css = "@font-face {\n  font-family: 'Cairo';\n  src: url(https://fonts.gstatic.com/s/cairo/v31/abc.ttf) format('truetype');\n}"
        assertEquals("https://fonts.gstatic.com/s/cairo/v31/abc.ttf", GoogleFonts.fontUrl(css))
    }

    @Test fun `script falls back to subsets when primaryScript is missing`() {
        assertEquals(FontScript.HEBREW, FontScript.forGoogle(null, listOf("hebrew")))
        assertEquals(FontScript.LATIN, FontScript.forGoogle("", listOf("cyrillic", "latin")))
        assertEquals(FontScript.KOREAN, FontScript.forGoogle("Kore", listOf("korean", "latin")))
    }

    @Test fun `library names files safely and replaces same family and style`() {
        assertEquals("Cairo-Bold.ttf", FontLibraryIndex.fileName("Cairo", "Bold", cff = false, taken = emptySet()))
        assertEquals("خطعربي-Regular-2.otf", FontLibraryIndex.fileName("خط عربي", "Regular", cff = true, taken = setOf("خطعربي-Regular.otf")))
        val old = LibraryFont("a.ttf", "Cairo", "Regular")
        val (list, replaced) = FontLibraryIndex.merge(listOf(old, LibraryFont("b.ttf", "Abel", "Regular")), listOf(LibraryFont("c.ttf", "cairo", "regular")))
        assertEquals(listOf("b.ttf", "c.ttf"), list.map { it.file })
        assertEquals(listOf("a.ttf"), replaced)
        assertEquals(list, FontLibraryIndex.decode(FontLibraryIndex.encode(list)))
    }
}
