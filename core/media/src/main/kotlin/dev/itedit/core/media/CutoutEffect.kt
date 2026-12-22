package dev.itedit.core.media

import android.content.Context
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
import dev.itedit.core.project.CutoutMath
import dev.itedit.core.project.RenderPlan.Segment
import dev.itedit.core.timeline.Cutout
import java.nio.ByteBuffer

/**
 * AI background removal (N-09) on the GPU: the stored subject matte for the frame's source time (blended between the
 * two nearest samples) becomes the frame's alpha through the [CutoutMath] edges. On the main track, where nothing is
 * underneath, [toBlack] turns the removed part black instead.
 */
@OptIn(UnstableApi::class)
internal class CutoutEffect(private val cutout: Cutout, private val item: Segment.Item, private val toBlack: Boolean) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        Program(CutoutMattes.load(context, cutout.matteId), cutout, SourceClock(item), toBlack, useHdr)

    private class Program(
        private val matte: Matte?, cutout: Cutout, private val clock: SourceClock, toBlack: Boolean, useHdr: Boolean,
    ) : BaseGlShaderProgram(useHdr, /* texturePoolCapacity = */ 1) {
        private val program: GlProgram = try {
            GlProgram(VERTEX, FRAGMENT)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
        private var tex = 0
        private var uploaded = Float.NaN
        private val side = SelfieSegmenter.SIDE
        private val bytes = ByteBuffer.allocateDirect(side * side)

        init {
            val (lo, hi) = CutoutMath.edges(cutout)
            program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            program.setFloatUniform("uLo", lo)
            program.setFloatUniform("uHi", hi)
            program.setFloatUniform("uInvert", if (cutout.invert) 1f else 0f)
            program.setFloatUniform("uToBlack", if (toBlack) 1f else 0f)
            program.setFloatUniform("uHas", if (matte != null) 1f else 0f)
            val gain = cutout.matchGain.takeIf { it.size >= 3 } ?: listOf(1f, 1f, 1f)
            val bias = cutout.matchBias.takeIf { it.size >= 3 } ?: listOf(0f, 0f, 0f)
            program.setFloatsUniform("uGain", floatArrayOf(gain[0], gain[1], gain[2]))
            program.setFloatsUniform("uBias", floatArrayOf(bias[0], bias[1], bias[2]))
            program.setFloatUniform("uMatch", cutout.match.coerceIn(0f, 1f))
            // Nothing is underneath on the main track, so a shadow there would only darken the black.
            program.setFloatUniform("uShadow", if (toBlack || matte == null) 0f else cutout.shadow.coerceIn(0f, 1f))
            program.setFloatsUniform("uShadowOff", floatArrayOf(cutout.shadowDx, cutout.shadowDy))
            program.setFloatUniform("uShadowR", 0.002f + cutout.shadowSoft.coerceIn(0f, 1f) * 0.03f)
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size = Size(inputWidth, inputHeight)

        /** Uploads the blended matte for [sourceUs] unless that exact blend is already on the GPU. */
        private fun upload(m: Matte, sourceUs: Long) {
            val at = CutoutMath.frameAt(sourceUs, m.startUs, m.stepUs, m.count)
            val key = at.index + at.frac
            if (key == uploaded) return
            val n = side * side
            val a = at.index * n
            val b = (minOf(at.index + 1, m.count - 1)) * n
            bytes.position(0)
            for (i in 0 until n) {
                val x = m.data[a + i].toInt() and 255
                val y = m.data[b + i].toInt() and 255
                bytes.put((x + (y - x) * at.frac + 0.5f).toInt().toByte())
            }
            bytes.position(0)
            if (tex == 0) {
                val ids = IntArray(1)
                GLES20.glGenTextures(1, ids, 0)
                tex = ids[0]
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, side, side, 0, GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, bytes)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            uploaded = key
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                if (matte != null) upload(matte, clock.sourceUs(presentationTimeUs))
                program.use()
                program.setSamplerTexIdUniform("uTex", inputTexId, 0)
                // Without a matte the sampler still needs a texture; the input frame stands in and uHas ignores it.
                program.setSamplerTexIdUniform("uMatte", if (tex != 0) tex else inputTexId, 1)
                program.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e, presentationTimeUs)
            }
        }

        override fun release() {
            super.release()
            try {
                if (tex != 0) GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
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
        // Matte rows start at the top of the frame, so it is read at (x, 1 - y). The shadow is the subject's opacity,
        // moved by uShadowOff (down is +y on screen) and blurred with two rings of taps; same maths as CutoutMath.
        const val FRAGMENT = """
precision highp float;
uniform sampler2D uTex;
uniform sampler2D uMatte;
uniform float uLo;
uniform float uHi;
uniform float uInvert;
uniform float uToBlack;
uniform float uHas;
uniform vec3 uGain;
uniform vec3 uBias;
uniform float uMatch;
uniform float uShadow;
uniform vec2 uShadowOff;
uniform float uShadowR;
varying vec2 vUv;
float alphaAt(vec2 uv) {
  float p = texture2D(uMatte, vec2(uv.x, 1.0 - uv.y)).r;
  float a = smoothstep(uLo, uHi, p);
  return uInvert > 0.5 ? 1.0 - a : a;
}
void main() {
  vec4 c = texture2D(uTex, vUv);
  float a = mix(1.0, alphaAt(vUv), uHas);
  vec3 rgb = mix(c.rgb, clamp(c.rgb * uGain + uBias, 0.0, 1.0), uMatch);
  float alpha = c.a * a;
  vec4 outc = vec4(rgb, alpha);
  if (uShadow > 0.0) {
    vec2 s = vUv + vec2(-uShadowOff.x, uShadowOff.y);
    float acc = alphaAt(s);
    for (int i = 0; i < 8; i++) {
      float t = float(i) * 0.785398;
      vec2 d = vec2(cos(t), sin(t));
      acc += alphaAt(s + d * uShadowR) + alphaAt(s + d * uShadowR * 0.5);
    }
    float sh = acc / 17.0 * uShadow;
    float outA = alpha + sh * (1.0 - alpha);
    outc = outA > 0.00001 ? vec4(rgb * alpha / outA, outA) : vec4(0.0);
  }
  gl_FragColor = mix(outc, vec4(c.rgb * a, 1.0), uToBlack);
}
"""
    }
}
