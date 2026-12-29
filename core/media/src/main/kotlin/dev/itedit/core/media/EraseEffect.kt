package dev.itedit.core.media

import android.content.Context
import android.graphics.BitmapFactory
import android.opengl.GLES20
import android.opengl.GLUtils
import androidx.annotation.OptIn
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import dev.itedit.core.project.Erasing
import dev.itedit.core.project.RenderPlan.Segment
import dev.itedit.core.timeline.Erase
import java.nio.ByteBuffer

/**
 * Text and watermark removal (P3-08b) on the GPU, same rule as `Erasing.fill`: every marked pixel is rebuilt from
 * the nearest clean pixels along [Erasing.DIRECTIONS] rays. The marked areas become a small coverage texture
 * once per input size.
 */
@OptIn(UnstableApi::class)
internal class EraseEffect(private val erase: Erase, private val item: Segment.Item) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(context, erase, SourceClock(item), useHdr, erase.matteId?.let { CutoutMattes.load(context, it) })

    private class Program(private val context: Context, private val erase: Erase, private val clock: SourceClock, useHdr: Boolean, private val matte: Matte?) : BaseGlShaderProgram(useHdr, /* texturePoolCapacity = */ 1) {
        private val program: GlProgram = try {
            GlProgram(VERTEX, FRAGMENT)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
        private var maskTex = 0
        private var patchTex = 0
        private var uploaded = Float.NaN

        init {
            program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            val (w, h) = Erasing.fit(inputWidth, inputHeight, MASK_SIDE)
            uploaded = Float.NaN
            val coverage = Erasing.mask(erase, w, h)
            val bytes = ByteBuffer.allocateDirect(w * h)
            for (c in coverage) bytes.put((c * 255f + 0.5f).toInt().toByte())
            bytes.position(0)
            if (maskTex == 0) {
                val ids = IntArray(1)
                GLES20.glGenTextures(1, ids, 0)
                maskTex = ids[0]
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTex)
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, w, h, 0, GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, bytes)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            program.setFloatsUniform("uStep", floatArrayOf(1f / w, 1f / h))
            if (patchTex == 0) patchTex = loadPatch()
            return Size(inputWidth, inputHeight)
        }

        /** The AI fill picture (P3-08c) as a texture, or 0 when there is none or the file is gone. */
        private fun loadPatch(): Int {
            val key = erase.patch ?: return 0
            val bmp = BitmapFactory.decodeFile(Inpainter.patchFile(context, key).path) ?: return 0
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            bmp.recycle()
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            return ids[0]
        }

        /** Object erase: puts the object matte for [sourceUs] (blended between two samples) into the coverage texture. */
        private fun upload(m: Matte, sourceUs: Long) {
            val at = dev.itedit.core.project.CutoutMath.frameAt(sourceUs, m.startUs, m.stepUs, m.count)
            val key = at.index + at.frac
            if (key == uploaded) return
            val side = m.side
            val n = side * side
            val a = at.index * n
            val b = minOf(at.index + 1, m.count - 1) * n
            val bytes = ByteBuffer.allocateDirect(n)
            for (i in 0 until n) {
                val x = m.data[a + i].toInt() and 255
                val y = m.data[b + i].toInt() and 255
                bytes.put((x + (y - x) * at.frac + 0.5f).toInt().toByte())
            }
            bytes.position(0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTex)
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, side, side, 0, GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, bytes)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            uploaded = key
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                program.use()
                // Tracked watermark: the mask is read where the mark has moved to (texture y runs up, drift runs down).
                val (dx, dy) = if (matte != null) 0f to 0f else erase.offsetAt(clock.sourceUs(presentationTimeUs))
                program.setFloatsUniform("uOff", floatArrayOf(dx, -dy))
                if (matte != null) upload(matte, clock.sourceUs(presentationTimeUs))
                // Object erase: the matte edge is eaten into a little so no outline of the object is left behind.
                program.setFloatUniform("uGrow", if (matte != null) GROW else 0f)
                program.setFloatsUniform("uSeed", floatArrayOf((presentationTimeUs / 1000 % 997).toFloat()))
                program.setSamplerTexIdUniform("uTex", inputTexId, 0)
                program.setSamplerTexIdUniform("uMask", maskTex, 1)
                // A moving mark reveals different background, so the single AI picture only serves still marks.
                val usePatch = patchTex != 0 && erase.track.isEmpty()
                program.setSamplerTexIdUniform("uPatch", if (usePatch) patchTex else maskTex, 2)
                program.setFloatsUniform("uUsePatch", floatArrayOf(if (usePatch) 1f else 0f))
                program.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e, presentationTimeUs)
            }
        }

        override fun release() {
            super.release()
            try {
                if (maskTex != 0) GLES20.glDeleteTextures(1, intArrayOf(maskTex), 0)
                if (patchTex != 0) GLES20.glDeleteTextures(1, intArrayOf(patchTex), 0)
                program.delete()
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e)
            }
        }
    }

    private companion object {
        /** Long side of the coverage texture: plenty for watermark edges, small enough to build on every resize. */
        const val MASK_SIDE = 512

        /** How far (frame width fraction) the object matte is widened. */
        const val GROW = 0.012f

        const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vUv;
void main() {
  gl_Position = aFramePosition;
  vUv = aFramePosition.xy * 0.5 + 0.5;
}
"""
        // Coverage rows start at the top of the frame, so the mask is read at (x, 1 - y).
        val FRAGMENT = """
precision highp float;
uniform sampler2D uTex;
uniform sampler2D uMask;
uniform sampler2D uPatch;
uniform float uUsePatch;
uniform vec2 uStep;
uniform vec2 uOff;
uniform float uSeed;
uniform float uGrow;
varying vec2 vUv;
float maskAt(vec2 p) {
  p -= uOff;
  float m = texture2D(uMask, vec2(p.x, 1.0 - p.y)).r;
  if (uGrow > 0.0) {
    m = max(m, texture2D(uMask, vec2(p.x + uGrow, 1.0 - p.y)).r);
    m = max(m, texture2D(uMask, vec2(p.x - uGrow, 1.0 - p.y)).r);
    m = max(m, texture2D(uMask, vec2(p.x, 1.0 - p.y + uGrow)).r);
    m = max(m, texture2D(uMask, vec2(p.x, 1.0 - p.y - uGrow)).r);
    m = clamp((m - 0.3) * 3.0, 0.0, 1.0);
  }
  return m;
}
float hash(vec2 p) { return fract(sin(dot(p + uSeed * 0.013, vec2(12.9898, 78.233))) * 43758.5453); }
void main() {
  vec4 c = texture2D(uTex, vUv);
  float m = maskAt(vUv);
  if (m < 0.002) { gl_FragColor = c; return; }
  if (uUsePatch > 0.5) {
    c.rgb = mix(c.rgb, texture2D(uPatch, vec2(vUv.x, 1.0 - vUv.y)).rgb, m);
    gl_FragColor = c;
    return;
  }
  vec3 sum = vec3(0.0);
  float ws = 0.0;
  float l1 = 0.0;
  float l2 = 0.0;
  for (int d = 0; d < ${Erasing.DIRECTIONS}; d++) {
    float a = float(d) * 6.2831853 / ${Erasing.DIRECTIONS}.0;
    vec2 dir = vec2(cos(a), sin(a)) * uStep;
    for (int i = 1; i <= ${Erasing.MAX_STEPS}; i++) {
      vec2 p = vUv + dir * float(i);
      if (p.x < 0.0 || p.x > 1.0 || p.y < 0.0 || p.y > 1.0) break;
      if (maskAt(p) < 0.01) {
        float w = 1.0 / float(i);
        vec3 s = texture2D(uTex, p).rgb;
        float l = dot(s, vec3(0.299, 0.587, 0.114));
        sum += s * w;
        l1 += l * w;
        l2 += l * l * w;
        ws += w;
        break;
      }
    }
  }
  if (ws > 0.0) {
    // Grain from the surroundings so a flat fill does not look like a smudge on noisy footage.
    float sd = sqrt(max(l2 / ws - (l1 / ws) * (l1 / ws), 0.0));
    vec3 fillRgb = sum / ws + (hash(vUv * 1000.0) - 0.5) * 1.6 * min(sd, 0.03);
    c.rgb = mix(c.rgb, fillRgb, m);
  }
  gl_FragColor = c;
}
"""
    }
}
