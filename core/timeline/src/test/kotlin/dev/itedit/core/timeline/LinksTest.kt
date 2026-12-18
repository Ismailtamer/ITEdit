package dev.itedit.core.timeline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LinksTest {
    private fun tl() = Timeline.empty().let {
        it.copy(tracks = listOf(
            Track("v1", TrackKind.VIDEO, clips = listOf(Clip("v", "m", 0, 0, 4_000_000, speed = Speed()))),
            Track("t1", TrackKind.AUDIO, clips = listOf(Clip("a", "m", 0, 0, 4_000_000, speed = Speed()))),
        ))
    }

    @Test fun splitCutsLinkedClipsTogether() {
        val linked = Links.link(tl(), setOf("v", "a"), "L")
        var n = 0
        val t = Links.split(linked, "v", 2_000_000, { "n${n++}" }, { "L2" })
        assertEquals(2, t.tracks[0].clips.size)
        assertEquals(2, t.tracks[1].clips.size)
        assertEquals("L", t.tracks[0].clips[0].linkId)
        assertEquals("L2", t.tracks[1].clips[1].linkId)
    }

    @Test fun deleteRemovesGroupAndUnlinkClears() {
        val linked = Links.link(tl(), setOf("v", "a"), "L")
        assertEquals(0, Links.delete(linked, "a").tracks.sumOf { it.clips.size })
        assertNull(Links.unlink(linked, setOf("v")).tracks[1].clips[0].linkId)
    }
}
