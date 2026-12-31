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

/**
 * Bundled gl-transitions (MIT, github.com/gl-transitions/gl-transitions): `assets/transitions/<Id>.glsl`, each with its
 * author in the first lines. They blend two pictures; ITEdit clips don't overlap, so each half dips to or from black:
 * the outgoing clip runs the shader into black, the incoming clip out of black.
 */
object GlTransitions {
    private const val DIR = "transitions"

    fun ids(context: Context): List<String> =
        context.applicationContext.assets.list(DIR).orEmpty().filter { it.endsWith(".glsl") }.map { it.removeSuffix(".glsl") }.sorted()

    /** "WindowBlinds" -> "Window Blinds". */
    fun label(id: String): String = id.replace(Regex("(?<=[a-z0-9])(?=[A-Z])"), " ")

    internal fun source(context: Context, id: String): String? =
        runCatching { context.applicationContext.assets.open("$DIR/${id.filter { it.isLetterOrDigit() }}.glsl").bufferedReader().use { it.readText() } }.getOrNull()
}

/** Draws the clip through a gl-transitions shader while a transition is running; other frames pass through. */
@OptIn(UnstableApi::class)
internal class GlTransitionShader(private val stepAt: (Long) -> Step?) : GlEffect {
    /** [id] shader, [outgoing] = into black, [progress] 0..1 within this half. */
    class Step(val id: String, val outgoing: Boolean, val progress: Float)

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(context, stepAt, useHdr)

    private class Program(private val context: Context, private val stepAt: (Long) -> Step?, useHdr: Boolean) :
        BaseGlShaderProgram(useHdr, /* texturePoolCapacity = */ 1) {
        private val programs = HashMap<String, GlProgram?>()
        private val plain: GlProgram = build(PLAIN) ?: throw VideoFrameProcessingException("Transition shader failed")
        private var ratio = 1f

        private fun build(fragment: String): GlProgram? = try {
            GlProgram(VERTEX, fragment).also {
                it.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            }
        } catch (e: GlUtil.GlException) {
            null
        }

        /** A shader that fails to compile on this phone shows the clip unchanged instead of failing the export. */
        private fun programFor(id: String): GlProgram? = programs.getOrPut(id) {
            GlTransitions.source(context, id)?.let { build(WRAP_HEAD + it + WRAP_TAIL) }
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            ratio = inputWidth.toFloat() / inputHeight
            return Size(inputWidth, inputHeight)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            val step = stepAt(presentationTimeUs)
            val glProgram = step?.let { programFor(it.id) }
            val p = glProgram ?: plain
            try {
                p.use()
                p.setSamplerTexIdUniform("uTex", inputTexId, 0)
                if (glProgram != null && step != null) {
                    p.setFloatUniform("progress", step.progress.coerceIn(0f, 1f))
                    p.setFloatUniform("ratio", ratio)
                    p.setFloatUniform("uOut", if (step.outgoing) 1f else 0f)
                }
                p.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e, presentationTimeUs)
            }
        }

        override fun release() {
            super.release()
            try {
                plain.delete()
                programs.values.forEach { it?.delete() }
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
        const val PLAIN = """
precision mediump float;
uniform sampler2D uTex;
varying vec2 vUv;
void main() { gl_FragColor = texture2D(uTex, vUv); }
"""
        const val WRAP_HEAD = """
precision highp float;
uniform sampler2D uTex;
uniform float progress;
uniform float ratio;
uniform float uOut;
varying vec2 vUv;
vec4 getFromColor(vec2 uv) {
  return uOut > 0.5 ? texture2D(uTex, clamp(uv, 0.0, 1.0)) : vec4(0.0, 0.0, 0.0, 1.0);
}
vec4 getToColor(vec2 uv) {
  return uOut > 0.5 ? vec4(0.0, 0.0, 0.0, 1.0) : texture2D(uTex, clamp(uv, 0.0, 1.0));
}
"""
        const val WRAP_TAIL = """
void main() {
  gl_FragColor = vec4(transition(vUv).rgb, 1.0);
}
"""
    }
}
