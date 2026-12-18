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
        // Matte rows start at the top of the frame, so it is read at (x, 1 - y).
        const val FRAGMENT = """
precision highp float;
uniform sampler2D uTex;
uniform sampler2D uMatte;
uniform float uLo;
uniform float uHi;
uniform float uInvert;
uniform float uToBlack;
uniform float uHas;
varying vec2 vUv;
void main() {
  vec4 c = texture2D(uTex, vUv);
  float p = texture2D(uMatte, vec2(vUv.x, 1.0 - vUv.y)).r;
  float a = smoothstep(uLo, uHi, p);
  if (uInvert > 0.5) a = 1.0 - a;
  a = mix(1.0, a, uHas);
  gl_FragColor = mix(vec4(c.rgb, c.a * a), vec4(c.rgb * a, 1.0), uToBlack);
}
"""
    }
}
