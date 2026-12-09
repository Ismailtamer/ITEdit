package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProxiesTest {

    private fun video(w: Int, h: Int, fpsMilli: Int = 30_000, kind: MediaKind = MediaKind.VIDEO) =
        MediaRef(id = "a/b:c-1", kind = kind, displayName = "v", originalUri = "content://v", width = w, height = h, frameRateMilli = fpsMilli)

    @Test fun `4K in either orientation needs a proxy`() {
        assertTrue(Proxies.needsProxy(video(3840, 2160)))
        assertTrue(Proxies.needsProxy(video(2160, 3840)))
        assertTrue(Proxies.needsProxy(video(2560, 1440)))
    }

    @Test fun `1080p at normal rates plays from the original`() {
        assertFalse(Proxies.needsProxy(video(1920, 1080)))
        assertFalse(Proxies.needsProxy(video(1080, 1920, 60_000)))
        assertFalse(Proxies.needsProxy(video(1280, 720, 59_940)))
    }

    @Test fun `high frame rate HD needs a proxy, low res does not`() {
        assertTrue(Proxies.needsProxy(video(1920, 1080, 120_000)))
        assertTrue(Proxies.needsProxy(video(1280, 720, 240_000)))
        assertFalse(Proxies.needsProxy(video(854, 480, 240_000)))
    }

    @Test fun `images and audio never get proxies`() {
        assertFalse(Proxies.needsProxy(video(4000, 3000, kind = MediaKind.IMAGE)))
        assertFalse(Proxies.needsProxy(video(0, 0, kind = MediaKind.AUDIO)))
    }

    @Test fun `file name is safe and stable`() {
        assertEquals("abc-1.mp4", Proxies.fileName(video(1, 1)))
    }
}
