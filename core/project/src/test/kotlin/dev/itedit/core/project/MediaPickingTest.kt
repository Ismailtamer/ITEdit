package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals

class MediaPickingTest {
    @Test fun selectionKeepsTapOrderAndRenumbers() {
        val s = PickerSelection().toggle("a").toggle("b").toggle("c")
        assertEquals(listOf(1, 2, 3), listOf("a", "b", "c").map(s::numberOf))
        val without = s.toggle("a")
        assertEquals(listOf("b", "c"), without.keys)
        assertEquals(0, without.numberOf("a"))
        assertEquals(1, without.numberOf("b"))
        assertEquals(0, without.clear().size)
    }

    @Test fun badgeDuration() {
        assertEquals("0:00", formatBadgeDuration(0))
        assertEquals("1:05", formatBadgeDuration(64_600_000))
        assertEquals("1:02:03", formatBadgeDuration(3_723_000_000))
    }

    @Test fun classifiesNewFormats() {
        assertEquals(ImportType.VIDEO, MediaTypes.classify(null, "clip.AVI"))
        assertEquals(ImportType.VIDEO, MediaTypes.classify("application/octet-stream", "cam.mts"))
        assertEquals(ImportType.AUDIO, MediaTypes.classify(null, "memo.amr"))
        assertEquals(ImportType.IMAGE, MediaTypes.classify(null, "photo.avif"))
        assertEquals(ImportType.SUBTITLE, MediaTypes.classify("text/plain", "film.ass"))
        assertEquals(ImportType.SUBTITLE, MediaTypes.classify("text/x-ssa", "noext"))
        assertEquals(ImportType.SUBTITLE, MediaTypes.classify(null, "yt.sbv"))
    }
}
