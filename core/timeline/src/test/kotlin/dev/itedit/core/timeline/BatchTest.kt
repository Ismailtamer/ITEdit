package dev.itedit.core.timeline

import kotlin.test.Test
import kotlin.test.assertEquals

class BatchTest {
    private val sec = US_PER_SECOND
    private fun timeline(ripple: Boolean = true) = Timeline(
        tracks = listOf(
            Track("v1", TrackKind.VIDEO, listOf(Clip("a", "m", 0, 0, 2 * sec), Clip("b", "m", 2 * sec, 0, 2 * sec), Clip("c", "m", 4 * sec, 0, 2 * sec))),
            Track("t1", TrackKind.TEXT, listOf(Clip("title", "title:1", 7 * sec, 0, sec))),
            Track("t2", TrackKind.TEXT, listOf(Clip("locked", "title:2", 0, 0, sec)), locked = true),
        ),
        frameRate = FrameRate.FPS_30,
        rippleEnabled = ripple,
    )

    @Test fun deleteRemovesEverySelectedClipAndRipplesTheRest() {
        val t = Batch.delete(timeline(), setOf("a", "c", "locked", "gone"))
        val main = t.track("v1").sortedClips
        assertEquals(listOf("b"), main.map { it.id })
        assertEquals(0L, main.single().startUs)
        assertEquals(listOf("locked"), t.track("t2").clips.map { it.id }, "locked lane is untouched")
        assertEquals(3 * sec, t.findClip("title").second.startUs, "ripple pulls later lanes by both deletions")
    }

    @Test fun duplicatePutsEachCopyRightAfterItsClip() {
        var n = 0
        val t = Batch.duplicate(timeline(), setOf("a", "b"), { "copy${n++}" })
        val main = t.track("v1").sortedClips
        assertEquals(listOf("a", "copy1", "b", "copy0", "c"), main.map { it.id })
        assertEquals(listOf(0L, 2, 4, 6, 8).map { it * sec }, main.map { it.startUs })
    }

    @Test fun editableSkipsLockedAndMissingAndSortsLatestFirst() {
        assertEquals(listOf("title", "c", "a"), Batch.editable(timeline(), setOf("a", "c", "title", "locked", "x")))
        assertEquals(setOf("a", "locked"), Batch.existing(timeline(), setOf("a", "locked", "x")))
    }
}
