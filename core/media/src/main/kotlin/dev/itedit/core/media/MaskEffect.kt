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
import dev.itedit.core.project.RenderPlan.Segment
import dev.itedit.core.timeline.Mask
import dev.itedit.core.timeline.MaskOp
import dev.itedit.core.timeline.MaskShape

/**
 * Shape mask (P2-12), same math as `MaskMath`. Coverage rides in the frame's alpha, so stacked masks (N-30) are
 * one pass each: the first sets it ([op] null), each extra one combines with it by its op. Layers keep the
 * coverage as alpha; on the main track ([toBlack], last pass only) nothing is underneath, so it fades to black.
 */
@OptIn(UnstableApi::class)
internal class MaskEffect(
    private val mask: Mask,
    private val toBlack: Boolean,
    private val item: Segment.Item,
    private val op: MaskOp? = null,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(mask, toBlack, item, op, useHdr)

    private class Program(private val mask: Mask, toBlack: Boolean, private val item: Segment.Item, op: MaskOp?, useHdr: Boolean) :
        BaseGlShaderProgram(useHdr, /* texturePoolCapacity = */ 1) {
        /** Set when the first mask's settings are keyframed (P2-13): uniforms then follow the clip's source time. */
        private val clock = if (op == null && item.props.maskAnimated) SourceClock(item) else null

        private val program: GlProgram = try {
            GlProgram(VERTEX, FRAGMENT)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }

        init {
            program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            program.setIntUniform("uShape", mask.shape.ordinal)
            program.setFloatUniform("uRound", mask.roundness)
            setGeometry(mask)
            program.setFloatUniform("uInvert", if (mask.invert) 1f else 0f)
            program.setFloatUniform("uToBlack", if (toBlack) 1f else 0f)
            program.setFloatUniform("uOp", if (op == null) 0f else op.ordinal + 1f)
            program.setFloatUniform("uExpand", mask.expand)
        }

        private fun setGeometry(m: Mask) {
            program.setFloatsUniform("uCenter", floatArrayOf(m.centerX, m.centerY))
            program.setFloatsUniform("uSize", floatArrayOf(m.width, m.height))
            program.setFloatUniform("uRot", -m.rotation * Math.PI.toFloat() / 180f)
            program.setFloatUniform("uFeather", m.feather * 0.5f + 1e-4f)
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            program.setFloatUniform("uAspect", inputWidth.toFloat() / inputHeight)
            return Size(inputWidth, inputHeight)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                program.use()
                clock?.let { setGeometry(item.props.maskAt(mask, it.sourceUs(presentationTimeUs))) }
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
            check(MaskShape.entries.map { it.ordinal } == listOf(0, 1, 2, 3, 4, 5)) { "Shader shape ids out of date" }
            check(MaskOp.entries == listOf(MaskOp.ADD, MaskOp.SUBTRACT, MaskOp.INTERSECT)) { "Shader op ids out of date" }
        }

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
uniform int uShape;
uniform vec2 uCenter;
uniform vec2 uSize;
uniform float uRot;
uniform float uFeather;
uniform float uRound;
uniform float uInvert;
uniform float uToBlack;
uniform float uAspect;
uniform float uOp;
uniform float uExpand;
varying vec2 vUv;
float dot2(vec2 v) { return dot(v, v); }
float heart(vec2 p) {
  p.x = abs(p.x);
  if (p.y + p.x > 1.0) return sqrt(dot2(p - vec2(0.25, 0.75))) - sqrt(2.0) / 4.0;
  return sqrt(min(dot2(p - vec2(0.0, 1.0)), dot2(p - 0.5 * max(p.x + p.y, 0.0)))) * sign(p.x - p.y);
}
float star(vec2 p, float r, float rf) {
  vec2 k1 = vec2(0.809016994375, -0.587785252292);
  vec2 k2 = vec2(-k1.x, k1.y);
  p.x = abs(p.x);
  p -= 2.0 * max(dot(k1, p), 0.0) * k1;
  p -= 2.0 * max(dot(k2, p), 0.0) * k2;
  p.x = abs(p.x);
  p.y -= r;
  vec2 ba = rf * vec2(-k1.y, k1.x) - vec2(0.0, 1.0);
  float h = clamp(dot(p, ba) / dot(ba, ba), 0.0, r);
  return length(p - ba * h) * sign(p.y * ba.x - p.x * ba.y);
}
void main() {
  vec4 c = texture2D(uTex, vUv);
  vec2 q = vec2((vUv.x - uCenter.x) * uAspect, (1.0 - vUv.y) - uCenter.y);
  float cr = cos(uRot);
  float sr = sin(uRot);
  vec2 p = vec2(q.x * cr - q.y * sr, q.x * sr + q.y * cr);
  vec2 h = uSize * 0.5;
  float d;
  if (uShape == 0) {
    d = p.y;
  } else if (uShape == 1) {
    d = abs(p.y) - h.y;
  } else if (uShape == 2) {
    d = (length(p / h) - 1.0) * min(h.x, h.y);
  } else if (uShape == 3) {
    float rad = uRound * min(h.x, h.y);
    vec2 b = abs(p) - h + rad;
    d = length(max(b, 0.0)) + min(max(b.x, b.y), 0.0) - rad;
  } else if (uShape == 4) {
    d = heart(vec2(p.x, -p.y) / uSize.y + vec2(0.0, 0.5)) * uSize.y;
  } else {
    d = star(vec2(p.x, -p.y), h.y, 0.5);
  }
  d -= uExpand;
  float a = 1.0 - smoothstep(-uFeather * 0.5, uFeather * 0.5, d);
  a = mix(a, 1.0 - a, uInvert);
  float cov;
  if (uOp < 0.5) cov = c.a * a;
  else if (uOp < 1.5) cov = max(c.a, a);
  else if (uOp < 2.5) cov = c.a * (1.0 - a);
  else cov = c.a * a;
  gl_FragColor = mix(vec4(c.rgb, cov), vec4(c.rgb * cov, 1.0), uToBlack);
}
"""
    }
}
