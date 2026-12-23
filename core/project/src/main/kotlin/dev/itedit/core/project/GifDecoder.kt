package dev.itedit.core.project

/**
 * Animated GIF reader for stickers (no Android types). Frames are parsed up front and their pixels decoded lazily,
 * composited in order with the GIF disposal rules, so playing forward costs one frame decode per step.
 * Not thread safe.
 */
class GifDecoder(bytes: ByteArray) {
    private class Frame(
        val left: Int, val top: Int, val w: Int, val h: Int, val interlaced: Boolean, val palette: IntArray,
        val transparent: Int, val delayMs: Int, val disposal: Int, val minCode: Int, val data: ByteArray,
    )

    val width: Int
    val height: Int
    private val frames = ArrayList<Frame>()
    private val canvas: IntArray
    private var saved: IntArray? = null
    private var cursor = -1

    val frameCount: Int get() = frames.size

    /** Display time of frame [i] in ms (at least 20, as browsers do for the 0 and 10 ms some encoders write). */
    fun delayMs(i: Int): Int = frames[i].delayMs

    val durationMs: Long get() = frames.sumOf { it.delayMs.toLong() }

    init {
        require(bytes.size > 13 && String(bytes, 0, 3, Charsets.US_ASCII) == "GIF") { "Not a GIF" }
        var p = 6
        fun u8() = bytes[p++].toInt() and 0xFF
        fun u16() = u8() or (u8() shl 8)
        width = u16(); height = u16()
        require(width in 1..4096 && height in 1..4096) { "GIF size out of range" }
        val packed = u8(); p += 2
        fun palette(size: Int) = IntArray(size) { (0xFF shl 24) or (u8() shl 16) or (u8() shl 8) or u8() }
        val global = if (packed and 0x80 != 0) palette(2 shl (packed and 7)) else null
        var delay = 100; var disposal = 0; var transparent = -1
        loop@ while (p < bytes.size) {
            when (u8()) {
                0x21 -> {
                    val label = u8()
                    if (label == 0xF9 && p + 5 < bytes.size) {
                        p++ // block size (4)
                        val f = u8(); delay = u16() * 10; p++
                        disposal = (f shr 2) and 7
                        transparent = if (f and 1 != 0) bytes[p - 1].toInt() and 0xFF else -1
                    }
                    p = skipBlocks(bytes, p)
                }
                0x2C -> {
                    val l = u16(); val t = u16(); val w = u16(); val h = u16(); val fp = u8()
                    val pal = if (fp and 0x80 != 0) palette(2 shl (fp and 7)) else global ?: IntArray(256) { 0xFF000000.toInt() }
                    val minCode = u8()
                    val data = java.io.ByteArrayOutputStream()
                    while (p < bytes.size) {
                        val n = u8()
                        if (n == 0) break
                        data.write(bytes, p, minOf(n, bytes.size - p)); p += n
                    }
                    if (w > 0 && h > 0 && frames.size < MAX_FRAMES) {
                        frames.add(Frame(l, t, w, h, fp and 0x40 != 0, pal, transparent, delay.let { if (it < 20) 100 else it }, disposal, minCode, data.toByteArray()))
                    }
                    delay = 100; disposal = 0; transparent = -1
                }
                0x3B -> break@loop
                else -> break@loop
            }
        }
        require(frames.isNotEmpty()) { "GIF has no frames" }
        canvas = IntArray(width * height)
    }

    /** The composited picture at frame [i] as ARGB (straight alpha), valid until the next call. */
    fun render(i: Int): IntArray {
        require(i in frames.indices)
        if (i < cursor) { canvas.fill(0); cursor = -1; saved = null }
        while (cursor < i) advance()
        return canvas
    }

    private fun advance() {
        val k = cursor + 1
        if (k > 0) {
            val prev = frames[k - 1]
            when (prev.disposal) {
                2 -> clearRect(prev)
                3 -> saved?.let { System.arraycopy(it, 0, canvas, 0, canvas.size) }
            }
        }
        val f = frames[k]
        if (f.disposal == 3) saved = canvas.copyOf()
        val idx = lzw(f.data, f.minCode, f.w * f.h)
        for (n in idx.indices) {
            val c = idx[n].toInt() and 0xFF
            if (c == f.transparent) continue
            val row = if (f.interlaced) interlacedRow(n / f.w, f.h) else n / f.w
            val x = f.left + n % f.w; val y = f.top + row
            if (x < width && y < height) canvas[y * width + x] = f.palette[c % f.palette.size]
        }
        cursor = k
    }

    private fun clearRect(f: Frame) {
        for (y in f.top until minOf(height, f.top + f.h)) for (x in f.left until minOf(width, f.left + f.w)) canvas[y * width + x] = 0
    }

    private fun interlacedRow(n: Int, h: Int): Int {
        var r = n
        for ((start, step) in PASSES) {
            val rows = if (h > start) (h - start + step - 1) / step else 0
            if (r < rows) return start + r * step
            r -= rows
        }
        return n
    }

    private fun skipBlocks(b: ByteArray, from: Int): Int {
        var p = from
        while (p < b.size) { val n = b[p++].toInt() and 0xFF; if (n == 0) break; p += n }
        return p
    }

    private fun lzw(data: ByteArray, minCode: Int, pixels: Int): ByteArray {
        val out = ByteArray(pixels)
        if (minCode !in 2..8) return out
        val clear = 1 shl minCode; val eoi = clear + 1
        val prefix = ShortArray(4096); val suffix = ByteArray(4096); val stack = ByteArray(4097)
        for (i in 0 until clear) suffix[i] = i.toByte()
        var size = minCode + 1; var mask = (1 shl size) - 1; var avail = clear + 2
        var old = -1; var first = 0; var bits = 0; var datum = 0; var pos = 0; var n = 0
        while (n < pixels) {
            while (bits < size) {
                if (pos >= data.size) return out
                datum = datum or ((data[pos++].toInt() and 0xFF) shl bits); bits += 8
            }
            var code = datum and mask; datum = datum ushr size; bits -= size
            if (code == clear) { size = minCode + 1; mask = (1 shl size) - 1; avail = clear + 2; old = -1; continue }
            if (code == eoi) break
            if (old == -1) { out[n++] = suffix[code]; old = code; first = code; continue }
            val inCode = code; var sp = 0
            if (code >= avail) { stack[sp++] = first.toByte(); code = old }
            while (code >= clear) { stack[sp++] = suffix[code]; code = prefix[code].toInt() }
            first = suffix[code].toInt() and 0xFF
            stack[sp++] = first.toByte()
            if (avail < 4096) {
                prefix[avail] = old.toShort(); suffix[avail] = first.toByte(); avail++
                if (avail and mask == 0 && avail < 4096) { size++; mask += avail }
            }
            old = inCode
            while (sp > 0 && n < pixels) out[n++] = stack[--sp]
        }
        return out
    }

    private companion object {
        const val MAX_FRAMES = 300
        val PASSES = listOf(0 to 8, 4 to 8, 2 to 4, 1 to 2)
    }
}
