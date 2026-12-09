package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FfmpegArgsTest {

    private val settings = ExportSettings(shortSide = 1080, fps = 30, bitrateBps = 9_000_000)

    @Test
    fun webmUsesVp9AndOpus() {
        val a = FfmpegArgs.convert(ExportFormat.WEBM, "in.mp4", "out.webm", settings)
        assertEquals(listOf("-y", "-hide_banner", "-i", "in.mp4"), a.take(4))
        assertEquals("out.webm", a.last())
        assertEquals("libvpx-vp9", a[a.indexOf("-c:v") + 1])
        assertEquals("6030000", a[a.indexOf("-b:v") + 1])
        assertEquals("libopus", a[a.indexOf("-c:a") + 1])
    }

    @Test
    fun gifCapsFpsAndSize() {
        val f = FfmpegArgs.gifFilter(settings)
        assertTrue(f.startsWith("[0:v]fps=15,scale=480:-2:"), f)
        assertTrue("palettegen" in f && "paletteuse" in f)
        val portrait = FfmpegArgs.gifFilter(settings.copy(aspect = AspectRatio.PORTRAIT_9_16, fps = 12))
        assertTrue(portrait.startsWith("[0:v]fps=12,scale=-2:480:"), portrait)
        val a = FfmpegArgs.convert(ExportFormat.GIF, "in.mp4", "out.gif", settings)
        assertTrue("-an" in a && a[a.indexOf("-loop") + 1] == "0")
    }

    @Test
    fun audioOnlyDropsVideo() {
        val mp3 = FfmpegArgs.convert(ExportFormat.MP3, "i", "o.mp3", settings)
        assertTrue("-vn" in mp3 && "libmp3lame" in mp3)
        val m4a = FfmpegArgs.convert(ExportFormat.M4A, "i", "o.m4a", settings)
        assertEquals("copy", m4a[m4a.indexOf("-c:a") + 1])
        assertTrue("pcm_s16le" in FfmpegArgs.convert(ExportFormat.WAV, "i", "o.wav", settings))
        assertFailsWith<IllegalStateException> { FfmpegArgs.convert(ExportFormat.MP4, "i", "o", settings) }
    }

    @Test
    fun progressIsClamped() {
        assertEquals(0.5f, FfmpegArgs.progress(5_000.0, 10_000_000))
        assertEquals(1f, FfmpegArgs.progress(20_000.0, 10_000_000))
        assertEquals(0f, FfmpegArgs.progress(1.0, 0))
    }
}
