package dev.itedit.core.media

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal const val FX_VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vUv;
void main() {
  gl_Position = aFramePosition;
  vUv = aFramePosition.xy * 0.5 + 0.5;
}
"""

/** The shader failed to compile or link; [message] is the driver's log. */
class ShaderCompileException(message: String) : Exception(message)

/**
 * Runs one fragment shader on a picture in an off-screen GL context. Used to check an imported community effect
 * before it is saved (does it compile, how long does a frame take) and to draw its picker thumbnail.
 */
object ShaderRender {
    class Output(val pixels: IntArray, val msPerFrame: Float)

    /** Renders [src] (ARGB, [w] x [h]) through [fragment] [frames] times at time [timeSec]; returns the last frame. */
    @Synchronized
    fun render(
        fragment: String, src: IntArray, w: Int, h: Int, strength: Float, timeSec: Float,
        params: FloatArray, color: FloatArray, frames: Int = 1,
    ): Output {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "EGL init failed" }
        var context = EGL14.EGL_NO_CONTEXT
        var surface = EGL14.EGL_NO_SURFACE
        var program = 0
        val tex = IntArray(1)
        try {
            val configs = arrayOfNulls<EGLConfig>(1)
            val n = IntArray(1)
            val attrs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE,
            )
            check(EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, n, 0) && n[0] > 0) { "No GL config" }
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            surface = EGL14.eglCreatePbufferSurface(display, configs[0], intArrayOf(EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "GL context failed" }

            program = link(FX_VERTEX, fragment)
            // Shader coordinates have their origin bottom left, so the picture goes up flipped and comes back flipped.
            val flipped = IntArray(w * h) { src[(h - 1 - it / w) * w + it % w] }
            GLES20.glGenTextures(1, tex, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex[0])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            val bmp = Bitmap.createBitmap(flipped, w, h, Bitmap.Config.ARGB_8888)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            bmp.recycle()

            GLES20.glViewport(0, 0, w, h)
            GLES20.glUseProgram(program)
            val quad = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                .put(floatArrayOf(-1f, -1f, 0f, 1f, 1f, -1f, 0f, 1f, -1f, 1f, 0f, 1f, 1f, 1f, 0f, 1f)).also { it.position(0) }
            val pos = GLES20.glGetAttribLocation(program, "aFramePosition")
            GLES20.glEnableVertexAttribArray(pos)
            GLES20.glVertexAttribPointer(pos, 4, GLES20.GL_FLOAT, false, 0, quad)
            fun loc(name: String) = GLES20.glGetUniformLocation(program, name)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glUniform1i(loc("uTex"), 0)
            GLES20.glUniform2f(loc("uRes"), w.toFloat(), h.toFloat())
            GLES20.glUniform1f(loc("uTime"), timeSec)
            GLES20.glUniform1f(loc("uI"), strength)
            GLES20.glUniform4f(loc("uP"), params[0], params[1], params[2], params[3])
            GLES20.glUniform3f(loc("uCol"), color[0], color[1], color[2])
            GLES20.glUniform2f(loc("uDir"), 1f, 0f)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4) // warm-up: driver compiles lazily
            GLES20.glFinish()
            val t0 = System.nanoTime()
            repeat(frames.coerceAtLeast(1)) { GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4) }
            GLES20.glFinish()
            val ms = (System.nanoTime() - t0) / 1_000_000f / frames.coerceAtLeast(1)

            val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
            val out = IntArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                val o = ((h - 1 - y) * w + x) * 4
                val r = buf.get(o).toInt() and 0xFF
                val g = buf.get(o + 1).toInt() and 0xFF
                val b = buf.get(o + 2).toInt() and 0xFF
                out[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            return Output(out, ms)
        } finally {
            if (program != 0) GLES20.glDeleteProgram(program)
            if (tex[0] != 0) GLES20.glDeleteTextures(1, tex, 0)
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
        }
    }

    private fun link(vertex: String, fragment: String): Int {
        val vs = compile(GLES20.GL_VERTEX_SHADER, vertex)
        val fs = compile(GLES20.GL_FRAGMENT_SHADER, fragment)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, vs)
        GLES20.glAttachShader(p, fs)
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        val log = GLES20.glGetProgramInfoLog(p)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (ok[0] == 0) {
            GLES20.glDeleteProgram(p)
            throw ShaderCompileException(log.trim())
        }
        return p
    }

    private fun compile(type: Int, source: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, source)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(s)
            GLES20.glDeleteShader(s)
            throw ShaderCompileException(log.trim())
        }
        return s
    }
}
