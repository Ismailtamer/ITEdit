package dev.itedit.core.project

import kotlinx.serialization.Serializable

/** One slider a community shader asks for: `// @param id "Label" min max default`. Stored value is 0..1 along min..max. */
@Serializable
data class ShaderParam(val id: String, val label: String, val min: Float, val max: Float, val default: Float) {
    val defaultNorm: Float get() = if (max == min) 0f else ((default - min) / (max - min)).coerceIn(0f, 1f)
    fun value(norm: Float): Float = min + norm.coerceIn(0f, 1f) * (max - min)
}

/**
 * A community effect: one GLSL ES fragment shader (ShaderToy `mainImage` or a plain `main`) plus who made it and
 * under which licence. [commercialOk] is false unless the licence is known to allow commercial use.
 */
@Serializable
data class ShaderPack(
    val id: String,
    val name: String,
    val author: String,
    val license: String,
    val source: String,
    val commercialOk: Boolean,
    val params: List<ShaderParam>,
    val glsl: String,
) {
    /** Current values of the (up to four) sliders for the stored 0..1 [args]; missing ones use the default. */
    fun values(args: List<Float>): FloatArray = FloatArray(4) { i ->
        params.getOrNull(i)?.let { p -> p.value(args.getOrNull(i) ?: p.defaultNorm) } ?: 0f
    }
}

/** Reads and checks a community shader file, and turns it into the fragment source the effect renderer compiles. */
object ShaderPackFormat {
    const val MAX_CHARS = 40_000
    const val MAX_TEXTURE_READS = 48
    const val MAX_LOOP = 256

    sealed interface Result {
        data class Ok(val pack: ShaderPack) : Result
        data class Rejected(val reason: String) : Result
    }

    private val OPEN_LICENCES = Regex("""(?i)\b(cc0|mit|apache|bsd|isc|zlib|unlicense|public domain|cc[- ]by(?![- ]nc)(?:[- ]sa)?)\b""")
    private val NON_COMMERCIAL = Regex("""(?i)(\bnc\b|non[- ]?commercial|personal use|no commercial)""")
    private val PARAM = Regex("""^\s*//\s*@param\s+([A-Za-z_]\w*)\s+(?:"([^"]*)"\s+)?(-?[\d.]+)\s+(-?[\d.]+)\s+(-?[\d.]+)""")
    private val TAG = Regex("""^\s*(?://|/\*|\*)?\s*@(name|author|license|licence|source)\s+(.+?)\s*$""")
    private val OWN_UNIFORMS = Regex("""(?m)^[ \t]*uniform\s+[^;\n]*\b(iResolution|iTime|iTimeDelta|iFrame|iMouse|iChannel0|iDate|uTex|uTime|uRes|uI|uP|uCol|uDir)\b[^;\n]*;[ \t]*$""")
    private val RESERVED = setOf("uTex", "uTime", "uRes", "uI", "uP", "uCol", "uDir", "vUv", "main", "mainImage", "iTime", "iResolution")

