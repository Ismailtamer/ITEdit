package dev.itedit.core.project.font

import org.brotli.dec.BrotliInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/** WOFF 1.0 to sfnt: each table is zlib-compressed on its own (W3C WOFF spec). */
internal object Woff {
    fun decode(bytes: ByteArray): ByteArray {
        val b = Bytes(bytes)
        val flavor = b.u32(4)
        val count = b.u16(12)
        val tables = LinkedHashMap<String, ByteArray>()
        for (i in 0 until count) {
            val rec = 44 + i * 20
            val offset = b.u32(rec + 4).toInt()
            val compLength = b.u32(rec + 8).toInt()
            val origLength = b.u32(rec + 12).toInt()
            if (origLength !in 0..MAX_TABLE_BYTES) throw FontFormatException("WOFF table is too large")
            val raw = b.slice(offset, compLength)
            tables[b.tag(rec)] = if (compLength < origLength) inflate(raw, origLength) else raw
        }
        return Sfnt.write(flavor, tables)
    }

    const val MAX_TABLE_BYTES = 64 * 1024 * 1024

    private fun inflate(data: ByteArray, size: Int): ByteArray {
        val inflater = Inflater()
        try {
            inflater.setInput(data)
            val out = ByteArray(size)
            var n = 0
            while (n < size && !inflater.finished()) {
                val got = inflater.inflate(out, n, size - n)
                if (got == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                n += got
            }
            if (n != size) throw FontFormatException("WOFF table does not decompress to its stated size")
            return out
        } finally {
            inflater.end()
        }
    }
}

/**
 * WOFF 2.0 to sfnt (W3C WOFF2 spec): one Brotli stream holding every table, with `glyf`/`loca` and optionally
 * `hmtx` stored in a transformed form that is rebuilt here. A WOFF2 collection yields one font per face.
 */
internal object Woff2 {

    private val KNOWN_TAGS = listOf(
        "cmap", "head", "hhea", "hmtx", "maxp", "name", "OS/2", "post", "cvt ", "fpgm", "glyf", "loca", "prep",
        "CFF ", "VORG", "EBDT", "EBLC", "gasp", "hdmx", "kern", "LTSH", "PCLT", "VDMX", "vhea", "vmtx", "BASE",
        "GDEF", "GPOS", "GSUB", "EBSC", "JSTF", "MATH", "CBDT", "CBLC", "COLR", "CPAL", "SVG ", "sbix", "acnt",
        "avar", "bdat", "bloc", "bsln", "cvar", "fdsc", "feat", "fmtx", "fvar", "gvar", "hsty", "just", "lcar",
        "mort", "morx", "opbd", "prop", "trak", "Zapf", "Silf", "Glat", "Gloc", "Feat", "Sill",
    )

    private class Entry(val tag: String, val transformed: Boolean, val origLength: Int, val streamLength: Int) {
        var data: ByteArray = ByteArray(0)
    }

