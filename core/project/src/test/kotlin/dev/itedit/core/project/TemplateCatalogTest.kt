package dev.itedit.core.project

import dev.itedit.core.project.TemplateCatalog.Entry
import dev.itedit.core.project.TemplateCatalog.Sort
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TemplateCatalogTest {
    private fun e(id: String, pop: Int, added: String, license: String = "CC0-1.0", tags: List<String> = emptyList()) =
        Entry(id, id.replaceFirstChar(Char::uppercase), "ITEdit", license, url = "https://x/$id.zip", popularity = pop, added = added, tags = tags)

    private val catalog = TemplateCatalog(templates = listOf(
        e("beta", 5, "2026-01-02", tags = listOf("intro")), e("alpha", 9, "2026-03-01"), e("gamma", 9, "2025-12-31"),
        e("nc", 99, "2026-05-01", license = "CC BY-NC 4.0"), e("http", 1, "2026-01-01").copy(url = "http://x/a.zip"),
    ))

    @Test fun sortsByPopularityNewestOldestAndName() {
        assertEquals(listOf("alpha", "gamma", "beta"), catalog.arrange("", Sort.POPULAR).map { it.id })
        assertEquals(listOf("alpha", "beta", "gamma"), catalog.arrange("", Sort.NEWEST).map { it.id })
        assertEquals(listOf("gamma", "beta", "alpha"), catalog.arrange("", Sort.OLDEST).map { it.id })
        assertEquals(listOf("alpha", "beta", "gamma"), catalog.arrange("", Sort.NAME).map { it.id })
    }

    @Test fun neverListsNonOpenLicencesOrInsecureLinks() {
        assertFalse(catalog.arrange("", Sort.POPULAR).any { it.id == "nc" || it.id == "http" })
        assertTrue(TemplateCatalog.isOpen("CC BY 4.0") && TemplateCatalog.isOpen("MIT") && TemplateCatalog.isOpen("CC0-1.0"))
        assertFalse(TemplateCatalog.isOpen("CC BY-ND 4.0") || TemplateCatalog.isOpen("All rights reserved"))
    }

    @Test fun searchesNameAndTags() {
        assertEquals(listOf("beta"), catalog.arrange("INTRO", Sort.NAME).map { it.id })
        assertEquals(listOf("alpha"), catalog.arrange("alp", Sort.NAME).map { it.id })
    }

    @Test fun onlineEntriesReplaceSameId() {
        val merged = catalog.mergedWith(TemplateCatalog(templates = listOf(e("alpha", 1, "2026-09-09"), e("new", 2, "2026-09-10"))))
        assertEquals(1, merged.templates.first { it.id == "alpha" }.popularity)
        assertEquals(6, merged.templates.size)
    }

    /** The published catalog parses, every entry is open and its archive exists, is a real archive and has titles. */
    @Test fun publishedCatalogIsConsistent() {
        val dir = File("../../catalog/templates")
        val published = TemplateCatalog.parse(File(dir, "templates.json").readText())
        assertTrue(published.templates.size >= 5)
        assertEquals(published.templates.size, published.templates.map { it.id }.toSet().size)
        for (t in published.templates) {
            assertTrue(TemplateCatalog.isOpen(t.license), t.id)
            assertTrue(t.url.endsWith("/${t.id}${ProjectArchive.EXTENSION}"), t.id)
            val bytes = File(dir, t.id + ProjectArchive.EXTENSION).readBytes()
            val doc = ProjectArchive.read(ByteArrayInputStream(bytes), "x") { error("no media expected") }
            assertTrue(doc.titles.isNotEmpty(), t.id)
            assertTrue(doc.danglingMediaIds().isEmpty(), t.id)
        }
    }

    /** Rebuild the starter packs: `ITEDIT_GENERATE_TEMPLATES=1 ./gradlew :core:project:test --tests '*TemplateCatalogTest*'`. */
    @Test fun generateStarterPacks() {
        if (System.getenv("ITEDIT_GENERATE_TEMPLATES") != "1") return
        val builtin = ElementCatalog.parse(File("../../feature/editor/src/main/assets/catalog/builtin.json").readText())
        val dir = File("../../catalog/templates").apply { mkdirs() }
        val base = "https://raw.githubusercontent.com/ismailtamer/itedit/main/catalog/templates/"
        val packs = listOf(
            Triple("creator-starter", "Creator starter", listOf("en-headline", "en-lower-third", "en-subscribe")) to (listOf("youtube", "intro", "outro") to 120),
            Triple("news-flash", "News flash", listOf("en-news", "en-lower-third", "en-impact")) to (listOf("news", "lower third") to 90),
            Triple("retro-neon", "Retro neon", listOf("en-retro", "en-neon", "en-comic")) to (listOf("retro", "neon", "fun") to 75),
            Triple("elegant-quotes", "Elegant quotes", listOf("en-elegant", "en-script", "en-handwritten")) to (listOf("quote", "wedding", "script") to 60),
            Triple("arabic-social", "Arabic social", listOf("ar-subscribe", "ar-follow", "ar-thanks", "ar-like")) to (listOf("arabic", "عربي", "social") to 110),
            Triple("arabic-occasions", "Arabic occasions", listOf("ar-ramadan", "ar-eid", "ar-jumuah", "ar-morning")) to (listOf("arabic", "عربي", "ramadan", "eid") to 85),
        )
        val dates = listOf("2026-12-01", "2026-12-05", "2026-12-09", "2026-12-13", "2026-12-17", "2026-12-21")
        val entries = packs.mapIndexed { i, (pack, meta) ->
            val (id, name, ids) = pack
            var n = 0
            var doc = ProjectDocument(id = "tpl-$id", name = name, createdAtMs = 0, modifiedAtMs = 0, timeline = dev.itedit.core.timeline.Timeline.empty())
            ids.forEachIndexed { k, tid ->
                val t = builtin.templates.first { it.id == tid }
                doc = Titles.add(doc, k * 3_000_000L, t.style, { "$id-${n++}" }).first
            }
            val out = ByteArrayOutputStream()
            ProjectArchive.write(doc, out, { null })
            File(dir, id + ProjectArchive.EXTENSION).writeBytes(out.toByteArray())
            Entry(id, name, "ITEdit", "CC0-1.0", "https://github.com/ismailtamer/itedit", base + id + ProjectArchive.EXTENSION,
                meta.first, meta.second, dates[i], out.size().toLong())
        }
        File(dir, "templates.json").writeText(TemplateCatalog.encode(TemplateCatalog(1, dates.last(), entries)) + "\n")
    }
}
