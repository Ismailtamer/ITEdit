package dev.itedit.core.project.font

import java.io.ByteArrayOutputStream

/** Thrown for files that are not fonts, or fonts too damaged to read. */
class FontFormatException(message: String) : Exception(message)

/** Big-endian reads over a byte array, bounds-checked so a broken file fails with [FontFormatException]. */
internal class Bytes(val data: ByteArray, var pos: Int = 0) {
    private fun need(n: Int, at: Int) {
        if (at < 0 || at + n > data.size) throw FontFormatException("Font file is truncated")
    }

    fun u8(at: Int): Int { need(1, at); return data[at].toInt() and 0xff }
    fun u16(at: Int): Int = (u8(at) shl 8) or u8(at + 1)
    fun i16(at: Int): Int = u16(at).toShort().toInt()
    fun u32(at: Int): Long = (u16(at).toLong() shl 16) or u16(at + 2).toLong()
    fun tag(at: Int): String { need(4, at); return String(data, at, 4, Charsets.ISO_8859_1) }
    fun slice(at: Int, length: Int): ByteArray { need(length, at); return data.copyOfRange(at, at + length) }

    fun u8(): Int = u8(pos).also { pos += 1 }
    fun u16(): Int = u16(pos).also { pos += 2 }
    fun i16(): Int = i16(pos).also { pos += 2 }
    fun u32(): Long = u32(pos).also { pos += 4 }
    fun tag(): String = tag(pos).also { pos += 4 }
    fun bytes(length: Int): ByteArray = slice(pos, length).also { pos += length }
}

/** Table directory reading and writing for plain TrueType / OpenType (sfnt) fonts. */
internal object Sfnt {

    const val TRUETYPE = 0x00010000L
    const val CFF = 0x4F54544FL // 'OTTO'

    /** Tables of the face whose offset table starts at [dirOffset]. Offsets in a collection are file-relative. */
    fun tables(bytes: ByteArray, dirOffset: Int = 0): Pair<Long, Map<String, ByteArray>> {
        val b = Bytes(bytes)
        val flavor = b.u32(dirOffset)
        val count = b.u16(dirOffset + 4)
        val tables = LinkedHashMap<String, ByteArray>()
        for (i in 0 until count) {
            val rec = dirOffset + 12 + i * 16
            val offset = b.u32(rec + 8)
            val length = b.u32(rec + 12)
            if (offset + length > bytes.size) throw FontFormatException("Font table ${b.tag(rec)} is out of range")
            tables[b.tag(rec)] = b.slice(offset.toInt(), length.toInt())
        }
        return flavor to tables
    }

    /** A standalone font file: tables sorted by tag, 4-byte aligned, checksums and head.checkSumAdjustment set. */
    fun write(flavor: Long, tables: Map<String, ByteArray>): ByteArray {
        val sorted = tables.toSortedMap() // tags are ASCII, so String order is byte order
        val n = sorted.size
        var pow = 1
        var log = 0
        while (pow * 2 <= n) { pow *= 2; log++ }
        val out = ByteArrayOutputStream()
        val header = ByteArrayOutputStream()
        header.u32(flavor); header.u16(n); header.u16(pow * 16); header.u16(log); header.u16(n * 16 - pow * 16)
        var offset = 12 + n * 16
        val body = ByteArrayOutputStream()
        var headAt = -1
        for ((tag, data) in sorted) {
            val table = if (tag == "head" && data.size >= 12) data.copyOf().also { zero(it, 8) } else data
            if (tag == "head") headAt = offset
            header.write(tag.toByteArray(Charsets.ISO_8859_1))
            header.u32(checksum(table)); header.u32(offset.toLong()); header.u32(table.size.toLong())
            body.write(table)
            val pad = (4 - table.size % 4) % 4
            repeat(pad) { body.write(0) }
            offset += table.size + pad
        }
        out.write(header.toByteArray())
        out.write(body.toByteArray())
        val font = out.toByteArray()
        if (headAt >= 0 && tables.getValue("head").size >= 12) {
            val adjust = (0xB1B0AFBAL - checksum(font)) and 0xffffffffL
            put32(font, headAt + 8, adjust)
        }
        return font
    }

    fun checksum(data: ByteArray): Long {
        var sum = 0L
        var i = 0
        while (i < data.size) {
            var word = 0L
            for (k in 0 until 4) word = (word shl 8) or (if (i + k < data.size) (data[i + k].toLong() and 0xff) else 0L)
            sum = (sum + word) and 0xffffffffL
            i += 4
        }
        return sum
    }

    private fun zero(data: ByteArray, at: Int) { for (k in 0 until 4) data[at + k] = 0 }

    fun put32(data: ByteArray, at: Int, v: Long) {
        for (k in 0 until 4) data[at + k] = (v shr (24 - 8 * k)).toByte()
    }
}

internal fun ByteArrayOutputStream.u16(v: Int) { write(v shr 8 and 0xff); write(v and 0xff) }
internal fun ByteArrayOutputStream.u32(v: Long) { u16((v shr 16).toInt() and 0xffff); u16(v.toInt() and 0xffff) }
