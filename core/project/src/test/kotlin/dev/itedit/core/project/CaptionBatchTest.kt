package dev.itedit.core.project

import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.EditException
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.FrameRate
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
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
        val out = CaptionBatch.shift(d, listOf(d.idAt(2)), 15)
        assertEquals(3_500_000, out.cues()[2].startUs)
        assertEquals(d.video(), out.video())
        // Shifting A and B together by +1s still fits (B moves into the gap before C).
        assertEquals(listOf(1_000_000L, 2_000_000, 3_000_000), CaptionBatch.shift(d, listOf(d.idAt(0), d.idAt(1)), 30).cues().map { it.startUs })
        assertFailsWith<EditException> { CaptionBatch.shift(d, listOf(d.idAt(0)), 15) }
        assertFailsWith<EditException> { CaptionBatch.shift(d, listOf(d.idAt(0)), -3) }
        // Video ids are ignored: shift only moves captions.
        assertEquals(d.video(), CaptionBatch.shift(d, listOf("v"), 15).video())
    }

    @Test fun shiftIsWholeFramesAtNtscRates() {
        val ntsc = FrameRate(30000, 1001)
        val base = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty(ntsc))
        val d = Captions.import(base, listOf(SubtitleCue(ntsc.timeOfFrame(1), ntsc.timeOfFrame(10), "x")), ids).first
        assertEquals(ntsc.timeOfFrame(1), d.cues().single().startUs)
        // Frame 2 starts at 66733 µs (rounded down); FrameRate.frameAt would floor that back to frame 1.
        val once = CaptionBatch.shift(d, listOf(d.idAt(0)), 1)
        assertEquals(ntsc.timeOfFrame(2), once.cues().single().startUs)
        assertEquals(ntsc.timeOfFrame(3), CaptionBatch.shift(once, listOf(d.idAt(0)), 1).cues().single().startUs)
        assertEquals(0L, CaptionBatch.shift(d, listOf(d.idAt(0)), -1).cues().single().startUs)
        assertEquals(15L, CaptionBatch.framesIn(ntsc, 0.5))
    }

    @Test fun mergingSplitHalvesDoesNotRepeatText() {
        val d = doc()
        val split = d.copy(timeline = Edits.split(d.timeline, d.idAt(2), 3_500_000, "half"))
        val out = CaptionBatch.mergeDown(split, listOf(split.idAt(2)))
        assertEquals(SubtitleCue(3_000_000, 4_000_000, "Three"), out.cues().last())
    }

    @Test fun mergeDoesNotChangeADuplicateOnAnotherTrack() {
        val d = doc()
        val withS2 = d.copy(timeline = d.timeline.copy(tracks = d.timeline.tracks + Track("s2", TrackKind.SUBTITLE)))
        val dup = withS2.copy(timeline = Edits.move(Edits.duplicate(withS2.timeline, d.idAt(0), "dup"), "dup", 0, "s2"))
        val out = CaptionBatch.mergeDown(dup, listOf(d.idAt(0)))
        assertEquals("One", Captions.text(out, out.timeline.findClip("dup").second))
        assertEquals("One\nTwo", out.cues().first().text)
    }

    @Test fun wordBreakNeverCutsAnEmoji() {
        assertEquals(2, CaptionBatch.wordBreakNear("🎉🎉🎉", 0.5))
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

    @Test
    fun setTextApplyToAllChangesEveryCaptionWithTheSameText() {
        val d = Captions.import(doc(), listOf(SubtitleCue(5_000_000, 6_000_000, "One")), ids).first
        val one = d.timeline.tracks.flatMap { it.clips }.filter { Captions.isCaption(it) && Captions.text(d, it) == "One" }
        assertEquals(2, one.size)
        val only = CaptionBatch.setText(d, one[0].id, "Uno", applyToAll = false, newId = ids)
        assertEquals(listOf("Uno", "One"), one.map { c -> Captions.text(only, only.timeline.tracks.flatMap { it.clips }.first { it.id == c.id }) })
        val all = CaptionBatch.setText(d, one[0].id, "Uno", applyToAll = true, newId = ids)
        val texts = all.timeline.tracks.flatMap { it.clips }.filter { Captions.isCaption(it) }.map { Captions.text(all, it) }
        assertEquals(2, texts.count { it == "Uno" })
        assertEquals(0, texts.count { it == "One" })
    }
}
