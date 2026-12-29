package dev.itedit.core.project

import dev.itedit.core.timeline.ClipEffect
import dev.itedit.core.timeline.EffectKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShaderPackTest {
    private val toy = """
        // @name Wobble
        // @author Jane
        // @license CC0
        // @source https://example.com/wobble
        // @param amount "Amount" 0 10 5
        // @param freq 1 20 4
        void mainImage(out vec4 fragColor, in vec2 fragCoord) {
            vec2 uv = fragCoord / iResolution.xy;
            uv.x += sin(uv.y * freq + iTime) * amount * 0.01;
            fragColor = texture(iChannel0, uv);
        }
    """.trimIndent()

    private fun ok(src: String, name: String = "x.glsl") = (ShaderPackFormat.parse(src, name) as ShaderPackFormat.Result.Ok).pack
    private fun rejected(src: String) = (ShaderPackFormat.parse(src) as ShaderPackFormat.Result.Rejected).reason

    @Test fun readsHeaderAndSliders() {
        val p = ok(toy)
        assertEquals("Wobble", p.name)
        assertEquals("Jane", p.author)
        assertTrue(p.commercialOk)
        assertEquals(listOf("amount", "freq"), p.params.map { it.id })
        assertEquals("Amount", p.params[0].label)
        assertEquals("freq", p.params[1].label)
        assertEquals(0.5f, p.params[0].defaultNorm)
        assertEquals(5f, p.values(emptyList())[0])
        assertEquals(10f, p.values(listOf(1f))[0])
    }

    @Test fun licenceDecidesCommercialUse() {
        assertFalse(ok(toy.replace("CC0", "CC BY-NC-SA 3.0")).commercialOk)
        assertFalse(ok(toy.replace("// @license CC0\n", "")).commercialOk)
        assertTrue(ok(toy.replace("CC0", "MIT")).commercialOk)
        val st = ok(toy.replace("// @license CC0\n", "").replace("example.com", "www.shadertoy.com"))
        assertTrue(st.license.contains("non-commercial"))
    }

    @Test fun fileNameIsTheNameWhenNoTag() {
        assertEquals("cool glow", ok("void main() { gl_FragColor = vec4(1.0); }", "cool_glow.frag").name)
    }

    @Test fun sameFileGetsSameId() {
        assertEquals(ok(toy).id, ok(toy).id)
        assertTrue(ok(toy).id != ok(toy.replace("sin", "cos")).id)
    }

    @Test fun refusesUnsafeOrUnsupportedShaders() {
        assertTrue(rejected("").contains("empty"))
        assertTrue(rejected("float x;").contains("mainImage"))
        assertTrue(rejected(toy.replace("iChannel0", "iChannel1")).contains("textures"))
        assertTrue(rejected("#extension GL_OES_foo : enable\n$toy").contains("#extension"))
        assertTrue(rejected(toy.replace("vec2 uv", "while (true) {}\nvec2 uv")).contains("while"))
        assertTrue(rejected(toy.replace("vec2 uv", "for (int i = 0; i < 5000; i++) {}\nvec2 uv")).contains("loop"))
        assertTrue(rejected(toy + "\n" + "x = texture2D(a, b);\n".repeat(60)).contains("picture reads"))
        assertTrue(rejected("x".repeat(ShaderPackFormat.MAX_CHARS + 1)).contains("longer"))
        val five = (1..5).joinToString("\n") { "// @param p$it 0 1 0.5" }
        assertTrue(rejected(five + "\n" + toy).contains("At most 4"))
        assertTrue(rejected("// @param uTime 0 1 0.5\n$toy").contains("not allowed"))
    }

    @Test fun loopsNeedAFixedBound() {
        assertTrue(rejected(toy.replace("vec2 uv", "for (;;) {}\nvec2 uv")).contains("bound"))
        assertTrue(rejected(toy.replace("vec2 uv", "for (int i = 0; i < 5000.0; i++) {}\nvec2 uv")).contains("loop"))
        assertTrue(rejected(toy.replace("vec2 uv", "for (int i = 0; i < n; i++) {}\nvec2 uv")).contains("bound"))
        ok(toy.replace("vec2 uv", "for (int i = 0; i < N; i++) {}\nvec2 uv").replace("void mainImage", "#define N 30\nvoid mainImage"))
        assertTrue(rejected(toy.replace("vec2 uv", "for (int i = 0; i < N; i++) {}\nvec2 uv").replace("void mainImage", "const int N = 900;\nvoid mainImage")).contains("loop"))
    }

    @Test fun acceptsBoundedLoops() {
        ok(toy.replace("vec2 uv", "for (int i = 0; i < 64; i++) {}\nvec2 uv"))
    }

    @Test fun fragmentWrapsToyShaderAndMapsSliders() {
        val f = ShaderPackFormat.fragment(ok(toy))
        assertTrue(f.contains("#define amount uP.x"))
        assertTrue(f.contains("#define freq uP.y"))
        assertTrue(f.contains("mainImage(c, vUv * uRes)"))
        assertTrue(f.contains("mix(orig.rgb"))
        assertFalse(f.contains("userMain"))
    }

    @Test fun fragmentRenamesPlainMainAndDropsOwnUniforms() {
        val f = ShaderPackFormat.fragment(ok("uniform float iTime;\nuniform sampler2D uTex;\nvoid main() { gl_FragColor = texture2D(uTex, vUv); }"))
        assertTrue(f.contains("#define main userMain"))
        assertTrue(f.contains("userMain();"))
        assertEquals(1, Regex("uniform float iTime").findAll(f).count() + Regex("uniform float uTime").findAll(f).count())
        assertEquals(1, Regex("uniform sampler2D uTex").findAll(f).count())
    }

    @Test fun customEffectKeepsItsSlidersAndRejectsBadOnes() {
        val e = ClipEffect(EffectKind.CUSTOM, pack = "wobble-1", args = listOf(0.2f, 1f))
        assertEquals("wobble-1", e.pack)
        assertTrue(runCatching { ClipEffect(EffectKind.CUSTOM, args = listOf(2f)) }.isFailure)
        assertTrue(runCatching { ClipEffect(EffectKind.CUSTOM, args = List(5) { 0f }) }.isFailure)
        assertEquals("", ClipEffect(EffectKind.BLUR).pack)
    }
}