    fun parse(text: String, fileName: String = ""): Result {
        val src = text.replace("\r\n", "\n").trim()
        if (src.isEmpty()) return Result.Rejected("The file is empty.")
        if (src.length > MAX_CHARS) return Result.Rejected("The shader is longer than ${MAX_CHARS / 1000} KB.")
        val hasMainImage = Regex("""\bmainImage\s*\(""").containsMatchIn(src)
        if (!hasMainImage && !Regex("""\bvoid\s+main\s*\(""").containsMatchIn(src)) {
            return Result.Rejected("No mainImage() or main() function found.")
        }
        val code = src.lines().filterNot { it.trimStart().startsWith("#version") }.joinToString("\n")
        if (Regex("""#\s*(extension|include)""").containsMatchIn(code)) return Result.Rejected("#extension and #include are not supported.")
        if (Regex("""\biChannel[1-9]\b""").containsMatchIn(code) || Regex("""\b(texelFetch|textureLod|textureGrad|iChannelResolution)\b""").containsMatchIn(code)) {
            return Result.Rejected("This shader needs extra textures or buffers; only the clip picture (iChannel0) is available.")
        }
        if (Regex("""\bwhile\b""").containsMatchIn(code)) return Result.Rejected("while loops are not supported; use for loops with fixed bounds.")
        val reads = Regex("""\btexture(2D)?\s*\(""").findAll(code).count()
        if (reads > MAX_TEXTURE_READS) return Result.Rejected("Too many picture reads ($reads), it would be too slow.")
        val consts = HashMap<String, Double>()
        Regex("""#define\s+(\w+)\s+(\d+(?:\.\d+)?)\b""").findAll(code).forEach { consts[it.groupValues[1]] = it.groupValues[2].toDouble() }
        Regex("""\bconst\s+(?:int|float)\s+(\w+)\s*=\s*(\d+(?:\.\d+)?)\s*;""").findAll(code).forEach { consts[it.groupValues[1]] = it.groupValues[2].toDouble() }
        for (m in Regex("""\bfor\s*\(([^;]*);([^;]*);""").findAll(code)) {
            val cond = Regex("""^\s*\w+\s*<=?\s*(\w+(?:\.\d+)?)\s*$""").find(m.groupValues[2])
            val bound = cond?.groupValues?.get(1)?.let { it.toDoubleOrNull() ?: consts[it] }
            if (bound == null) return Result.Rejected("Every for loop needs a fixed bound like i < 32.")
            if (bound > MAX_LOOP) return Result.Rejected("A loop runs more than $MAX_LOOP times, it would be too slow.")
        }
        val tags = HashMap<String, String>()
        val params = ArrayList<ShaderParam>()
        for (line in code.lines().takeWhile { it.isBlank() || it.trimStart().startsWith("//") || it.trimStart().startsWith("/*") || it.trimStart().startsWith("*") }) {
            TAG.find(line)?.let { tags[it.groupValues[1].replace("licence", "license")] = it.groupValues[2] }
        }
        for (line in code.lines()) {
            val m = PARAM.find(line) ?: continue
            if (params.size == 4) return Result.Rejected("At most 4 sliders (@param) are supported.")
            val id = m.groupValues[1]
            if (id in RESERVED || params.any { it.id == id }) return Result.Rejected("Slider name \"$id\" is not allowed.")
            val (mn, mx, df) = listOf(3, 4, 5).map { m.groupValues[it].toFloatOrNull() ?: return Result.Rejected("Slider \"$id\" has a bad number.") }
            if (mx <= mn) return Result.Rejected("Slider \"$id\" needs max above min.")
            params += ShaderParam(id, m.groupValues[2].ifBlank { id }, mn, mx, df.coerceIn(mn, mx))
        }
        val name = (tags["name"] ?: fileName.substringBeforeLast('.').replace(Regex("[_-]+"), " ")).trim().ifBlank { "Custom effect" }.take(40)
        val source = tags["source"].orEmpty()
        val licence = tags["license"].orEmpty()
        val shadertoy = source.contains("shadertoy.com", ignoreCase = true)
        val commercial = licence.isNotBlank() && !NON_COMMERCIAL.containsMatchIn(licence) && OPEN_LICENCES.containsMatchIn(licence)
        val shownLicence = when {
            licence.isNotBlank() -> licence
            shadertoy -> "ShaderToy default: CC BY-NC-SA 3.0 (non-commercial)"
            else -> "Unknown licence"
        }
        val slug = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifBlank { "fx" }
        val id = slug.take(24).trim('-').ifBlank { "fx" } + "-" + java.security.MessageDigest.getInstance("SHA-256").digest(code.toByteArray()).take(6).joinToString("") { "%02x".format(it) }
        return Result.Ok(ShaderPack(id, name, tags["author"].orEmpty().ifBlank { "Unknown author" }.take(60), shownLicence.take(80), source.take(200), commercial, params, code))
    }

    /** Fragment source for [pack]: our uniforms, ShaderToy names mapped on them, the pack's code, then a `main` that mixes by strength. */
    fun fragment(pack: ShaderPack): String {
        val code = pack.glsl.replace(OWN_UNIFORMS, "")
        val mainImage = Regex("""\bmainImage\s*\(""").containsMatchIn(code)
        val sb = StringBuilder()
        sb.append(
            """
precision highp float;
uniform sampler2D uTex;
uniform vec2 uRes;
uniform float uTime;
uniform float uI;
uniform vec4 uP;
uniform vec3 uCol;
uniform vec2 uDir;
varying vec2 vUv;
#define iResolution vec3(uRes, 1.0)
#define iTime uTime
#define iTimeDelta 0.033
#define iFrame int(uTime * 30.0)
#define iMouse vec4(0.0)
#define iDate vec4(2026.0, 1.0, 1.0, 0.0)
#define iChannel0 uTex
#define texture(s, uv) texture2D(s, uv)

""".trimStart(),
        )
        pack.params.forEachIndexed { i, p -> sb.append("#define ").append(p.id).append(" uP.").append("xyzw"[i]).append('\n') }
        if (!mainImage) sb.append("#define main userMain\n")
        sb.append(code).append('\n')
        if (!mainImage) sb.append("#undef main\n")
        sb.append("void main() {\n  vec4 orig = texture2D(uTex, vUv);\n  vec4 c = orig;\n")
        sb.append(if (mainImage) "  mainImage(c, vUv * uRes);\n" else "  userMain();\n  c = gl_FragColor;\n")
        sb.append("  gl_FragColor = vec4(mix(orig.rgb, clamp(c.rgb, 0.0, 1.0), uI), orig.a);\n}\n")
        return sb.toString()
    }

    /** Shows the clip unchanged; used when a pack is missing or does not compile. */
    const val PASSTHROUGH = """
precision highp float;
uniform sampler2D uTex;
varying vec2 vUv;
void main() { gl_FragColor = texture2D(uTex, vUv); }
"""
}
