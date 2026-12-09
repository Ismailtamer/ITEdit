package dev.itedit.core.project

import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.EditException
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Timeline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CaptionBatchTest {
    private var n = 0
    private val ids = { "id${n++}" }

    /** Three captions: A [0,1s) "One", B [1s,2s) "Two", C [3s,4s) "Three", plus a video clip that must never move. */
    private fun doc(): ProjectDocument {
        val base = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty())
        val withVideo = base.copy(
            timeline = base.timeline.copy(
                tracks = base.timeline.tracks.map {
                    if (it.id == "v1") it.copy(clips = listOf(Clip("v", "m", 0, 0, 5_000_000))) else it
                },
            ),
        )
        val cues = listOf(SubtitleCue(0, 1_000_000, "One"), SubtitleCue(1_000_000, 2_000_000, "Two"), SubtitleCue(3_000_000, 4_000_000, "Three"))
        return Captions.import(withVideo, cues, ids).first
    }

    private fun ProjectDocument.cues() = Captions.cues(this, "s1")
    private fun ProjectDocument.idAt(i: Int) = timeline.track("s1").sortedClips[i].id
    private fun ProjectDocument.video() = timeline.track("v1").clips.single()

    @Test fun mergeUpJoinsWithCaptionAbove() {
        val d = doc()
        val out = CaptionBatch.mergeUp(d, listOf(d.idAt(1)))
        assertEquals(listOf(SubtitleCue(0, 2_000_000, "One\nTwo"), SubtitleCue(3_000_000, 4_000_000, "Three")), out.cues())
        assertEquals(d.video(), out.video())
    }

    @Test fun mergeDownSpansTheGap() {
        val d = doc()
        val out = CaptionBatch.mergeDown(d, listOf(d.idAt(1)))
        assertEquals(listOf(SubtitleCue(0, 1_000_000, "One"), SubtitleCue(1_000_000, 4_000_000, "Two\nThree")), out.cues())
    }

    @Test fun mergingARunCollapsesIntoOneAndLongTextUsesSpaces() {
        val d = doc()
        val up = CaptionBatch.mergeUp(d, listOf(d.idAt(1), d.idAt(2)))
        assertEquals(listOf(SubtitleCue(0, 4_000_000, "One\nTwo Three")), up.cues())
        val down = CaptionBatch.mergeDown(d, listOf(d.idAt(0), d.idAt(1)))
        assertEquals(listOf(SubtitleCue(0, 4_000_000, "One Two\nThree")), down.cues())
        assertEquals(1, up.captions.size)
    }

    @Test fun mergeAtEdgesDoesNothing() {
        val d = doc()
        assertEquals(d.cues(), CaptionBatch.mergeUp(d, listOf(d.idAt(0))).cues())
        assertEquals(d.cues(), CaptionBatch.mergeDown(d, listOf(d.idAt(2))).cues())
    }

    @Test fun splitCutsTextAtCursorOrNearestWord() {
        val empty = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty())
        val base = Captions.import(empty, listOf(SubtitleCue(0, 2_000_000, "Hello big world")), ids).first
        val id = base.idAt(0)
        val (atWord, newId) = CaptionBatch.split(base, id, 1_000_000, ids)
        assertEquals(listOf(SubtitleCue(0, 1_000_000, "Hello"), SubtitleCue(1_000_000, 2_000_000, "big world")), atWord.cues())
        assertEquals(1_000_000, atWord.timeline.findClip(newId).second.startUs)
        val (atCursor, _) = CaptionBatch.split(base, id, 1_000_000, ids, textCut = 9)
        assertEquals(listOf("Hello big", "world"), atCursor.cues().map { it.text })
        assertFailsWith<EditException> { CaptionBatch.split(base, id, 2_000_000, ids) }
    }

    @Test fun splitDoesNotChangeADuplicateSharingTheText() {
        val d = doc()
        val dup = d.copy(timeline = Edits.duplicate(d.timeline, d.idAt(2), "dup"))
        val (out, _) = CaptionBatch.split(dup, d.idAt(2), 3_500_000, ids)
        assertEquals("Three", Captions.text(out, out.timeline.findClip("dup").second))
    }

    @Test fun splitInHalfSplitsEverySelected() {
        val d = doc()
        val out = CaptionBatch.splitInHalf(d, listOf(d.idAt(0), d.idAt(2)), ids)
        assertEquals(listOf(0L, 500_000, 1_000_000, 3_000_000, 3_500_000), out.cues().map { it.startUs })
    }

    @Test fun shiftMovesSelectedOnlyAndRejectsOverlaps() {
        val d = doc()
        val out = CaptionBatch.shift(d, listOf(d.idAt(2)), 500_000)
        assertEquals(3_500_000, out.cues()[2].startUs)
        assertEquals(d.video(), out.video())
        // Shifting A and B together by +1s still fits (B moves into the gap before C).
        assertEquals(listOf(1_000_000L, 2_000_000, 3_000_000), CaptionBatch.shift(d, listOf(d.idAt(0), d.idAt(1)), 1_000_000).cues().map { it.startUs })
        assertFailsWith<EditException> { CaptionBatch.shift(d, listOf(d.idAt(0)), 500_000) }
        assertFailsWith<EditException> { CaptionBatch.shift(d, listOf(d.idAt(0)), -100_000) }
    }

    @Test fun deleteNeverRipplesAndPrunesText() {
        val d = doc()
        val out = CaptionBatch.delete(d, listOf(d.idAt(0), d.idAt(1)))
        assertEquals(listOf(SubtitleCue(3_000_000, 4_000_000, "Three")), out.cues())
        assertEquals(1, out.captions.size)
        assertEquals(d.video(), out.video())
    }

    @Test fun lockedTrackIsRefused() {
        val d = doc().let { it.copy(timeline = Edits.setTrackLocked(it.timeline, "s1", true)) }
        assertFailsWith<EditException> { CaptionBatch.delete(d, listOf(d.idAt(0))) }
        assertFailsWith<EditException> { CaptionBatch.mergeUp(d, listOf(d.idAt(1))) }
    }
}
