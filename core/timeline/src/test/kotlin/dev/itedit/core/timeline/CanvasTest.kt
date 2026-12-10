package dev.itedit.core.timeline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class CanvasTest {
    private val tl = Timeline(
        tracks = listOf(
            Track("v1", TrackKind.VIDEO, listOf(Clip("a", "m", 0, 0, 1_000_000), Clip("b", "m", 1_000_000, 0, 1_000_000))),
            Track("o1", TrackKind.OVERLAY, listOf(Clip("o", "m", 0, 0, 1_000_000))),
        ),
    )

    @Test fun setsOneOrWholeTrackAndClears() {
        val blur = Canvas(CanvasKind.BLUR, blur = 0.8f)
        val one = Edits.setCanvas(tl, "a", blur)
        assertEquals(blur, one.findClip("a").second.canvas)
        assertNull(one.findClip("b").second.canvas)
        val all = Edits.setCanvas(tl, "a", blur, wholeTrack = true)
        assertEquals(listOf(blur, blur), all.track("v1").clips.map { it.canvas })
        assertNull(Edits.setCanvas(all, "b", null).findClip("b").second.canvas)
    }

    @Test fun layersAndLockedTracksRefuse() {
        assertFailsWith<EditException> { Edits.setCanvas(tl, "o", Canvas()) }
        val locked = tl.copy(tracks = tl.tracks.map { if (it.id == "v1") it.copy(locked = true) else it })
        assertFailsWith<EditException> { Edits.setCanvas(locked, "a", Canvas()) }
    }
}