    fun decode(bytes: ByteArray): List<ByteArray> {
        val b = Bytes(bytes, 0)
        b.u32() // signature
        val flavor = b.u32()
        b.u32() // length
        val count = b.u16()
        b.u16() // reserved
        b.u32() // totalSfntSize
        val compressedSize = b.u32().toInt()
        b.pos = 48
        val entries = List(count) {
            val flags = b.u8()
            val tag = if (flags and 0x3f == 0x3f) b.tag() else KNOWN_TAGS.getOrNull(flags and 0x3f)
                ?: throw FontFormatException("Unknown WOFF2 table")
            val version = flags shr 6 and 3
            val origLength = base128(b)
            val transformed = if (tag == "glyf" || tag == "loca") version == 0 else version != 0
            val streamLength = if (transformed) base128(b) else origLength
            Entry(tag, transformed, origLength, streamLength)
        }
        // Collections list, per face, which shared tables it uses.
        val faces: List<Pair<Long, List<Int>>> = if (flavor == 0x74746366L) { // 'ttcf'
            b.u32()
            List(u255(b)) {
                val n = u255(b)
                val faceFlavor = b.u32()
                faceFlavor to List(n) { u255(b) }
            }
        } else {
            listOf(flavor to entries.indices.toList())
        }
        val expected = entries.sumOf { it.streamLength.toLong() }
        if (expected > Woff.MAX_TABLE_BYTES) throw FontFormatException("WOFF2 font is too large")
        if (b.pos + compressedSize > bytes.size || compressedSize < 0) throw FontFormatException("WOFF2 data is truncated")
        val stream = BrotliInputStream(bytes.inputStream(b.pos, compressedSize)).use { input ->
            // Never decompress more than the directory promises (guards against Brotli bombs).
            val out = ByteArray(expected.toInt())
            var n = 0
            while (n < out.size) {
                val got = input.read(out, n, out.size - n)
                if (got < 0) break
                n += got
            }
            out.copyOf(n)
        }
        var at = 0
        for (e in entries) {
            if (at + e.streamLength > stream.size) throw FontFormatException("WOFF2 data is truncated")
            e.data = stream.copyOfRange(at, at + e.streamLength)
            at += e.streamLength
        }
        return faces.map { (faceFlavor, indices) -> face(faceFlavor, indices.map { entries.getOrNull(it) ?: throw FontFormatException("Bad WOFF2 collection") }) }
    }

    private fun face(flavor: Long, entries: List<Entry>): ByteArray {
        val tables = LinkedHashMap<String, ByteArray>()
        val glyf = entries.firstOrNull { it.tag == "glyf" }
        if (glyf != null && glyf.transformed) {
            val (glyfData, locaData) = GlyfTransform.rebuild(glyf.data)
            tables["glyf"] = glyfData
            tables["loca"] = locaData
        }
        for (e in entries) if (e.tag !in tables && !(e.transformed && e.tag == "hmtx")) tables[e.tag] = e.data
        entries.firstOrNull { it.tag == "hmtx" && it.transformed }?.let { tables["hmtx"] = rebuildHmtx(it.data, tables) }
        return Sfnt.write(flavor, tables)
    }

    /** Transformed `hmtx`: advance widths, with side bearings optionally left out because they equal each glyph's xMin. */
    private fun rebuildHmtx(data: ByteArray, tables: Map<String, ByteArray>): ByteArray {
        val numGlyphs = Bytes(tables["maxp"] ?: throw FontFormatException("WOFF2 font has no maxp")).u16(4)
        val numMetrics = Bytes(tables["hhea"] ?: throw FontFormatException("WOFF2 font has no hhea")).u16(34)
        val xMins = glyphXMins(tables, numGlyphs)
        val b = Bytes(data)
        val flags = b.u8()
        val advances = IntArray(numMetrics) { b.u16() }
        val lsbs = IntArray(numGlyphs)
        for (i in 0 until numMetrics) lsbs[i] = if (flags and 1 == 0) b.i16() else xMins[i]
        for (i in numMetrics until numGlyphs) lsbs[i] = if (flags and 2 == 0) b.i16() else xMins[i]
        val out = ByteArrayOutputStream()
        for (i in 0 until numGlyphs) {
            if (i < numMetrics) out.u16(advances[i])
            out.u16(lsbs[i] and 0xffff)
        }
        return out.toByteArray()
    }

    private fun glyphXMins(tables: Map<String, ByteArray>, numGlyphs: Int): IntArray {
        val glyf = Bytes(tables["glyf"] ?: return IntArray(numGlyphs))
        val loca = Bytes(tables["loca"] ?: return IntArray(numGlyphs))
        val long = Bytes(tables.getValue("head")).i16(50) == 1
        fun offset(i: Int) = if (long) loca.u32(i * 4).toInt() else loca.u16(i * 2) * 2
        return IntArray(numGlyphs) { i -> if (offset(i + 1) > offset(i)) glyf.i16(offset(i) + 2) else 0 }
    }

