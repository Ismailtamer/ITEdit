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
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.RgbMatrix
import dev.itedit.core.project.RenderPlan.Segment
import dev.itedit.core.project.TransitionFrame
import dev.itedit.core.project.TransitionMath
import dev.itedit.core.timeline.TransitionKind

/**
 * Cut transitions (P2-11): the outgoing clip plays the first half on its tail, the incoming clip the second half
 * on its head, so no clips overlap and the timeline length never changes. Frame times are timeline time on the
 * main track.
 */
@OptIn(UnstableApi::class)
internal object TransitionEffects {

    fun video(item: Segment.Item, outputAspect: Float): List<Effect> {
        val tIn = item.transitionIn
        val tOut = item.transitionOut
        if (tIn == null && tOut == null) return emptyList()
        val start = item.timelineStartUs
        val end = start + item.durationUs
        val frameAt = { t: Long ->
            when {
                tOut != null && t >= end - tOut.durationUs / 2 ->
                    TransitionMath.frame(tOut.kind, 0.5f * (t - (end - tOut.durationUs / 2)) / (tOut.durationUs / 2f))
                tIn != null && t < start + tIn.durationUs / 2 ->
                    TransitionMath.frame(tIn.kind, 0.5f + 0.5f * (t - start) / (tIn.durationUs / 2f))
                else -> NEUTRAL
            }
        }
        val out = mutableListOf<Effect>(
            MatrixTransformation { t ->
                val f = frameAt(t)
                Matrix().apply {
                    postScale(f.scale, f.scale)
                    postScale(outputAspect, 1f)
                    postRotate(-f.rotation)
                    postScale(1f / outputAspect, 1f)
                    postTranslate(f.dx, -f.dy)
                }
            },
            RgbMatrix { t, _ ->
                val l = frameAt(t).light
                val k = if (l < 0f) 1f + l else 1f - l
                val o = if (l > 0f) l else 0f
                floatArrayOf(k, 0f, 0f, 0f, 0f, k, 0f, 0f, 0f, 0f, k, 0f, o, o, o, 1f)
            },
        )
        if (listOfNotNull(tIn, tOut).any { it.kind in SHADER_KINDS }) out += TransitionShader(frameAt)
        if (listOfNotNull(tIn, tOut).any { it.kind == TransitionKind.GL && it.gl != null }) {
            out += GlTransitionShader { t ->
                when {
                    tOut?.gl != null && tOut.kind == TransitionKind.GL && t >= end - tOut.durationUs / 2 ->
                        GlTransitionShader.Step(tOut.gl!!, true, (t - (end - tOut.durationUs / 2)) / (tOut.durationUs / 2f))
                    tIn?.gl != null && tIn.kind == TransitionKind.GL && t < start + tIn.durationUs / 2 ->
                        GlTransitionShader.Step(tIn.gl!!, false, (t - start) / (tIn.durationUs / 2f))
                    else -> null
                }
            }
        }
        return out
    }

    private val NEUTRAL = TransitionFrame()
    private val SHADER_KINDS = setOf(
        TransitionKind.BLUR, TransitionKind.GLITCH, TransitionKind.ZOOM_IN, TransitionKind.SPIN,
        TransitionKind.SLIDE_LEFT, TransitionKind.SLIDE_UP,
    )
}

/** Time-varying blur and glitch for transitions. */
@OptIn(UnstableApi::class)
internal class TransitionShader(private val frameAt: (Long) -> TransitionFrame) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(frameAt, useHdr)

    private class Program(private val frameAt: (Long) -> TransitionFrame, useHdr: Boolean) :
        BaseGlShaderProgram(useHdr, /* texturePoolCapacity = */ 1) {
        private val program: GlProgram = try {
            GlProgram(VERTEX, FRAGMENT)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }

        init {
            program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            program.setFloatsUniform("uRes", floatArrayOf(inputWidth.toFloat(), inputHeight.toFloat()))
            return Size(inputWidth, inputHeight)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            val f = frameAt(presentationTimeUs)
            try {
                program.use()
                program.setSamplerTexIdUniform("uTex", inputTexId, 0)
                program.setFloatUniform("uBlur", f.blur)
                program.setFloatUniform("uGlitch", f.glitch)
                program.setFloatUniform("uTime", presentationTimeUs / 1_000_000f)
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
        const val FRAGMENT = """
precision highp float;
uniform sampler2D uTex;
uniform vec2 uRes;
uniform float uBlur;
uniform float uGlitch;
uniform float uTime;
varying vec2 vUv;
float hash(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }
vec4 tex(vec2 uv) { return texture2D(uTex, clamp(uv, 0.0, 1.0)); }
vec4 blurred(vec2 uv) {
  if (uBlur < 0.01) return tex(uv);
  vec2 r = vec2(0.03 * uBlur, 0.03 * uBlur * uRes.x / uRes.y);
  vec4 sum = vec4(0.0);
  for (int x = -2; x <= 2; x++) {
    for (int y = -2; y <= 2; y++) {
      sum += tex(uv + vec2(float(x), float(y)) * r * 0.5);
    }
  }
  return sum / 25.0;
}
void main() {
  vec2 uv = vUv;
  if (uGlitch > 0.01) {
    float row = floor(uv.y * 20.0);
    float h = hash(vec2(row, floor(uTime * 15.0)));
    uv.x += (h - 0.5) * 0.2 * uGlitch * step(0.5, h);
  }
  vec4 c = blurred(uv);
  if (uGlitch > 0.01) {
    float off = 0.02 * uGlitch;
    c = vec4(blurred(uv + vec2(off, 0.0)).r, c.g, blurred(uv - vec2(off, 0.0)).b, c.a);
  }
  gl_FragColor = c;
}
"""
    }
}
