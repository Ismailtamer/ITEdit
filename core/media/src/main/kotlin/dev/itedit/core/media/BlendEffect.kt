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
import dev.itedit.core.timeline.BlendMode

/**
 * Layer blend mode (P2-05d) as a per-pixel color and alpha on the layer, so Media3's alpha-over compositor
 * produces screen or multiply. Same formulas as `BlendMath`; runs last in the layer's chain.
 */
@OptIn(UnstableApi::class)
internal class BlendEffect(private val mode: BlendMode) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(mode, useHdr)

    private class Program(mode: BlendMode, useHdr: Boolean) : BaseGlShaderProgram(useHdr, /* texturePoolCapacity = */ 1) {
        private val program: GlProgram = try {
            GlProgram(VERTEX, FRAGMENT)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }

        init {
            program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            program.setIntUniform("uMode", if (mode == BlendMode.MULTIPLY) 2 else 1)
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
uniform int uMode;
varying vec2 vUv;
void main() {
  vec4 c = texture2D(uTex, vUv);
  if (uMode == 1) {
    float m = max(c.r, max(c.g, c.b));
    gl_FragColor = m <= 0.00001 ? vec4(0.0) : vec4(c.rgb / m, c.a * m);
  } else {
    float m = min(c.r, min(c.g, c.b));
    float a = 1.0 - m;
    gl_FragColor = a <= 0.00001 ? vec4(0.0) : vec4((c.rgb - vec3(m)) / a, c.a * a);
  }
}
"""
    }
}
