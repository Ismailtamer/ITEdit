package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SocialExportTest {
    @Test fun presetIs1080p30H264WithBandedBitrate() {
        val s = ExportSettings.clearSocial(AspectRatio.PORTRAIT_9_16)
        assertEquals(listOf(1080, 30, VideoCodec.H264, true), listOf(s.shortSide, s.fps, s.codec, s.social))
        assertEquals(1080 to 1920, s.size)
        assertEquals(6_220_800, s.bitrateBps)
        assertEquals(3_499_200, ExportSettings.clearSocial(AspectRatio.SQUARE_1_1).bitrateBps)
        assertEquals(AspectRatio.LANDSCAPE_16_9, ExportSettings.clearSocial(AspectRatio.CINEMA_235).aspect)
        assertEquals(8_000_000, ExportSettings.socialBitrate(3840 to 2160))
        assertEquals(3_000_000, ExportSettings.socialBitrate(640 to 360))
    }

    @Test fun finishCopiesOrDenoisesAndAlwaysFaststarts() {
        val copy = FfmpegArgs.socialFinish("in.mp4", "out.mp4", ExportSettings.clearSocial(AspectRatio.SQUARE_1_1))
        assertTrue(copy.windowed(2).any { it == listOf("-c:v", "copy") } && copy.windowed(2).any { it == listOf("-movflags", "+faststart") })
        assertTrue(copy.any { "colour_primaries=1" in it })
        val dn = FfmpegArgs.socialFinish("in.mp4", "out.mp4", ExportSettings.clearSocial(AspectRatio.SQUARE_1_1, denoise = true))
        assertTrue(dn.any { it.startsWith("atadenoise=") } && "libopenh264" in dn && "+faststart" in dn)
        assertFalse(dn.any { "hqdn3d" in it })
    }

    @Test fun socialDenoiseUsesLgplAtadenoiseNeverGplHqdn3d() {
        val args = FfmpegArgs.socialFinish("in.mp4", "out.mp4", ExportSettings(social = true, socialDenoise = true))
        assertTrue(args.any { "atadenoise=" in it })
        assertFalse(args.any { "hqdn3d" in it })
    }
}
