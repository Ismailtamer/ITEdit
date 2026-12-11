package dev.itedit.core.project

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ElementCatalogTest {
    private val builtin by lazy {
        ElementCatalog.parse(File("../../feature/editor/src/main/assets/catalog/builtin.json").readText())
    }

    @Test fun builtinCatalogIsConsistent() {
        val c = builtin
        val sources = c.sources.map { it.id }.toSet()
        val sections = c.sections.map { it.id }.toSet()
        assertTrue(c.elements.size > 200)
        for (e in c.elements) {
            assertTrue(e.s in sources, e.key)
            assertTrue(e.sec.isNotEmpty() && e.sec.all { it in sections }, e.key)
            assertTrue(c.url(e.key)!!.startsWith("https://"), e.key)
        }
        assertEquals(c.elements.size, c.elements.map { it.key }.toSet().size)
        assertEquals(c.templates.size, c.templates.map { it.id }.toSet().size)
        for (s in c.sections) assertTrue(if (s.templates) c.templates(s.id).isNotEmpty() else c.items(s.id).isNotEmpty(), s.id)
        for (t in c.templates) assertTrue(t.sec in sections && !t.font.isNullOrBlank(), t.id)
    }

    @Test fun arabicTemplatesKeepLettersJoined() {
        val arabic = builtin.templates(ElementCatalog.ARABIC + "-text")
        assertTrue(arabic.size >= 20)
        for (t in arabic) assertEquals(emptyList(), ElementCatalog.arabicProblems(t), t.id)
        assertTrue(builtin.items(ElementCatalog.ARABIC).size >= 20)
    }

    @Test fun arabicRulesCatchSpacingCaseAndTypewriter() {
        val bad = ElementCatalog.Template("x", "x", "arabic-text", null, TitleStyle(text = "مرحبا", letterSpacing = 0.1f, uppercase = true, animIn = TitleAnim.TYPEWRITER))
        assertEquals(4, ElementCatalog.arabicProblems(bad).size)
        assertTrue("no Arabic text" in ElementCatalog.arabicProblems(bad.copy(style = TitleStyle(text = "Hi"))))
    }

    @Test fun keysUrlsAndFiles() {
        val c = ElementCatalog(sources = listOf(ElementCatalog.Source("a", "A", "x", "MIT", base = "https://h/p/", tint = true)))
        assertEquals("https://h/p/x/y.svg", c.url("a/x/y.svg"))
        assertNull(c.url("b/x.svg"))
        assertNull(c.url("nokey"))
        assertTrue(ElementCatalog.isAnimated("noto/1f525/lottie.json"))
        assertFalse(ElementCatalog.isAnimated("tabler/outline/x.svg"))
        assertTrue(ElementCatalog.fileName("tabler/outline/x.svg").endsWith(".png"))
        assertTrue(ElementCatalog.fileName("noto/1f525/lottie.json").endsWith(".json"))
        val style = c.stickerStyle(ElementCatalog.Item("a", "x.svg", "X", listOf("s"), a = 2f))
        assertEquals("a/x.svg", style.sticker)
        assertTrue(style.stickerTint && style.isPicture && !style.isLogo)
        assertEquals(2f, style.logoAspect)
    }

    @Test fun searchIgnoresTashkeelAndCase() {
        val hits = builtin.search("فانوس")
        assertTrue(hits.any { it.p.startsWith("lantern") })
        assertTrue(builtin.search("FIRE").isNotEmpty())
        assertTrue(builtin.search("  ").isEmpty())
    }

    @Test fun onlineCatalogWinsAndMerges() {
        val src = ElementCatalog.Source("a", "A", "x", "MIT", base = "https://old/")
        val local = ElementCatalog(
            sources = listOf(src), sections = listOf(ElementCatalog.Section("s", "S")),
            elements = listOf(ElementCatalog.Item("a", "1.svg", "One", listOf("s"))),
        )
        val online = ElementCatalog(
            version = 2, sources = listOf(src.copy(base = "https://new/")),
            elements = listOf(ElementCatalog.Item("a", "2.svg", "Two", listOf("s")), ElementCatalog.Item("a", "1.svg", "One!", listOf("s"))),
        )
        val m = local.mergedWith(online)
        assertEquals("https://new/1.svg", m.url("a/1.svg"))
        assertEquals(listOf("Two", "One!"), m.elements.map { it.n })
        assertNotNull(m.sections.firstOrNull { it.id == "s" })
        assertEquals(2, m.version)
    }

    @Test fun oldProjectsWithoutStickerFieldsStillLoad() {
        val style = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString(TitleStyle.serializer(), """{"text":"Hi"}""")
        assertNull(style.sticker)
        assertFalse(style.isPicture)
    }
}
