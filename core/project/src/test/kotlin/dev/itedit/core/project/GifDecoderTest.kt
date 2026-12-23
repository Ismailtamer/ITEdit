package dev.itedit.core.project

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals

class GifDecoderTest {
    // 6x4 GIF, three solid frames: red (100 ms), blue (200 ms), green (300 ms).
    private val gif = Base64.getDecoder().decode(
        "R0lGODlhBgAEAIEAAP8AAAAAAAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQECgAAACwAAAAABgAEAAAICwABCBxIsKDBgQEBACH5BAUUAAEALAAAAAAGAAQAgQAA/wAAAAAAAAAAAAgLAAEIHEiwoMGBAQEAIfkEBR4AAQAsAAAAAAYABACBAP8AAAAAAAAAAAAACAsAAQgcSLCgwYEBAQA7",
    )

    @Test fun readsSizeFramesAndDelays() {
        val d = GifDecoder(gif)
        assertEquals(6, d.width); assertEquals(4, d.height); assertEquals(3, d.frameCount)
        assertEquals(listOf(100, 200, 300), (0 until 3).map { d.delayMs(it) })
        assertEquals(600L, d.durationMs)
    }

    @Test fun rendersEveryPixelAndCanGoBack() {
        val d = GifDecoder(gif)
        val colours = (0 until 3).map { i -> d.render(i).toSet() }
        assertEquals(3, colours.map { it.single() }.toSet().size)
        assertEquals(colours[0], d.render(0).toSet()) // rewinds and decodes again
    }
}
