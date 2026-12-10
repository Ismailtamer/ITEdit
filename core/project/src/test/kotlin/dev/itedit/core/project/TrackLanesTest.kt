package dev.itedit.core.project

import dev.itedit.core.timeline.EditException
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.TrackKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Extra lanes and each lane's + button: new content lands on the lane it was added from. */
class TrackLanesTest {
    private fun doc(tl: Timeline = Timeline.empty()) = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = tl)
    private fun ids(): () -> String { var n = 0; return { "c${n++}" } }
    private fun video(id: String) = MediaRef(id, MediaKind.VIDEO, "$id.mp4", "content://$id", durationUs = 2_000_000)
    private fun audio(id: String) = MediaRef(id, MediaKind.AUDIO, "$id.mp3", "content://$id", durationUs = 2_000_000)

    @Test fun addTrackGroupsLanesByKind() {
        var tl = Timeline.empty() // v1, a1, s1
        tl = Edits.addTrack(tl, TrackKind.AUDIO, "a2")
        tl = Edits.addTrack(tl, TrackKind.OVERLAY, "o1")
        tl = Edits.addTrack(tl, TrackKind.OVERLAY, "o2")
        assertEquals(listOf("v1", "a1", "a2", "s1", "o1", "o2"), tl.tracks.map { it.id })
        assertFailsWith<EditException> { Edits.addTrack(tl, TrackKind.VIDEO, "v2") }
        assertFailsWith<EditException> { Edits.addTrack(tl, TrackKind.AUDIO, "a2") }
    }

    @Test fun removeTrackOnlyWhenEmptyAndNotMain() {
        val tl = Edits.addTrack(Timeline.empty(), TrackKind.TEXT, "t1")
        assertEquals(listOf("v1", "a1", "s1"), Edits.removeTrack(tl, "t1").tracks.map { it.id })
        assertFailsWith<EditException> { Edits.removeTrack(tl, "v1") }
        val withAudio = ImportPlanner.place(doc(tl), listOf(audio("m")), 0, ids()).document.timeline
        assertFailsWith<EditException> { Edits.removeTrack(withAudio, "a1") }
        assertFailsWith<EditException> { Edits.removeTrack(Edits.setTrackLocked(tl, "t1", true), "t1") }
    }

    @Test fun audioGoesToTheChosenLane() {
        val tl = Edits.addTrack(Timeline.empty(), TrackKind.AUDIO, "a2")
        val r = ImportPlanner.place(doc(tl), listOf(audio("m")), 0, "a2", ids())
        assertEquals(1, r.document.timeline.track("a2").clips.size)
        assertEquals(0, r.document.timeline.track("a1").clips.size)
    }

    @Test fun overlayGoesToTheChosenLaneElseFirstFree() {
        var tl = Edits.addTrack(Timeline.empty(), TrackKind.OVERLAY, "o1")
        tl = Edits.addTrack(tl, TrackKind.OVERLAY, "o2")
        val first = ImportPlanner.placeOverlay(doc(tl), listOf(video("x")), 0, "o2", ids()).document
        assertEquals(1, first.timeline.track("o2").clips.size)
        // o2 is now busy at 0, so the next layer falls back to the first lane with room.
        val second = ImportPlanner.placeOverlay(first, listOf(video("y")), 0, "o2") { "n" }.document
        assertEquals(1, second.timeline.track("o1").clips.size)
    }

    @Test fun titlesAndCaptionsGoToTheChosenLane() {
        var tl = Edits.addTrack(Timeline.empty(), TrackKind.TEXT, "t1")
        tl = Edits.addTrack(tl, TrackKind.TEXT, "t2")
        tl = Edits.addTrack(tl, TrackKind.SUBTITLE, "s2")
        val (withTitle, _) = Titles.add(doc(tl), 0, TitleStyle(), ids(), trackId = "t2")
        assertEquals(1, withTitle.timeline.track("t2").clips.size)
        val withCaption = Captions.add(doc(tl), 0, 1_000_000, "hi", ids(), trackId = "s2")
        assertEquals(1, withCaption.timeline.track("s2").clips.size)
        assertEquals(0, withCaption.timeline.track("s1").clips.size)
    }
}
