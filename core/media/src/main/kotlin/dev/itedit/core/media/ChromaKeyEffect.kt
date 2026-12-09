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
import dev.itedit.core.project.ChromaMath
import dev.itedit.core.timeline.ChromaKey

/** Green/blue-screen key for layer clips (P2-05b). Same math as [ChromaMath], plus spill removal. */
@OptIn(UnstableApi::class)
internal class ChromaKeyEffect(private val key: ChromaKey) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(key, useHdr)

    private class Program(key: ChromaKey, useHdr: Boolean) : BaseGlShaderProgram(useHdr, /* texturePoolCapacity = */ 1) {
        private val program: GlProgram = try {
            GlProgram(VERTEX, FRAGMENT)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }

        init {
            program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            program.setFloatsUniform("uKey", ChromaMath.keyRgb(key))
            program.setFloatUniform("uLo", key.similarity * 0.5f)
            program.setFloatUniform("uHi", key.similarity * 0.5f + key.smoothness * 0.5f + 1e-4f)
            program.setFloatUniform("uSpill", key.spill)
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size = Size(inputWidth, inputHeight)

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                program.use()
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
uniform vec3 uKey;
uniform float uLo;
uniform float uHi;
uniform float uSpill;
varying vec2 vUv;
vec2 cbcr(vec3 c) {
  return vec2(-0.1687 * c.r - 0.3313 * c.g + 0.5 * c.b, 0.5 * c.r - 0.4187 * c.g - 0.0813 * c.b);
}
void main() {
  vec4 c = texture2D(uTex, vUv);
  vec2 k = cbcr(uKey);
  vec2 p = cbcr(c.rgb);
  float a = smoothstep(uLo, uHi, distance(p, k));
  // Spill: remove the part of the pixel's chroma that points toward the key color.
  vec2 dir = normalize(k);
  float proj = max(dot(p, dir), 0.0);
  p -= dir * proj * uSpill;
  float y = 0.299 * c.r + 0.587 * c.g + 0.114 * c.b;
  vec3 rgb = vec3(y + 1.402 * p.y, y - 0.344136 * p.x - 0.714136 * p.y, y + 1.772 * p.x);
  gl_FragColor = vec4(clamp(rgb, 0.0, 1.0), c.a * a);
}
"""
    }
}
