package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoudnessTest {

    private val base = ExportSettings(VideoCodec.H265, 1080, 30, 8_000_000, AspectRatio.LANDSCAPE_16_9)

    @Test
    fun offKeepsTheRenderedSound() {
        assertFalse(FfmpegArgs.needsFinish(base))
        val m4a = FfmpegArgs.convert(ExportFormat.M4A, "in.mp4", "o.m4a", base)
        assertTrue("-af" !in m4a && m4a.windowed(2).any { it == listOf("-c:a", "copy") })
    }

    @Test
    fun targetNormalizesEveryFormat() {
        val s = base.copy(loudness = -16)
        assertTrue(FfmpegArgs.needsFinish(s))
        val mp4 = FfmpegArgs.socialFinish("in.mp4", "o.mp4", s)
        // Not a social export: HEVC picture copied without the H.264 colour tags.
        assertTrue(mp4.windowed(2).any { it == listOf("-c:v", "copy") } && "-bsf:v" !in mp4)
        assertEquals(FfmpegArgs.loudnessFilter(-16), mp4[mp4.indexOf("-af") + 1])
        assertTrue("loudnorm=I=-16" in FfmpegArgs.loudnessFilter(-16))
        for (f in listOf(ExportFormat.M4A, ExportFormat.MP3, ExportFormat.WAV, ExportFormat.WEBM)) {
            assertTrue("-af" in FfmpegArgs.convert(f, "in.mp4", "o", s), f.name)
        }
        assertTrue("-af" !in FfmpegArgs.convert(ExportFormat.GIF, "in.mp4", "o.gif", s))
    }
}