    fun base128(b: Bytes): Int {
        var value = 0L
        for (i in 0 until 5) {
            val byte = b.u8()
            if (i == 0 && byte == 0x80) throw FontFormatException("Bad WOFF2 number")
            value = (value shl 7) or (byte and 0x7f).toLong()
            if (value > Int.MAX_VALUE) throw FontFormatException("Bad WOFF2 number")
            if (byte and 0x80 == 0) return value.toInt()
        }
        throw FontFormatException("Bad WOFF2 number")
    }

    fun u255(b: Bytes): Int = when (val code = b.u8()) {
        253 -> b.u16()
        255 -> b.u8() + 253
        254 -> b.u8() + 506
        else -> code
    }
}

/** Rebuilds TrueType `glyf` and `loca` from the WOFF2 transformed glyf table (WOFF2 spec section 5). */
internal object GlyfTransform {

    fun rebuild(data: ByteArray): Pair<ByteArray, ByteArray> {
        val h = Bytes(data)
        val options = h.u16(2)
        val numGlyphs = h.u16(4)
        val longLoca = h.u16(6) == 1
        val sizes = IntArray(7) { h.u32(8 + it * 4).toInt() }
        var start = 36
        val streams = sizes.map { size -> Bytes(h.slice(start, size)).also { start += size } }
        val nContours = streams[0]
        val nPoints = streams[1]
        val flagStream = streams[2]
        val glyphStream = streams[3]
        val compositeStream = streams[4]
        val bboxStream = streams[5]
        val instrStream = streams[6]
        val overlap = if (options and 1 != 0) h.slice(start, (numGlyphs + 7) / 8) else null
        val bboxBitmap = bboxStream.bytes(4 * ((numGlyphs + 31) / 32))
        fun bit(map: ByteArray, i: Int) = map[i shr 3].toInt() and (0x80 shr (i and 7)) != 0

        val glyf = ByteArrayOutputStream()
        val offsets = IntArray(numGlyphs + 1)
        for (i in 0 until numGlyphs) {
            offsets[i] = glyf.size()
            val contours = nContours.i16()
            val explicitBox = bit(bboxBitmap, i)
            when {
                contours == 0 -> if (explicitBox) throw FontFormatException("Empty WOFF2 glyph with a box")
                contours < 0 -> {
                    if (!explicitBox) throw FontFormatException("WOFF2 composite glyph without a box")
                    val box = IntArray(4) { bboxStream.i16() }
                    val (parts, hasInstructions) = composite(compositeStream)
                    glyf.u16(0xffff); box.forEach { glyf.u16(it and 0xffff) }
                    glyf.write(parts)
                    if (hasInstructions) {
                        val len = Woff2.u255(glyphStream)
                        glyf.u16(len); glyf.write(instrStream.bytes(len))
                    }
                }
                else -> simple(contours, nPoints, flagStream, glyphStream, instrStream, bboxStream, explicitBox,
                    overlap != null && bit(overlap, i), glyf)
            }
            while (glyf.size() % 4 != 0) glyf.write(0)
        }
        offsets[numGlyphs] = glyf.size()
        val loca = ByteArrayOutputStream()
        for (o in offsets) if (longLoca) loca.u32(o.toLong()) else loca.u16(o / 2)
        return glyf.toByteArray() to loca.toByteArray()
    }

    private fun composite(stream: Bytes): Pair<ByteArray, Boolean> {
        val start = stream.pos
        var instructions = false
        do {
            val flags = stream.u16()
            stream.u16() // glyph index
            instructions = instructions || flags and 0x0100 != 0
            stream.pos += if (flags and 0x0001 != 0) 4 else 2
            stream.pos += when {
                flags and 0x0008 != 0 -> 2
                flags and 0x0040 != 0 -> 4
                flags and 0x0080 != 0 -> 8
                else -> 0
            }
        } while (flags and 0x0020 != 0)
        return stream.slice(start, stream.pos - start) to instructions
    }

