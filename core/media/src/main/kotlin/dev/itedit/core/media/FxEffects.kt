package dev.itedit.core.media

import android.content.Context
import android.graphics.Matrix
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GaussianBlur
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.RgbMatrix
import dev.itedit.core.project.ColorGrade
import dev.itedit.core.project.EffectMath
import dev.itedit.core.project.ShaderPack
import dev.itedit.core.project.ShaderPackFormat
import dev.itedit.core.timeline.ClipEffect
import dev.itedit.core.timeline.ColorAdjust
import dev.itedit.core.timeline.EffectKind

/**
 * Clip video effects (P2-10). Motion and light effects reuse Media3 matrix effects; glitch-style looks are small
 * GLSL programs ([FxShader]). Times are composition time, so effects animate the same in preview and export.
 */
@OptIn(UnstableApi::class)
internal object FxEffects {

    fun video(effects: List<ClipEffect>): List<Effect> = effects.filter { it.enabled && it.intensity > 0f }.mapNotNull { e ->
        val i = e.intensity
        when (e.kind) {
            EffectKind.BLUR -> GaussianBlur((1f + 14f * i) * e.sizeFactor.coerceAtLeast(0.1f))
            EffectKind.SHAKE -> MatrixTransformation { t ->
                val (dx, dy, rot) = EffectMath.shake((t * e.speed).toLong(), i)
                Matrix().apply {
                    val z = EffectMath.shakeZoom(i)
                    postScale(z, z)
                    postRotate(rot)
                    postTranslate(dx, dy)
                }
            }
            EffectKind.ZOOM_PULSE -> MatrixTransformation { t ->
                val z = EffectMath.zoomPulse((t * e.speed).toLong(), i)
                Matrix().apply { postScale(z, z) }
            }
            EffectKind.FLASH -> RgbMatrix { t, _ ->
                val f = EffectMath.flash((t * e.speed).toLong(), i)
                val c = e.rgb
                floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, f * c[0], f * c[1], f * c[2], 1f)
            }
            EffectKind.BLACK_WHITE -> ColorGrade.matrix(ColorAdjust(saturation = -i)).let { m -> RgbMatrix { _, _ -> m } }
            EffectKind.INVERT -> {
                val k = 1f - 2f * i
                val m = floatArrayOf(k, 0f, 0f, 0f, 0f, k, 0f, 0f, 0f, 0f, k, 0f, i, i, i, 1f)
                RgbMatrix { _, _ -> m }
            }
            EffectKind.GLITCH, EffectKind.RGB_SPLIT, EffectKind.GRAIN, EffectKind.PIXELATE, EffectKind.MIRROR,
            EffectKind.SHARPEN, EffectKind.FADE, EffectKind.BORDER, EffectKind.FLIP_H, EffectKind.FLIP_V,
            EffectKind.MOTION_BLUR, EffectKind.ZOOM_BLUR, EffectKind.SKIN_SMOOTH, EffectKind.SOFT_GLOW,
            EffectKind.RELIGHT_LEFT, EffectKind.RELIGHT_RIGHT, EffectKind.RELIGHT_TOP, EffectKind.RELIGHT_FILL,
            EffectKind.VIGNETTE, EffectKind.SEPIA, EffectKind.WARM, EffectKind.COOL, EffectKind.TEAL_ORANGE, EffectKind.POSTERIZE,
            EffectKind.SCANLINES, EffectKind.VHS, EffectKind.WAVE, EffectKind.FISHEYE, EffectKind.QUAD_MIRROR, EffectKind.EDGES,
            EffectKind.NIGHT_VISION, EffectKind.CUSTOM -> FxShader(e)
        }
    }
}

