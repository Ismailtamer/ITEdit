package dev.itedit.core.media

import android.content.Context
import android.graphics.Matrix
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import dev.itedit.core.project.RenderPlan.Segment
import dev.itedit.core.timeline.Canvas
import dev.itedit.core.timeline.CanvasKind
import kotlin.math.roundToInt

/**
 * Background canvas (N-07). Replaces the letterboxing Presentation and the transform matrix for a main-track clip:
 * the frame is resized to [outputAspect], the clip is fitted (or filled) and moved by [transform] at each frame's
 * source time, and everything outside it shows a blurred cover copy of the clip, a colour or a gradient.
 */
@OptIn(UnstableApi::class)
internal class CanvasEffect(
    private val canvas: Canvas,
    private val item: Segment.Item,
    private val outputAspect: Float,
    private val fill: Boolean,
    private val transform: (sourceUs: Long) -> Matrix,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(useHdr)

    private inner class Program(useHdr: Boolean) : BaseGlShaderProgram(useHdr, /* texturePoolCapacity = */ 1) {
        private val clock = SourceClock(item)
        private val program: GlProgram = try {
            GlProgram(VERTEX, FRAGMENT)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
        private val inverse = Matrix()
        private val values = FloatArray(9)
        private val columnMajor = FloatArray(9)

        init {
            program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            program.setIntUniform("uMode", canvas.kind.ordinal)
            program.setFloatsUniform("uColorA", rgba(canvas.color))
            program.setFloatsUniform("uColorB", rgba(canvas.color2))
            program.setFloatUniform("uBlur", 0.01f + 0.07f * canvas.blur.coerceIn(0f, 1f))
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            val inAspect = inputWidth.toFloat() / inputHeight
            // Grow one side so nothing of the source is scaled down (same as Presentation's fit).
            val (w, h) = if (inAspect < outputAspect) {
                (inputHeight * outputAspect).roundToInt() to inputHeight
            } else {
                inputWidth to (inputWidth / outputAspect).roundToInt()
            }
            val fit = if (inAspect > outputAspect) floatArrayOf(1f, outputAspect / inAspect) else floatArrayOf(inAspect / outputAspect, 1f)
            val cover = if (inAspect > outputAspect) floatArrayOf(inAspect / outputAspect, 1f) else floatArrayOf(1f, outputAspect / inAspect)
            program.setFloatsUniform("uFit", if (fill) cover else fit)
            program.setFloatsUniform("uCover", cover)
            program.setFloatUniform("uAspect", outputAspect)
            return Size(w and 1.inv(), h and 1.inv())
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                program.use()
                if (!transform(clock.sourceUs(presentationTimeUs)).invert(inverse)) inverse.reset()
                inverse.getValues(values)
                for (r in 0 until 3) for (c in 0 until 3) columnMajor[c * 3 + r] = values[r * 3 + c]
                program.setFloatsUniform("uInv", columnMajor)
                program.setSamplerTexIdUniform("uTex", inputTexId, 0)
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
        init {
            check(CanvasKind.entries.map { it.ordinal } == listOf(0, 1, 2)) { "Shader canvas ids out of date" }
        }

        fun rgba(argb: Int) = floatArrayOf(
            (argb shr 16 and 0xFF) / 255f, (argb shr 8 and 0xFF) / 255f, (argb and 0xFF) / 255f, 1f,
        )

        const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vUv;
void main() {
  gl_Position = aFramePosition;
  vUv = aFramePosition.xy * 0.5 + 0.5;
}
"""
        // Blur: 40-tap golden-angle spiral over the cover-scaled clip, slightly darkened so the clip stands out.
        const val FRAGMENT = """
precision highp float;
uniform sampler2D uTex;
uniform mat3 uInv;
uniform vec2 uFit;
uniform vec2 uCover;
uniform int uMode;
uniform vec4 uColorA;
uniform vec4 uColorB;
uniform float uBlur;
uniform float uAspect;
varying vec2 vUv;
vec3 blurred(vec2 uv) {
  vec3 sum = vec3(0.0);
  float total = 0.0;
  for (int i = 0; i < 40; i++) {
    float fi = float(i);
    float r = sqrt((fi + 0.5) / 40.0) * uBlur;
    float a = fi * 2.39996323;
    vec2 o = vec2(cos(a) * r / uAspect, sin(a) * r);
    float w = 1.0 - 0.5 * (fi / 40.0);
    sum += texture2D(uTex, clamp(uv + o, 0.0, 1.0)).rgb * w;
    total += w;
  }
  return sum / total;
}
void main() {
  vec2 q = vUv * 2.0 - 1.0;
  vec2 p = (uInv * vec3(q, 1.0)).xy / uFit;
  float inside = step(abs(p.x), 1.0) * step(abs(p.y), 1.0);
  vec4 fg = texture2D(uTex, clamp(p * 0.5 + 0.5, 0.0, 1.0));
  vec3 bg;
  if (uMode == 0) {
    bg = blurred(q / uCover * 0.5 + 0.5) * 0.8;
  } else if (uMode == 1) {
    bg = uColorA.rgb;
  } else {
    bg = mix(uColorB.rgb, uColorA.rgb, vUv.y);
  }
  gl_FragColor = vec4(mix(bg, fg.rgb, inside * fg.a), 1.0);
}
"""
    }
}
