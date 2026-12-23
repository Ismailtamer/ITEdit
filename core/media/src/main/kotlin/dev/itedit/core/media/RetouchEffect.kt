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
import dev.itedit.core.timeline.Retouch

/**
 * Face retouch on the GPU (N-44): slims the lower face, enlarges the eyes, tints the lips, adds blush and whitens teeth
 * at the stored [dev.itedit.core.timeline.FaceMarks]. Runs on the source frame, before crop and mask. Positions come
 * in as 0..1 (y down) and are flipped here to the shader's y-up UVs; sizes are frame-heights.
 */
@OptIn(UnstableApi::class)
internal class RetouchEffect(private val retouch: Retouch) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(retouch, useHdr)

    private class Program(private val r: Retouch, useHdr: Boolean) : BaseGlShaderProgram(useHdr, /* texturePoolCapacity = */ 1) {
        private val program: GlProgram = try {
            GlProgram(VERTEX, FRAGMENT)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }

        init {
            val f = r.face
            program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            program.setFloatsUniform("uFace", floatArrayOf(f.cx, 1f - f.cy, f.halfW, f.halfH))
            program.setFloatsUniform("uEyeL", floatArrayOf(f.eyeLx, 1f - f.eyeLy))
            program.setFloatsUniform("uEyeR", floatArrayOf(f.eyeRx, 1f - f.eyeRy))
            program.setFloatUniform("uEyeRad", f.eyeR)
            program.setFloatsUniform("uMouth", floatArrayOf(f.mouthX, 1f - f.mouthY, f.mouthHalfW, f.mouthHalfH))
            program.setFloatUniform("uMouthIn", f.mouthInnerHalfH)
            program.setFloatsUniform("uCheekL", floatArrayOf(f.cheekLx, 1f - f.cheekLy))
            program.setFloatsUniform("uCheekR", floatArrayOf(f.cheekRx, 1f - f.cheekRy))
            program.setFloatsUniform("uSockL", floatArrayOf(f.sockLx, 1f - f.sockLy))
            program.setFloatsUniform("uSockR", floatArrayOf(f.sockRx, 1f - f.sockRy))
            program.setFloatUniform("uGaze", if (f.sockLx >= 0f) r.gaze else 0f)
            program.setFloatUniform("uSlim", r.slim)
            program.setFloatUniform("uEyes", r.eyes)
            program.setFloatUniform("uLips", r.lips)
            program.setFloatUniform("uBlush", r.blush)
            program.setFloatUniform("uTeeth", r.teeth)
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            program.setFloatUniform("uAspect", inputWidth.toFloat() / inputHeight)
            return Size(inputWidth, inputHeight)
        }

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
uniform float uAspect;
uniform vec4 uFace;
uniform vec2 uEyeL;
uniform vec2 uEyeR;
uniform float uEyeRad;
uniform vec4 uMouth;
uniform float uMouthIn;
uniform vec2 uCheekL;
uniform vec2 uCheekR;
uniform vec2 uSockL;
uniform vec2 uSockR;
uniform float uGaze;
uniform float uSlim;
uniform float uEyes;
uniform float uLips;
uniform float uBlush;
uniform float uTeeth;
varying vec2 vUv;

vec2 bulge(vec2 uv, vec2 e, float rad, float k) {
  vec2 d = (uv - e) * vec2(uAspect, 1.0);
  float q = length(d) / rad;
  return q < 1.0 ? e + (uv - e) * (1.0 - k * (1.0 - q * q)) : uv;
}

// Eye contact: draws the iris at [iris] where the middle of the eye opening [sock] is, and fills its old spot with the
// white of the eye, inside the opening only.
vec2 gazeFix(vec2 uv, vec2 iris, vec2 sock, float hw, float k) {
  vec2 A = vec2(uAspect, 1.0);
  vec2 d = (sock - iris) * k;
  float ri = hw * 0.5;
  float inEye = 1.0 - smoothstep(0.8, 1.0, length((uv - sock) * A / vec2(hw, hw * 0.45)));
  float toNew = 1.0 - smoothstep(ri * 0.8, ri * 1.15, length((uv - (iris + d)) * A));
  float toOld = 1.0 - smoothstep(ri * 0.8, ri * 1.15, length((uv - iris) * A));
  return uv + (d * toOld * (1.0 - toNew) - d * toNew) * inEye;
}

void main() {
  vec2 A = vec2(uAspect, 1.0);
  vec2 uv = vUv;
  // Slim: below the eye line, inside the face, sample slightly wider so the face reads narrower.
  float eyeY = (uEyeL.y + uEyeR.y) * 0.5;
  vec2 f = (uv - uFace.xy) * A / uFace.zw;
  float inside = 1.0 - smoothstep(0.75, 1.15, length(f));
  float jaw = smoothstep(eyeY, eyeY - uFace.w * 0.6, uv.y);
  uv.x = uFace.x + (uv.x - uFace.x) * (1.0 + 0.2 * uSlim * jaw * inside);
  // Eye contact.
  if (uGaze > 0.0) {
    float hw = uEyeRad / 1.8;
    uv = gazeFix(uv, uEyeL, uSockL, hw, uGaze);
    uv = gazeFix(uv, uEyeR, uSockR, hw, uGaze);
  }
  // Bigger eyes.
  uv = bulge(uv, uEyeL, uEyeRad * 1.8, 0.45 * uEyes);
  uv = bulge(uv, uEyeR, uEyeRad * 1.8, 0.45 * uEyes);
  vec4 c = texture2D(uTex, clamp(uv, 0.0, 1.0));
  vec3 rgb = c.rgb;
  float l = dot(rgb, vec3(0.2126, 0.7152, 0.0722));
  // Mouth: lips outside the open part, teeth inside it.
  vec2 m = (uv - uMouth.xy) * A;
  float outer = 1.0 - smoothstep(0.85, 1.15, length(m / vec2(uMouth.z * 0.95, max(uMouth.w, 0.001))));
  float open = step(0.004, uMouthIn);
  float inner = open * (1.0 - smoothstep(0.8, 1.0, length(m / vec2(uMouth.z * 0.8, max(uMouthIn, 0.001)))));
  float lipMask = outer * (1.0 - inner);
  vec3 lipCol = rgb * vec3(1.0, 0.55, 0.62) + vec3(0.12, 0.0, 0.03);
  rgb = mix(rgb, lipCol, lipMask * uLips * 0.75);
  float teethMask = inner * smoothstep(0.45, 0.7, l);
  rgb = mix(rgb, min(vec3(l * 1.12 + 0.04), vec3(1.0)), teethMask * uTeeth);
  // Blush on the cheeks.
  float rad = uFace.z * 0.35;
  vec2 ql = (uv - uCheekL) * A;
  vec2 qr = (uv - uCheekR) * A;
  float g = exp(-dot(ql, ql) / (rad * rad)) + exp(-dot(qr, qr) / (rad * rad));
  rgb = mix(rgb, rgb * vec3(1.08, 0.82, 0.88) + vec3(0.04, 0.0, 0.01), min(g, 1.0) * uBlush * 0.7);
  gl_FragColor = vec4(clamp(rgb, 0.0, 1.0), c.a);
}
"""
    }
}
