package dev.itedit.core.project.font

/** Container formats ITEdit accepts. Everything is turned into plain TrueType/OpenType faces before Android loads it. */
enum class FontFormat { TRUETYPE, OPENTYPE_CFF, COLLECTION, WOFF, WOFF2 }

/** What a single face says about itself: names from its `name` table and the scripts its `cmap` covers. */
data class FontFaceInfo(
    val family: String,
    val style: String,
    val script: FontScript?,
    val scripts: List<FontScript>,
    val isCff: Boolean,
)

/** Reads font files in any common format (TTF, OTF, TTC/OTC, WOFF, WOFF2). Pure JVM so it is unit-tested. */
object FontFiles {

    /** File extensions offered and accepted; the content decides, so a misnamed file still works. */
    val EXTENSIONS = setOf("ttf", "otf", "ttc", "otc", "woff", "woff2")

    fun format(bytes: ByteArray): FontFormat? {
        if (bytes.size < 12) return null
        return when (Bytes(bytes).u32(0)) {
            Sfnt.TRUETYPE, 0x74727565L -> FontFormat.TRUETYPE // 'true' is old Apple TrueType
            Sfnt.CFF -> FontFormat.OPENTYPE_CFF
            0x74746366L -> FontFormat.COLLECTION // 'ttcf'
            0x774F4646L -> FontFormat.WOFF // 'wOFF'
            0x774F4632L -> FontFormat.WOFF2 // 'wOF2'
            else -> null
        }
    }

    /** Every face in [bytes] as a standalone .ttf/.otf file. Throws [FontFormatException] for anything else. */
    fun faces(bytes: ByteArray): List<ByteArray> = when (format(bytes)) {
        FontFormat.TRUETYPE, FontFormat.OPENTYPE_CFF -> listOf(bytes)
        FontFormat.COLLECTION -> collection(bytes)
        FontFormat.WOFF -> listOf(Woff.decode(bytes))
        FontFormat.WOFF2 -> Woff2.decode(bytes)
        null -> throw FontFormatException(
            "Not a font file. Supported: ${EXTENSIONS.joinToString { ".$it" }}. Type 1 (.pfb) and bitmap fonts are not supported.",
        )
    }.also { list -> list.forEach(::info) } // validates each face

    private fun collection(bytes: ByteArray): List<ByteArray> {
        val b = Bytes(bytes)
        val count = b.u32(8).toInt()
        if (count !in 1..256) throw FontFormatException("Bad font collection")
        return List(count) { i ->
            val (flavor, tables) = Sfnt.tables(bytes, b.u32(12 + i * 4).toInt())
            Sfnt.write(flavor, tables)
        }
    }

    /** Names and script coverage of a single plain face (output of [faces]). */
    fun info(face: ByteArray): FontFaceInfo {
        val (flavor, tables) = Sfnt.tables(face)
        val name = tables["name"] ?: throw FontFormatException("Font has no name table")
        val names = names(name)
        val family = names[16] ?: names[1] ?: throw FontFormatException("Font has no family name")
        val style = names[17] ?: names[2] ?: "Regular"
        val covers = tables["cmap"]?.let(::cmap) ?: { _: Int -> false }
        val scripts = FontScript.coverage(covers)
        return FontFaceInfo(family.trim(), style.trim(), primary(scripts, family), scripts, flavor == Sfnt.CFF)
    }

    /** Pan-CJK fonts (Noto CJK, Source Han) cover Korean, Japanese and Chinese; the family name tells which it is for. */
    private fun primary(scripts: List<FontScript>, family: String): FontScript? {
        val cjk = listOf(FontScript.KOREAN, FontScript.JAPANESE, FontScript.CHINESE)
        if (!scripts.containsAll(cjk)) return scripts.firstOrNull()
        return when {
            Regex("""\b(KR|K|Korean)\b|Hangul""", RegexOption.IGNORE_CASE).containsMatchIn(family) -> FontScript.KOREAN
            Regex("""\b(JP|J|Japanese)\b""", RegexOption.IGNORE_CASE).containsMatchIn(family) -> FontScript.JAPANESE
            else -> FontScript.CHINESE
        }
    }

