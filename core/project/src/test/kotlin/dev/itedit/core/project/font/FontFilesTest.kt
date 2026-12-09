package dev.itedit.core.project.font

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.test.assertFailsWith

class FontFilesTest {

    private fun res(name: String): ByteArray = javaClass.getResourceAsStream("/fonts/$name")!!.readBytes()

    @Test fun `reads names and detects Arabic for an Arabic font that also has Latin`() {
        val info = FontFiles.info(res("cairo.ttf"))
        assertEquals("Cairo", info.family)
        assertEquals("Regular", info.style)
        assertEquals(FontScript.ARABIC, info.script)
        assertTrue(FontScript.LATIN !in info.scripts) // subset has only "Hello", not "World"
    }

    @Test fun `Latin font gets the Latin sample`() {
        val info = FontFiles.info(res("roboto.ttf"))
        assertEquals("Roboto", info.family)
        assertEquals(FontScript.LATIN, info.script)
    }

    @Test fun `plain TrueType and CFF fonts pass through unchanged`() {
        assertEquals(FontFormat.TRUETYPE, FontFiles.format(res("cairo.ttf")))
        assertArrayEquals(res("cairo.ttf"), FontFiles.faces(res("cairo.ttf")).single())
        val otf = FontFiles.faces(res("tiny.otf")).single()
        assertEquals(FontFormat.OPENTYPE_CFF, FontFiles.format(otf))
        val info = FontFiles.info(otf)
        assertEquals("Tiny Cff" to "Bold", info.family to info.style)
        assertTrue(info.isCff)
        assertEquals(null, info.script) // only A and B
    }

    @Test fun `collection splits into standalone faces`() {
        val faces = FontFiles.faces(res("pair.ttc"))
        assertEquals(listOf("Cairo", "Roboto"), faces.map { FontFiles.info(it).family })
        // Each face is a valid sfnt with the same tables as the original file.
        val (_, original) = Sfnt.tables(res("roboto.ttf"))
        val (_, split) = Sfnt.tables(faces[1])
        assertEquals(original.keys, split.keys)
        original.forEach { (tag, data) -> if (tag != "head") assertArrayEquals(tag, data, split[tag]) }
    }

    @Test fun `WOFF decodes to the original tables`() {
        val face = FontFiles.faces(res("cairo.woff")).single()
        val (_, original) = Sfnt.tables(res("cairo.ttf"))
        val (_, decoded) = Sfnt.tables(face)
        assertEquals(original.keys, decoded.keys)
        // fontTools rewrote head and name when it made the fixture, so those are compared by meaning.
        original.forEach { (tag, data) -> if (tag != "head" && tag != "name") assertArrayEquals(tag, data, decoded[tag]) }
        assertEquals(FontFiles.info(res("cairo.ttf")), FontFiles.info(face))
    }

    @Test fun `WOFF2 rebuilds glyf, loca and hmtx`() {
        for (file in listOf("cairo.woff2", "cairo-hmtx.woff2")) {
            val face = FontFiles.faces(res(file)).single()
            assertEquals(FontScript.ARABIC, FontFiles.info(face).script)
            checkGlyphs(face, file)
        }
    }

    @Test fun `sfnt checksums are consistent`() {
        val face = FontFiles.faces(res("cairo.woff2")).single()
        assertEquals(0xB1B0AFBAL, Sfnt.checksum(face))
    }

    @Test fun `non-fonts are rejected with a readable reason`() {
        val e = assertFailsWith<FontFormatException> { FontFiles.faces("hello, this is a text file".toByteArray()) }
        assertTrue(e.message!!.contains(".woff2"))
        assertFailsWith<FontFormatException> { FontFiles.faces(res("cairo.ttf").copyOf(200)) }
    }

    /** Compares rebuilt outlines and metrics with what fontTools read from the source TTF (cairo-glyphs.json). */
    private fun checkGlyphs(face: ByteArray, file: String) {
        val expected = Json.parseToJsonElement(String(res("cairo-glyphs.json"))).jsonObject
        val glyphs = expected["glyphs"]!!.jsonArray
        val (_, tables) = Sfnt.tables(face)
        val glyf = Bytes(tables.getValue("glyf"))
        val loca = Bytes(tables.getValue("loca"))
        val long = Bytes(tables.getValue("head")).i16(50) == 1
        fun offset(i: Int) = if (long) loca.u32(i * 4).toInt() else loca.u16(i * 2) * 2
        glyphs.forEachIndexed { i, g ->
            val e = g.jsonObject
            val n = e["n"]!!.jsonPrimitive.int
            val at = offset(i)
            if (n == 0) { assertEquals("$file glyph $i empty", at, offset(i + 1)); return@forEachIndexed }
            assertEquals("$file glyph $i contours", n, glyf.i16(at))
            assertEquals("$file glyph $i bbox", ints(e["bbox"]), List(4) { glyf.i16(at + 2 + it * 2) })
            if (n < 0) return@forEachIndexed
            val ends = List(n) { glyf.u16(at + 10 + it * 2) }
            assertEquals(ints(e["ends"]), ends)
            val instrAt = at + 10 + n * 2
            val instrLen = glyf.u16(instrAt)
            assertEquals(e["instr"]!!.jsonPrimitive.int, instrLen)
            assertEquals("$file glyph $i points", (e["pts"] as JsonArray).map { ints(it) }, points(glyf, instrAt + 2 + instrLen, ends.last() + 1))
        }
        val hmtx = Bytes(tables.getValue("hmtx"))
        val numMetrics = Bytes(tables.getValue("hhea")).u16(34)
        expected["hmtx"]!!.jsonArray.forEachIndexed { i, m ->
            val (adv, lsb) = ints(m)
            if (i < numMetrics) {
                assertEquals("$file advance $i", adv, hmtx.u16(i * 4))
                assertEquals("$file lsb $i", lsb, hmtx.i16(i * 4 + 2))
            } else {
                assertEquals("$file lsb $i", lsb, hmtx.i16(numMetrics * 4 + (i - numMetrics) * 2))
            }
        }
    }

    private fun ints(e: kotlinx.serialization.json.JsonElement?): List<Int> = e!!.jsonArray.map { it.jsonPrimitive.int }

    /** Decodes TrueType simple-glyph flags and deltas into absolute points. */
    private fun points(b: Bytes, start: Int, count: Int): List<List<Int>> {
        b.pos = start
        val flags = ArrayList<Int>()
        while (flags.size < count) {
            val f = b.u8()
            flags += f
            if (f and 8 != 0) repeat(b.u8()) { flags += f }
        }
        fun axis(short: Int, same: Int): List<Int> {
            var v = 0
            return flags.map { f ->
                v += when {
                    f and short != 0 -> b.u8().let { if (f and same != 0) it else -it }
                    f and same != 0 -> 0
                    else -> b.i16()
                }
                v
            }
        }
        val xs = axis(0x02, 0x10)
        val ys = axis(0x04, 0x20)
        return xs.indices.map { listOf(xs[it], ys[it]) }
    }

}