/** A full-frame fragment shader effect with time and intensity uniforms. */
@OptIn(UnstableApi::class)
internal class FxShader(private val fx: ClipEffect) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(context, fx, useHdr)

    private class Program(context: Context, private val fx: ClipEffect, useHdr: Boolean) :
        BaseGlShaderProgram(useHdr, /* texturePoolCapacity = */ 1) {
        private val kind = fx.kind
        private val intensity = fx.intensity
        private val rgb = fx.rgb
        private val angle = Math.toRadians(fx.angle.toDouble()).toFloat()

        private val custom = kind == EffectKind.CUSTOM
        private val pack = if (custom) ShaderPackStore.of(context).get(fx.pack) else null
        private val packValues = pack?.values(fx.args) ?: FloatArray(4)

        private val program: GlProgram = try {
            if (custom) customProgram(pack) else GlProgram(VERTEX, FRAGMENT_HEADER + body(kind) + "}\n")
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }

        /** A community shader that is missing or fails to compile shows the clip unchanged instead of failing the render. */
        private fun customProgram(pack: ShaderPack?): GlProgram {
            if (pack != null) try {
                return GlProgram(VERTEX, ShaderPackFormat.fragment(pack))
            } catch (e: GlUtil.GlException) {
                // fall through to the plain picture
            }
            return GlProgram(VERTEX, ShaderPackFormat.PASSTHROUGH)
        }

        /** Sets a uniform a shader may not use (the driver drops unused ones); never fails a render. */
        private inline fun optional(set: () -> Unit) {
            try { set() } catch (e: RuntimeException) { /* unused uniform */ }
        }

        init {
            program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            optional { program.setFloatsUniform("uRes", floatArrayOf(inputWidth.toFloat(), inputHeight.toFloat())) }
            return Size(inputWidth, inputHeight)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                program.use()
                optional { program.setSamplerTexIdUniform("uTex", inputTexId, 0) }
                val scaled = (presentationTimeUs * fx.speed).toLong()
                if (custom) {
                    optional { program.setFloatUniform("uTime", scaled / 1_000_000f) }
                    optional { program.setFloatUniform("uI", intensity) }
                    optional { program.setFloatsUniform("uP", packValues) }
                    optional { program.setFloatsUniform("uCol", rgb) }
                    optional { program.setFloatsUniform("uDir", floatArrayOf(kotlin.math.cos(angle), kotlin.math.sin(angle))) }
                } else {
                    program.setFloatUniform("uTime", scaled / 1_000_000f)
                    program.setFloatUniform("uI", intensity)
                    program.setFloatUniform("uSize", fx.sizeFactor.coerceAtLeast(0.1f))
                    program.setFloatsUniform("uDir", floatArrayOf(kotlin.math.cos(angle), kotlin.math.sin(angle)))
                    program.setFloatsUniform("uCol", rgb)
                    program.setFloatUniform("uBurst", EffectMath.glitchBurst(scaled, intensity))
                }
                program.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e, presentationTimeUs)
            }
        }

        override fun release() {
            super.release()
            try {
                program.delete()
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e)
            }
        }
    }

    private companion object {
        const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vUv;
void main() {
  gl_Position = aFramePosition;
  vUv = aFramePosition.xy * 0.5 + 0.5;
}
"""
        const val FRAGMENT_HEADER = """
precision highp float;
uniform sampler2D uTex;
uniform vec2 uRes;
uniform float uTime;
uniform float uI;
uniform float uBurst;
uniform float uSize;
uniform vec2 uDir;
uniform vec3 uCol;
varying vec2 vUv;
float hash(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }
vec4 tex(vec2 uv) { return texture2D(uTex, clamp(uv, 0.0, 1.0)); }
float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
float skin(vec3 c) {
  vec3 d = pow(max(c, vec3(0.0)), vec3(1.0 / 2.2));
  float rg = d.r - d.g;
  return smoothstep(0.02, 0.08, rg) * smoothstep(0.0, 0.04, d.g - d.b) * (1.0 - smoothstep(0.25, 0.4, rg)) * smoothstep(0.2, 0.35, d.r);
}
void main() {
"""

        fun body(kind: EffectKind): String = when (kind) {
            EffectKind.GLITCH -> """
  float row = floor(vUv.y * 24.0);
  float h = hash(vec2(row, floor(uTime * 12.0)));
  float shift = (h - 0.5) * 0.15 * uBurst * step(0.55, h);
  vec2 uv = vec2(vUv.x + shift, vUv.y);
  float off = 0.015 * uBurst;
  vec4 c = tex(uv);
  gl_FragColor = vec4(tex(uv + vec2(off, 0.0)).r, c.g, tex(uv - vec2(off, 0.0)).b, c.a);
"""
            EffectKind.RGB_SPLIT -> """
  float off = (0.004 + 0.02 * uI) * (0.7 + 0.3 * sin(uTime * 6.0));
  vec2 d = uDir * vec2(1.0, uRes.x / uRes.y) * off;
  vec4 c = tex(vUv);
  gl_FragColor = vec4(tex(vUv + d).r, c.g, tex(vUv - d).b, c.a);
"""
            EffectKind.GRAIN -> """
  vec4 c = tex(vUv);
  float n = hash(floor(vUv * uRes) + vec2(floor(uTime * 24.0) * 7.0, 3.0));
  gl_FragColor = vec4(clamp(c.rgb + (n - 0.5) * 0.3 * uI, 0.0, 1.0), c.a);
"""
            EffectKind.PIXELATE -> """
  float cells = mix(160.0, 14.0, uI) / uSize;
  vec2 grid = vec2(cells, cells * uRes.y / uRes.x);
  gl_FragColor = tex((floor(vUv * grid) + 0.5) / grid);
"""
            EffectKind.MIRROR -> """
  vec2 uv = vec2(vUv.x < 0.5 ? vUv.x : 1.0 - vUv.x, vUv.y);
  gl_FragColor = mix(tex(vUv), tex(uv), step(0.01, uI));
"""
            EffectKind.SHARPEN -> """
  vec2 px = 1.0 / uRes;
  vec4 c = tex(vUv);
  vec3 b = (tex(vUv + vec2(px.x, 0.0)).rgb + tex(vUv - vec2(px.x, 0.0)).rgb
          + tex(vUv + vec2(0.0, px.y)).rgb + tex(vUv - vec2(0.0, px.y)).rgb) * 0.25;
  gl_FragColor = vec4(clamp(c.rgb + (c.rgb - b) * uI * 2.5, 0.0, 1.0), c.a);
"""
            EffectKind.FADE -> """
  vec4 c = tex(vUv);
  gl_FragColor = vec4(c.rgb * (1.0 - 0.3 * uI) + 0.3 * uI * uCol, c.a);
"""
            EffectKind.BORDER -> """
  vec4 c = tex(vUv);
  float aspect = uRes.x / uRes.y;
  float d = min(min(vUv.x * aspect, (1.0 - vUv.x) * aspect), min(vUv.y, 1.0 - vUv.y));
  gl_FragColor = d < (0.01 + 0.05 * uI) * uSize ? vec4(uCol, c.a) : c;
"""
            EffectKind.MOTION_BLUR -> """
  float reach = 0.06 * uI * uSize;
  vec2 dir = uDir * vec2(1.0, uRes.x / uRes.y);
  vec4 sum = vec4(0.0);
  for (int k = -6; k <= 6; k++) sum += tex(vUv + dir * (float(k) / 6.0 * reach));
  gl_FragColor = sum / 13.0;
"""
            EffectKind.ZOOM_BLUR -> """
  vec2 dir = (vec2(0.5) - vUv) * 0.12 * uI;
  vec4 sum = vec4(0.0);
  for (int k = 0; k < 12; k++) sum += tex(vUv + dir * (float(k) / 11.0));
  gl_FragColor = sum / 12.0;
"""
            EffectKind.SKIN_SMOOTH -> """
  vec4 c = tex(vUv);
  float R = 0.006 + 0.012 * uI;
  vec2 sc = vec2(uRes.y / uRes.x, 1.0);
  vec3 acc = c.rgb;
  float wsum = 1.0;
  for (int k = 0; k < 16; k++) {
    float a = float(k) * 0.7854;
    vec3 s = tex(vUv + vec2(cos(a), sin(a)) * (k < 8 ? R : R * 0.5) * sc).rgb;
    float dl = luma(s) - luma(c.rgb);
    float wt = exp(-dl * dl * 100.0);
    acc += s * wt;
    wsum += wt;
  }
  gl_FragColor = vec4(mix(c.rgb, acc / wsum, skin(c.rgb) * min(1.0, uI * 1.2)), c.a);
"""
            EffectKind.SOFT_GLOW -> """
  vec4 c = tex(vUv);
  vec2 sc = vec2(uRes.y / uRes.x, 1.0);
  vec3 sum = vec3(0.0);
  for (int k = 0; k < 16; k++) {
    float a = float(k) * 0.7854;
    sum += tex(vUv + vec2(cos(a), sin(a)) * (k < 8 ? 0.03 : 0.015) * uSize * sc).rgb;
  }
  vec3 glow = sum / 16.0;
  gl_FragColor = vec4(1.0 - (1.0 - c.rgb) * (1.0 - glow * uCol * 0.6 * uI), c.a);
"""
            EffectKind.RELIGHT_LEFT, EffectKind.RELIGHT_RIGHT, EffectKind.RELIGHT_TOP -> """
  vec4 c = tex(vUv);
  float t = ${if (kind == EffectKind.RELIGHT_LEFT) "1.0 - vUv.x" else if (kind == EffectKind.RELIGHT_RIGHT) "vUv.x" else "vUv.y"};
  t = smoothstep(0.0, 1.0, t);
  float gain = 1.0 + uI * (1.0 * t - 0.4 * (1.0 - t));
  gl_FragColor = vec4(clamp(c.rgb * gain * mix(vec3(1.0), vec3(1.0, 0.96, 0.9), t * uI), 0.0, 1.0), c.a);
"""
            EffectKind.RELIGHT_FILL -> """
  vec4 c = tex(vUv);
  float dark = 1.0 - luma(c.rgb);
  gl_FragColor = vec4(clamp(c.rgb * (1.0 + uI * 1.2 * dark * dark), 0.0, 1.0), c.a);
"""
            EffectKind.VIGNETTE -> """
  vec4 c = tex(vUv);
  gl_FragColor = vec4(mix(c.rgb, uCol, 0.9 * uI * smoothstep(0.25, 0.8, length(vUv - 0.5) / uSize)), c.a);
"""
            EffectKind.SEPIA -> """
  vec4 c = tex(vUv);
  vec3 s = vec3(dot(c.rgb, vec3(0.393, 0.769, 0.189)), dot(c.rgb, vec3(0.349, 0.686, 0.168)), dot(c.rgb, vec3(0.272, 0.534, 0.131)));
  gl_FragColor = vec4(clamp(mix(c.rgb, s, uI), 0.0, 1.0), c.a);
"""
            EffectKind.WARM -> """
  vec4 c = tex(vUv);
  gl_FragColor = vec4(clamp(c.rgb * vec3(1.0 + 0.18 * uI, 1.0 + 0.04 * uI, 1.0 - 0.18 * uI), 0.0, 1.0), c.a);
"""
            EffectKind.COOL -> """
  vec4 c = tex(vUv);
  gl_FragColor = vec4(clamp(c.rgb * vec3(1.0 - 0.18 * uI, 1.0 + 0.02 * uI, 1.0 + 0.18 * uI), 0.0, 1.0), c.a);
"""
            EffectKind.TEAL_ORANGE -> """
  vec4 c = tex(vUv);
  vec3 tint = mix(vec3(-0.06, 0.03, 0.07), vec3(0.09, 0.02, -0.09), smoothstep(0.0, 1.0, luma(c.rgb)));
  gl_FragColor = vec4(clamp(c.rgb + tint * uI, 0.0, 1.0), c.a);
"""
            EffectKind.POSTERIZE -> """
  vec4 c = tex(vUv);
  float n = mix(16.0, 3.0, uI);
  gl_FragColor = vec4(floor(c.rgb * n + 0.5) / n, c.a);
"""
            EffectKind.SCANLINES -> """
  vec4 c = tex(vUv);
  float s = 0.5 + 0.5 * sin(vUv.y * 180.0 * 6.2832);
  gl_FragColor = vec4(c.rgb * (1.0 - 0.45 * uI * s), c.a);
"""
            EffectKind.VHS -> """
  float band = step(0.97, hash(vec2(floor(vUv.y * 40.0), floor(uTime * 6.0))));
  float off = (sin(vUv.y * 60.0 + uTime * 8.0) * 0.004 + band * 0.03) * uI;
  float ch = 0.02 * uI;
  vec4 c = tex(vec2(vUv.x + off, vUv.y));
  gl_FragColor = vec4(tex(vec2(vUv.x + off + ch, vUv.y)).r, c.g, tex(vec2(vUv.x + off - ch, vUv.y)).b, c.a);
"""
            EffectKind.WAVE -> """
  vec2 uv = vUv + vec2(sin(vUv.y * 18.0 / uSize + uTime * 3.0) * 0.02 * uI, sin(vUv.x * 14.0 / uSize + uTime * 2.5) * 0.014 * uI);
  gl_FragColor = tex(uv);
"""
            EffectKind.FISHEYE -> """
  vec2 p = vUv - 0.5;
  gl_FragColor = tex(0.5 + p * (1.0 - uI * 0.6 * (1.0 - dot(p, p) * 4.0)));
"""
            EffectKind.QUAD_MIRROR -> """
  vec2 uv = vec2(vUv.x < 0.5 ? vUv.x : 1.0 - vUv.x, vUv.y < 0.5 ? vUv.y : 1.0 - vUv.y);
  gl_FragColor = mix(tex(vUv), tex(uv * 2.0), step(0.01, uI));
"""
            EffectKind.EDGES -> """
  vec2 px = 1.0 / uRes;
  float tl = luma(tex(vUv + vec2(-px.x, px.y)).rgb);
  float t = luma(tex(vUv + vec2(0.0, px.y)).rgb);
  float tr = luma(tex(vUv + vec2(px.x, px.y)).rgb);
  float l = luma(tex(vUv + vec2(-px.x, 0.0)).rgb);
  float r = luma(tex(vUv + vec2(px.x, 0.0)).rgb);
  float bl = luma(tex(vUv + vec2(-px.x, -px.y)).rgb);
  float b = luma(tex(vUv + vec2(0.0, -px.y)).rgb);
  float br = luma(tex(vUv + vec2(px.x, -px.y)).rgb);
  float gx = (tr + 2.0 * r + br) - (tl + 2.0 * l + bl);
  float gy = (tl + 2.0 * t + tr) - (bl + 2.0 * b + br);
  float e = clamp(sqrt(gx * gx + gy * gy) * 3.0, 0.0, 1.0);
  vec4 c = tex(vUv);
  gl_FragColor = vec4(clamp(c.rgb * (1.0 - 0.7 * uI) + uCol * e * uI, 0.0, 1.0), c.a);
"""
            EffectKind.NIGHT_VISION -> """
  vec4 c = tex(vUv);
  vec3 g = uCol * clamp(luma(c.rgb) * 1.5 + 0.05, 0.0, 1.0) * (1.0 - 0.5 * smoothstep(0.3, 0.8, length(vUv - 0.5)));
  gl_FragColor = vec4(mix(c.rgb, g, uI), c.a);
"""
            EffectKind.FLIP_H -> "  gl_FragColor = tex(vec2(1.0 - vUv.x, vUv.y));\n"
            EffectKind.FLIP_V -> "  gl_FragColor = tex(vec2(vUv.x, 1.0 - vUv.y));\n"
            else -> "  gl_FragColor = tex(vUv);\n"
        }
    }
}