    /** nameID to string, preferring Windows English, then any Windows or Unicode record, then Mac Roman. */
    internal fun names(table: ByteArray): Map<Int, String> {
        val b = Bytes(table)
        val count = b.u16(2)
        val strings = b.u16(4)
        val best = HashMap<Int, Pair<Int, String>>()
        for (i in 0 until count) {
            val r = 6 + i * 12
            val platform = b.u16(r)
            val encoding = b.u16(r + 2)
            val language = b.u16(r + 4)
            val id = b.u16(r + 6)
            val length = b.u16(r + 8)
            val offset = b.u16(r + 10)
            val rank = when {
                platform == 3 && language == 0x409 -> 0
                platform == 3 || platform == 0 -> 1
                platform == 1 && encoding == 0 -> 2
                else -> continue
            }
            if ((best[id]?.first ?: Int.MAX_VALUE) <= rank) continue
            val raw = runCatching { b.slice(strings + offset, length) }.getOrNull() ?: continue
            val text = if (platform == 1) String(raw, Charsets.ISO_8859_1) else String(raw, Charsets.UTF_16BE)
            if (text.isNotBlank()) best[id] = rank to text
        }
        return best.mapValues { it.value.second }
    }

    /** Coverage test for the best Unicode subtable (format 12 or 4). */
    internal fun cmap(table: ByteArray): (Int) -> Boolean {
        val b = Bytes(table)
        val count = b.u16(2)
        var best: Pair<Int, Int>? = null // rank to offset
        for (i in 0 until count) {
            val platform = b.u16(4 + i * 8)
            val encoding = b.u16(6 + i * 8)
            val offset = b.u32(8 + i * 8).toInt()
            val format = runCatching { b.u16(offset) }.getOrNull() ?: continue
            val rank = when {
                format == 12 && (platform == 3 && encoding == 10 || platform == 0) -> 0
                format == 4 && (platform == 3 && encoding == 1 || platform == 0) -> 1
                format == 4 && platform == 3 && encoding == 0 -> 2 // symbol fonts
                else -> continue
            }
            if (best == null || rank < best.first) best = rank to offset
        }
        val offset = best?.second ?: return { false }
        return if (b.u16(offset) == 12) format12(b, offset) else format4(b, offset)
    }

    private fun format12(b: Bytes, at: Int): (Int) -> Boolean {
        val groups = b.u32(at + 12)
        if (groups > (b.data.size - at - 16) / 12) throw FontFormatException("Font cmap is damaged")
        val n = groups.toInt()
        val starts = LongArray(n) { b.u32(at + 16 + it * 12) }
        val ends = LongArray(n) { b.u32(at + 20 + it * 12) }
        val glyphs = LongArray(n) { b.u32(at + 24 + it * 12) }
        return { cp ->
            val c = cp.toLong()
            var lo = 0
            var hi = n - 1
            var hit = false
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                when {
                    c < starts[mid] -> hi = mid - 1
                    c > ends[mid] -> lo = mid + 1
                    else -> { hit = glyphs[mid] + (c - starts[mid]) != 0L; break }
                }
            }
            hit
        }
    }

    private fun format4(b: Bytes, at: Int): (Int) -> Boolean {
        val segs = b.u16(at + 6) / 2
        val endAt = at + 14
        val startAt = endAt + segs * 2 + 2
        val deltaAt = startAt + segs * 2
        val rangeAt = deltaAt + segs * 2
        return { cp ->
            var glyph = 0
            if (cp <= 0xffff) {
                for (s in 0 until segs) {
                    if (cp > b.u16(endAt + s * 2)) continue
                    val start = b.u16(startAt + s * 2)
                    if (cp < start) break
                    val delta = b.u16(deltaAt + s * 2)
                    val range = b.u16(rangeAt + s * 2)
                    glyph = if (range == 0) {
                        (cp + delta) and 0xffff
                    } else {
                        val g = runCatching { b.u16(rangeAt + s * 2 + range + (cp - start) * 2) }.getOrDefault(0)
                        if (g == 0) 0 else (g + delta) and 0xffff
                    }
                    break
                }
            }
            glyph != 0
        }
    }
}
