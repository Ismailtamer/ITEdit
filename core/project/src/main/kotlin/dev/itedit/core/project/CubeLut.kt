package dev.itedit.core.project

/**
 * A 3D color LUT from an Adobe/Resolve `.cube` file (P2-04). [data] holds `size^3` RGB triples with red
 * changing fastest, as in the file.
 */
class CubeLut(val title: String?, val size: Int, val data: FloatArray) {
    init {
        require(size in 2..MAX_SIZE) { "LUT size $size out of range" }
        require(data.size == size * size * size * 3) { "LUT data has ${data.size / 3} entries, expected ${size * size * size}" }
    }

    private fun index(r: Int, g: Int, b: Int) = ((b * size + g) * size + r) * 3

    /** Output color (0..1 floats) at grid point r, g, b. */
    fun at(r: Int, g: Int, b: Int): FloatArray = index(r, g, b).let { floatArrayOf(data[it], data[it + 1], data[it + 2]) }

    /**
     * The cube as ARGB ints indexed `[r][g][b]` (Media3 `SingleColorLut.createFromCube`), mixed with the identity
     * LUT by [intensity]. Mixing grid values is exact because the shader interpolates linearly between them.
     */
    fun toArgbCube(intensity: Float = 1f): Array<Array<IntArray>> {
        val k = intensity.coerceIn(0f, 1f)
        val step = 1f / (size - 1)
        return Array(size) { r ->
            Array(size) { g ->
                IntArray(size) { b ->
                    val i = index(r, g, b)
                    fun ch(id: Float, v: Float) = Math.round(((id + (v - id) * k).coerceIn(0f, 1f)) * 255f)
                    (0xFF shl 24) or (ch(r * step, data[i]) shl 16) or (ch(g * step, data[i + 1]) shl 8) or ch(b * step, data[i + 2])
                }
            }
        }
    }

    companion object {
        const val MAX_SIZE = 65

        /** Parses `.cube` text. Throws [IllegalArgumentException] with a readable message on bad input. */
        fun parse(text: String): CubeLut {
            var title: String? = null
            var size = 0
            val values = ArrayList<Float>()
            for ((n, raw) in text.lineSequence().withIndex()) {
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) continue
                val parts = line.split(Regex("\\s+"))
                when (parts[0].uppercase()) {
                    "TITLE" -> title = line.substringAfter(parts[0]).trim().trim('"')
                    "LUT_3D_SIZE" -> size = parts.getOrNull(1)?.toIntOrNull()
                        ?: throw IllegalArgumentException("Bad LUT_3D_SIZE on line ${n + 1}")
                    "LUT_1D_SIZE" -> throw IllegalArgumentException("1D LUTs are not supported")
                    "DOMAIN_MIN", "DOMAIN_MAX" -> {
                        val expected = if (parts[0].uppercase() == "DOMAIN_MIN") 0f else 1f
                        if (parts.drop(1).any { it.toFloatOrNull() != expected }) {
                            throw IllegalArgumentException("Only the 0..1 LUT domain is supported")
                        }
                    }
                    "LUT_3D_INPUT_RANGE", "LUT_1D_INPUT_RANGE" -> Unit
                    else -> {
                        if (parts.size != 3) throw IllegalArgumentException("Expected 3 numbers on line ${n + 1}")
                        for (p in parts) values += p.toFloatOrNull() ?: throw IllegalArgumentException("Bad number '$p' on line ${n + 1}")
                    }
                }
            }
            if (size == 0) throw IllegalArgumentException("Missing LUT_3D_SIZE")
            if (size !in 2..MAX_SIZE) throw IllegalArgumentException("LUT size $size out of range")
            val expected = size * size * size
            if (values.size != expected * 3) {
                throw IllegalArgumentException("LUT has ${values.size / 3} entries, expected $expected")
            }
            return CubeLut(title, size, values.toFloatArray())
        }
    }
}
