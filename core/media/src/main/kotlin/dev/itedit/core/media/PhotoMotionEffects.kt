package dev.itedit.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.opengl.GLES20
import android.opengl.GLUtils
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
import dev.itedit.core.project.PhotoMotionMath
import dev.itedit.core.project.PhotoMotionMath.LayerTransform
import dev.itedit.core.project.RenderPlan.Segment
import dev.itedit.core.timeline.Parallax

/** Ken Burns and 2.5D parallax (P3-07) as Media3 effects, shared by preview and export. */
@OptIn(UnstableApi::class)
internal object PhotoMotionEffects {

    fun video(item: Segment.Item): List<Effect> {
        val clock = SourceClock(item)
        val progress = { t: Long -> if (item.durationUs <= 0) 0f else clock.localUs(t).toFloat() / item.durationUs }
        item.kenBurns?.let { kb -> return listOf(MatrixTransformation { t -> ndc(PhotoMotionMath.kenBurnsTransform(kb, progress(t))) }) }
        item.parallax?.let { p ->
            return listOf(ParallaxEffect({ ParallaxLayers.load(it, item.media.id, p) }) { stored, t ->
                PhotoMotionMath.layerTransforms(p, stored?.depths ?: listOf(0.5f), progress(t))
            })
        }
        item.subjectZoom?.let { z ->
            return listOf(ParallaxEffect({ SubjectZoomLayers.load(it, z.matteId) }) { stored, t ->
                val c = stored?.center ?: (0.5f to 0.5f)
                if (stored == null) listOf(LayerTransform(1f, 0f, 0f)) else PhotoMotionMath.subjectTransforms(z, c.first, c.second, progress(t))
            })
        }
        return emptyList()
    }

    /** A [LayerTransform] (picture units, y down) as a Media3 NDC matrix (y up). */
    private fun ndc(t: LayerTransform) = Matrix().apply {
        setScale(t.scale, t.scale)
        postTranslate(2 * t.dx, -2 * t.dy)
    }
}

/**
 * Draws stored layers (depth layers from [ParallaxLayers] or the subject split from [SubjectZoomLayers]) in place of
 * the picture, back to front, each moved by [transforms]. Without layers on this device (e.g. a project moved from another phone before
 * it was analyzed again) the picture moves as one layer, like a Ken Burns.
 */
@OptIn(UnstableApi::class)
internal class ParallaxEffect(
    private val load: (Context) -> ParallaxLayers.Loaded?,
    private val transforms: (ParallaxLayers.Loaded?, Long) -> List<LayerTransform>,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        val stored = load(context)
        return Program(stored, { transforms(stored, it) }, useHdr)
    }

    private class Program(stored: ParallaxLayers.Loaded?, private val transforms: (Long) -> List<LayerTransform>, useHdr: Boolean) :
        BaseGlShaderProgram(useHdr, /* texturePoolCapacity = */ 1) {
        private val textures: IntArray = stored?.bitmaps?.let { upload(it) } ?: IntArray(0)

        private val program: GlProgram = try {
            GlProgram(VERTEX, FRAGMENT)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }

        init {
            program.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            program.setIntUniform("uCount", textures.size)
        }

        private fun upload(bitmaps: List<Bitmap>): IntArray = try {
            IntArray(bitmaps.size) { i ->
                val ids = IntArray(1)
                GLES20.glGenTextures(1, ids, 0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmaps[i], 0)
                GlUtil.checkGlError()
                ids[0]
            }
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        } finally {
            bitmaps.forEach { it.recycle() }
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size = Size(inputWidth, inputHeight)

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                program.use()
                val xf = transforms(presentationTimeUs)
                program.setSamplerTexIdUniform("uTex", inputTexId, 0)
                for (i in 0 until MAX) {
                    // Unused slots point at a real texture so every sampler is valid.
                    program.setSamplerTexIdUniform("uL$i", textures.getOrNull(i) ?: inputTexId, i + 1)
                    val t = xf.getOrNull(i) ?: xf.last()
                    program.setFloatsUniform("uX$i", floatArrayOf(t.scale, t.dx, t.dy))
                }
                program.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e, presentationTimeUs)
            }
        }

        override fun release() {
            super.release()
            try {
                if (textures.isNotEmpty()) GLES20.glDeleteTextures(textures.size, textures, 0)
                program.delete()
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e)
            }
        }
    }

    private companion object {
        const val MAX = Parallax.MAX_LAYERS

        const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vUv;
void main() {
  gl_Position = aFramePosition;
  vUv = aFramePosition.xy * 0.5 + 0.5;
}
"""
        // Layers are uploaded top row first (y down) and premultiplied; the input frame is y up.
        const val FRAGMENT = """
precision highp float;
uniform sampler2D uTex;
uniform sampler2D uL0;
uniform sampler2D uL1;
uniform sampler2D uL2;
uniform sampler2D uL3;
uniform vec3 uX0;
uniform vec3 uX1;
uniform vec3 uX2;
uniform vec3 uX3;
uniform int uCount;
varying vec2 vUv;
vec2 at(vec3 x, vec2 q) { return (q - 0.5 - x.yz) / x.x + 0.5; }
vec3 over(vec3 c, vec4 l) { return c * (1.0 - l.a) + l.rgb; }
void main() {
  vec2 q = vec2(vUv.x, 1.0 - vUv.y);
  vec3 c;
  if (uCount == 0) {
    vec2 s = at(uX0, q);
    c = texture2D(uTex, vec2(s.x, 1.0 - s.y)).rgb;
  } else {
    c = texture2D(uL0, at(uX0, q)).rgb;
    if (uCount > 1) c = over(c, texture2D(uL1, at(uX1, q)));
    if (uCount > 2) c = over(c, texture2D(uL2, at(uX2, q)));
    if (uCount > 3) c = over(c, texture2D(uL3, at(uX3, q)));
  }
  gl_FragColor = vec4(c, 1.0);
}
"""
    }
}
