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
        assertTrue(published.templates.size >= 50)
        assertEquals(published.templates.size, published.templates.map { it.id }.toSet().size)
        for (t in published.templates) {
            assertTrue(TemplateCatalog.isOpen(t.license), t.id)
            assertTrue(t.url.endsWith("/${t.id}${ProjectArchive.EXTENSION}"), t.id)
            val bytes = File(dir, t.id + ProjectArchive.EXTENSION).readBytes()
            val doc = ProjectArchive.read(ByteArrayInputStream(bytes), "x") { name -> ByteArrayOutputStream() to name }
            assertTrue(doc.titles.isNotEmpty(), t.id)
            assertTrue(t.thumb.endsWith("/${t.id}.jpg") && File(dir, t.id + ".jpg").length() > 2_000, t.id)
            assertTrue(doc.danglingMediaIds().isEmpty(), t.id)
        }
    }

    /** Rebuild the packs and thumbnails (needs network for fonts): `ITEDIT_GENERATE_TEMPLATES=1 ./gradlew :core:project:test --tests '*TemplateCatalogTest*'`. */
    @Test fun generateStarterPacks() {
        if (System.getenv("ITEDIT_GENERATE_TEMPLATES") != "1") return
        System.setProperty("java.awt.headless", "true")
        val builtin = ElementCatalog.parse(File("../../feature/editor/src/main/assets/catalog/builtin.json").readText())
        val dir = File("../../catalog/templates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val cache = File(System.getProperty("java.io.tmpdir"), "itedit-fonts").apply { mkdirs() }
        val base = "https://raw.githubusercontent.com/ismailtamer/itedit/main/catalog/templates/"
        fun t(id: String) = builtin.templates.first { it.id == id }
        // Themed packs: id, name, template ids, tags.
        val themed = listOf(
            Triple("creator-starter", "Creator starter", listOf("en-headline", "en-lower-third", "en-subscribe")) to listOf("youtube", "intro", "outro"),
            Triple("news-flash", "News flash", listOf("en-news", "en-lower-third", "en-impact")) to listOf("news", "lower third"),
            Triple("arabic-social", "Arabic social", listOf("ar-subscribe", "ar-follow", "ar-thanks", "ar-like")) to listOf("arabic", "عربي", "social"),
            Triple("retro-neon", "Retro neon", listOf("en-retro", "en-neon", "en-comic")) to listOf("retro", "neon", "fun"),
            Triple("arabic-occasions", "Arabic occasions", listOf("ar-ramadan", "ar-eid", "ar-jumuah", "ar-morning")) to listOf("arabic", "عربي", "ramadan", "eid"),
            Triple("elegant-quotes", "Elegant quotes", listOf("en-elegant", "en-script", "en-handwritten")) to listOf("quote", "wedding", "script"),
            Triple("gaming-stream", "Gaming stream", listOf("en-gaming", "en-neon", "en-impact")) to listOf("gaming", "stream", "neon"),
            Triple("sale-promo", "Sale promo", listOf("en-sale", "en-impact", "en-subscribe")) to listOf("sale", "shop", "promo"),
            Triple("magazine-minimal", "Magazine minimal", listOf("en-minimal", "en-magazine", "en-lower-third")) to listOf("minimal", "magazine", "clean"),
            Triple("arabic-promo", "Arabic promo", listOf("ar-sale", "ar-offers", "ar-new", "ar-exclusive")) to listOf("arabic", "عربي", "sale", "shop"),
            Triple("arabic-news", "Arabic news", listOf("ar-breaking", "ar-lower-third", "ar-announcement", "ar-soon")) to listOf("arabic", "عربي", "news"),
            Triple("arabic-greetings", "Arabic greetings", listOf("ar-greetings", "ar-congrats", "ar-welcome", "ar-evening")) to listOf("arabic", "عربي", "greetings"),
            Triple("arabic-tips", "Arabic tips and quotes", listOf("ar-tip", "ar-quote", "ar-wait", "ar-hashtag")) to listOf("arabic", "عربي", "tips", "quote"),
            Triple("arabic-series", "Arabic series", listOf("ar-episode", "ar-soon", "ar-neon", "ar-basmala")) to listOf("arabic", "عربي", "series"),
        )
        data class Pack(val id: String, val name: String, val ids: List<String>, val tags: List<String>)
        val singles = builtin.templates.map { tpl ->
            val ar = tpl.sec == "arabic-text"
            Pack("${tpl.id}-title", tpl.name, listOf(tpl.id), if (ar) listOf("arabic", "عربي", "title") else listOf("english", "title", tpl.name.lowercase()))
        }
        val packs = themed.map { (p, tags) -> Pack(p.first, p.second, p.third, tags) } + singles
        val start = java.time.LocalDate.of(2026, 10, 1)
        val entries = packs.mapIndexed { i, p ->
            var n = 0
            var doc = ProjectDocument(id = "tpl-${p.id}", name = p.name, createdAtMs = 0, modifiedAtMs = 0, timeline = dev.itedit.core.timeline.Timeline.empty())
            val tpls = p.ids.map(::t)
            tpls.forEachIndexed { k, tpl -> doc = Titles.add(doc, k * 3_000_000L, tpl.style, { "${p.id}-${n++}" }).first }
            val out = ByteArrayOutputStream()
            ProjectArchive.write(doc, out, { null })
            File(dir, p.id + ProjectArchive.EXTENSION).writeBytes(out.toByteArray())
            TemplateThumbs.render(p.id, tpls.map { it.style to it.font }, cache, File(dir, p.id + ".jpg"))
            Entry(
                p.id, p.name, "ITEdit", "CC0-1.0", "https://github.com/ismailtamer/itedit", base + p.id + ProjectArchive.EXTENSION,
                base + p.id + ".jpg", p.tags, popularity = 300 - i * 4, added = start.plusDays((i * 80L) / packs.size).toString(), bytes = out.size().toLong(),
            )
        }
        File(dir, "templates.json").writeText(TemplateCatalog.encode(TemplateCatalog(1, entries.maxOf { it.added }, entries)) + "\n")
    }

    /** Every look pack opens as a 9:16 project with its placeholder photo, effects, particles and texts, and survives the archive. */
    @Test fun lookPacksRoundTrip() {
        val photo = LookTemplates.placeholderJpg()
        for (look in LookTemplates.ALL) {
            val doc = LookTemplates.document(look, LookTemplates.photoRef(photo.size))
            val out = ByteArrayOutputStream()
            ProjectArchive.write(doc, out, { ByteArrayInputStream(photo) })
            val back = ProjectArchive.read(ByteArrayInputStream(out.toByteArray()), "x") { n -> ByteArrayOutputStream() to n }
            assertEquals("PORTRAIT_9_16", back.outputAspect, look.id)
            assertTrue(back.danglingMediaIds().isEmpty(), look.id)
            assertEquals(1, back.titles.values.count { it.particles != null }, look.id)
            assertEquals(look.texts.size, back.titles.values.count { it.fontFamily != null && it.particles == null }, look.id)
            assertTrue(back.timeline.tracks.first().clips.single().effects.isNotEmpty(), look.id)
            assertTrue(back.media.single().bundledPath!!.startsWith("media/"), look.id)
        }
    }

    /** Adds the look packs to the published catalog without touching the other packs: `ITEDIT_GENERATE_LOOKS=1 ./gradlew :core:project:test --tests '*TemplateCatalogTest*'`. */
    @Test fun generateLookPacks() {
        if (System.getenv("ITEDIT_GENERATE_LOOKS") != "1") return
        System.setProperty("java.awt.headless", "true")
        val dir = File("../../catalog/templates")
        val cache = File(System.getProperty("java.io.tmpdir"), "itedit-fonts").apply { mkdirs() }
        val base = "https://raw.githubusercontent.com/ismailtamer/itedit/main/catalog/templates/"
        val photo = LookTemplates.placeholderJpg()
        val current = TemplateCatalog.parse(File(dir, "templates.json").readText())
        val added = LookTemplates.ALL.mapIndexed { i, look ->
            val out = ByteArrayOutputStream()
            ProjectArchive.write(LookTemplates.document(look, LookTemplates.photoRef(photo.size)), out, { ByteArrayInputStream(photo) })
            File(dir, look.id + ProjectArchive.EXTENSION).writeBytes(out.toByteArray())
            LookTemplates.thumbnail(look, cache, File(dir, look.id + ".jpg"))
            Entry(
                look.id, look.name, "ITEdit", "CC0-1.0", "https://github.com/ismailtamer/itedit", base + look.id + ProjectArchive.EXTENSION,
                base + look.id + ".jpg", look.tags + "photo", popularity = 400 - i * 5, added = "2027-01-02", bytes = out.size().toLong(),
            )
        }
        val kept = current.templates.filter { t -> added.none { it.id == t.id } }
        File(dir, "templates.json").writeText(TemplateCatalog.encode(TemplateCatalog(1, "2027-01-02", kept + added)) + "\n")
    }
}
