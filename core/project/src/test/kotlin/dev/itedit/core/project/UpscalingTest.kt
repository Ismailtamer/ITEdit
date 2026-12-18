package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpscalingTest {
    @Test fun tilesCoverEveryPixelExactlyOnce() {
        for ((w, h) in listOf(1 to 1, 50 to 70, 128 to 128, 300 to 129, 640 to 360)) {
            val seen = Array(h) { IntArray(w) }
            for (t in Upscaling.tiles(w, h)) {
                // The kept part lies inside the 128 window (padded when the picture is smaller).
                assertTrue(t.keepX >= t.x && t.keepX + t.keepW <= t.x + Upscaling.TILE, "x $w x $h $t")
                assertTrue(t.keepY >= t.y && t.keepY + t.keepH <= t.y + Upscaling.TILE, "y $w x $h $t")
                for (y in t.keepY until t.keepY + t.keepH) for (x in t.keepX until t.keepX + t.keepW) seen[y][x]++
            }
            assertTrue(seen.all { row -> row.all { it == 1 } }, "coverage $w x $h")
        }
    }

    @Test fun windowsStayInsideBigPictures() {
        for (t in Upscaling.tiles(640, 360)) {
            assertTrue(t.x >= 0 && t.x + Upscaling.TILE <= 640 && t.y >= 0 && t.y + Upscaling.TILE <= 360)
        }
    }

    @Test fun targetSizeKeepsShapeAndIsEven() {
        assertEquals(1920 to 1080, Upscaling.targetSize(1280, 720, UpscaleTarget.HD))
        assertEquals(1080 to 1920, Upscaling.targetSize(540, 960, UpscaleTarget.HD))
        assertNull(Upscaling.targetSize(1920, 1080, UpscaleTarget.HD))
        assertEquals(3840 to 2160, Upscaling.targetSize(1920, 1080, UpscaleTarget.UHD))
    }

    @Test fun videoInputIsAQuarterOfTheTarget() {
        assertEquals(480 to 270, Upscaling.videoInputSize(1920, 1080, UpscaleTarget.HD))
        assertEquals(320 to 180, Upscaling.videoInputSize(320, 180, UpscaleTarget.HD))
    }

    @Test fun photoInputShrinksOnlyWhenHuge() {
        assertEquals(1000 to 800, Upscaling.photoInputSize(1000, 800))
        val (w, h) = Upscaling.photoInputSize(4000, 3000)
        assertTrue(w.toLong() * h * 16 <= 24_000_000L)
    }
}