    @Suppress("LongParameterList")
    private fun simple(
        contours: Int, nPoints: Bytes, flagStream: Bytes, glyphStream: Bytes, instrStream: Bytes,
        bboxStream: Bytes, explicitBox: Boolean, overlap: Boolean, out: ByteArrayOutputStream,
    ) {
        val ends = IntArray(contours)
        var total = 0
        for (c in 0 until contours) { total += Woff2.u255(nPoints); ends[c] = total - 1 }
        // Each point needs a flag byte, so this bounds the arrays below by the input size.
        if (total > flagStream.data.size - flagStream.pos) throw FontFormatException("WOFF2 glyph data is damaged")
        val xs = IntArray(total)
        val ys = IntArray(total)
        val onCurve = BooleanArray(total)
        var x = 0
        var y = 0
        for (p in 0 until total) {
            val raw = flagStream.u8()
            onCurve[p] = raw and 0x80 == 0
            val f = raw and 0x7f
            fun sign(bit: Int, v: Int) = if (bit and 1 != 0) v else -v
            val dx: Int
            val dy: Int
            when {
                f < 10 -> { dx = 0; dy = sign(f, ((f and 14) shl 7) + glyphStream.u8()) }
                f < 20 -> { dx = sign(f, (((f - 10) and 14) shl 7) + glyphStream.u8()); dy = 0 }
                f < 84 -> {
                    val b0 = f - 20
                    val b1 = glyphStream.u8()
                    dx = sign(f, 1 + (b0 and 0x30) + (b1 shr 4))
                    dy = sign(f shr 1, 1 + ((b0 and 0x0c) shl 2) + (b1 and 0x0f))
                }
                f < 120 -> {
                    val b0 = f - 84
                    dx = sign(f, 1 + ((b0 / 12) shl 8) + glyphStream.u8())
                    dy = sign(f shr 1, 1 + (((b0 % 12) shr 2) shl 8) + glyphStream.u8())
                }
                f < 124 -> {
                    val b1 = glyphStream.u8()
                    val b2 = glyphStream.u8()
                    dx = sign(f, (b1 shl 4) + (b2 shr 4))
                    dy = sign(f shr 1, ((b2 and 0x0f) shl 8) + glyphStream.u8())
                }
                else -> {
                    dx = sign(f, glyphStream.u16())
                    dy = sign(f shr 1, glyphStream.u16())
                }
            }
            x += dx; y += dy
            xs[p] = x; ys[p] = y
        }
        val instrLen = Woff2.u255(glyphStream)
        val instructions = instrStream.bytes(instrLen)
        val box = if (explicitBox) IntArray(4) { bboxStream.i16() }
        else intArrayOf(xs.minOrNull() ?: 0, ys.minOrNull() ?: 0, xs.maxOrNull() ?: 0, ys.maxOrNull() ?: 0)

        out.u16(contours); box.forEach { out.u16(it and 0xffff) }
        ends.forEach { out.u16(it) }
        out.u16(instrLen); out.write(instructions)
        // Re-encode points in the plain TrueType form: one flag per point, short/long/same deltas.
        val flags = ByteArrayOutputStream()
        val xOut = ByteArrayOutputStream()
        val yOut = ByteArrayOutputStream()
        var px = 0
        var py = 0
        for (p in 0 until total) {
            var flag = if (onCurve[p]) 0x01 else 0
            if (p == 0 && overlap) flag = flag or 0x40
            val dx = xs[p] - px
            val dy = ys[p] - py
            flag = flag or coord(dx, xOut, short = 0x02, same = 0x10)
            flag = flag or coord(dy, yOut, short = 0x04, same = 0x20)
            flags.write(flag)
            px = xs[p]; py = ys[p]
        }
        out.write(flags.toByteArray()); out.write(xOut.toByteArray()); out.write(yOut.toByteArray())
    }

    private fun coord(d: Int, out: ByteArrayOutputStream, short: Int, same: Int): Int = when {
        d == 0 -> same
        d in -255..255 -> { out.write(kotlin.math.abs(d)); short or (if (d > 0) same else 0) }
        else -> { out.u16(d and 0xffff); 0 }
    }
}
