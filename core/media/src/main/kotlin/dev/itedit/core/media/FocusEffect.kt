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
import dev.itedit.core.project.FocusMath
import dev.itedit.core.project.RenderPlan.Segment
import dev.itedit.core.timeline.Focus
import java.nio.ByteBuffer

/**
 * Cinematic focus on the GPU: the stored depth map for the frame's source time (blended between the two nearest
 * samples) sets each pixel's blur from its distance to the focus depth ([FocusMath.blur]), with a disc of taps that
 * ignores sharper neighbours so the in-focus subject does not bleed into the background. The focus depth follows the
 * pull keys over time. Preview and export run this same shader.
 */
@OptIn(UnstableApi::class)
internal class FocusEffect(private val focus: Focus, private val item: Segment.Item) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        Program(FocusDepths.load(context, focus.depthId), focus, SourceClock(item), useHdr)

    private class Program(
        private val track: DepthTrack?, private val focus: Focus, private val clock: SourceClock, useHdr: Boolean,
    ) : BaseGlShaderProgram(useHdr, /* texturePoolCapacity = */ 1) {
        private val program: GlProgram = try {
            GlProgram(VERTEX, FRAGMENT)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
        private var tex = 0
        private var uploaded = Float.NaN
        private val side = FocusDepths.SIDE
        private val bytes = ByteBuffer.allocateDirect(side * side)

        init {
            program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            program.setFloatUniform("uRange", focus.range.coerceIn(0f, 0.5f))
            program.setFloatUniform("uStrength", focus.strength.coerceIn(0f, 1f))
            program.setFloatUniform("uHas", if (track != null) 1f else 0f)
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            // Disc radius is a fraction of the frame height, so x is scaled to stay round.
            program.setFloatsUniform("uAspect", floatArrayOf(inputHeight.toFloat() / inputWidth, 1f))
            return Size(inputWidth, inputHeight)
        }

        private fun upload(m: DepthTrack, sourceUs: Long) {
            val at = CutoutMath.frameAt(sourceUs, m.startUs, m.stepUs, m.count)
            val key = at.index + at.frac
            if (key == uploaded) return
            val n = side * side
            val a = at.index * n
            val b = minOf(at.index + 1, m.count - 1) * n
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
                val sourceUs = clock.sourceUs(presentationTimeUs)
                if (track != null) upload(track, sourceUs)
                program.use()
                program.setSamplerTexIdUniform("uTex", inputTexId, 0)
                program.setSamplerTexIdUniform("uDepth", if (tex != 0) tex else inputTexId, 1)
                program.setFloatUniform("uFocus", FocusMath.depthAt(focus, sourceUs))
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
        // Depth rows start at the top of the frame, so it is read at (x, 1 - y). Same maths as FocusMath.blur; 24 taps
        // on a golden-angle spiral, each weighted by how blurred it is itself.
        const val FRAGMENT = """
precision highp float;
uniform sampler2D uTex;
uniform sampler2D uDepth;
uniform float uFocus;
uniform float uRange;
uniform float uStrength;
uniform float uHas;
uniform vec2 uAspect;
varying vec2 vUv;
float coc(vec2 uv) {
  float n = texture2D(uDepth, vec2(uv.x, 1.0 - uv.y)).r;
  float d = max(0.0, abs(n - uFocus) - uRange) / 0.5;
  return clamp(d, 0.0, 1.0) * uStrength;
}
void main() {
  vec4 c = texture2D(uTex, vUv);
  if (uHas < 0.5) { gl_FragColor = c; return; }
  float b = coc(vUv);
  if (b < 0.01) { gl_FragColor = c; return; }
  float radius = b * 0.035;
  vec3 sum = c.rgb;
  float wsum = 1.0;
  for (int i = 1; i <= 24; i++) {
    float fi = float(i);
    float r = sqrt(fi / 24.0) * radius;
    float a = fi * 2.39996323;
    vec2 uv = vUv + vec2(cos(a), sin(a)) * r * uAspect;
    float w = clamp(coc(uv) / b, 0.0, 1.0);
    sum += texture2D(uTex, uv).rgb * w;
    wsum += w;
  }
  gl_FragColor = vec4(sum / wsum, c.a);
}
"""
    }
}
