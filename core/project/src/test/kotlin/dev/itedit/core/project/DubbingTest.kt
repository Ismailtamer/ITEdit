package dev.itedit.core.project

import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DubbingTest {
    private val cue = SubtitleCue(1_000_000, 3_000_000, "Hello")

    @Test fun shortTakeKeepsNormalSpeed() {
        val f = Dubbing.fit(cue, 5_000_000, 1_500_000)
        assertEquals(1f, f.speed); assertFalse(f.cut); assertEquals(1_500_000, f.lengthUs)
    }

    @Test fun longTakeRunsIntoTheGapBeforeSpeedingUp() {
        // 2.6 s of speech, 2 s cue, next line at 4 s: room is 2.92 s, so no speed-up.
        assertEquals(1f, Dubbing.fit(cue, 4_000_000, 2_600_000).speed)
        // 3.5 s needs 1.2x in 2.92 s.
        val f = Dubbing.fit(cue, 4_000_000, 3_500_000)
        assertTrue(f.speed in 1.19f..1.21f); assertFalse(f.cut)
    }

    @Test fun veryLongTakeIsCutAndFlagged() {
        val f = Dubbing.fit(cue, 4_000_000, 6_000_000)
        assertEquals(Dubbing.MAX_SPEED, f.speed); assertTrue(f.cut)
    }

    @Test fun touchingCuesStayApart() {
        val f = Dubbing.fit(SubtitleCue(0, 2_000_000, "A"), 2_000_000, 2_000_000)
        assertTrue(f.lengthUs <= 2_000_000 - Dubbing.GAP_US)
    }

    @Test fun lastLineMayRunOnPastItsCue() {
        assertFalse(Dubbing.fit(cue, null, 3_500_000).cut)
    }

    @Test fun placeAddsOneLaneAndMedia() {
        val doc = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty())
        val ref = MediaRef("m1", MediaKind.AUDIO, "d", "file:///d.wav", durationUs = 3_500_000)
        val fit = Dubbing.fit(cue, 4_000_000, 3_500_000)
        val out = Dubbing.place(doc, listOf(Dubbing.Take(ref, fit)), "dub1") { "c1" }
        val clip = out.timeline.tracks.single { it.id == "dub1" }.clips.single()
        assertEquals(1_000_000, clip.startUs)
        assertTrue(clip.endUs <= 4_000_000 - Dubbing.GAP_US + 40_000)
        assertEquals(listOf(ref), out.media)
    }

    @Test fun duckLowersOnlyVideoClips() {
        val v = Clip("v", "m", 0, 0, 1_000_000)
        val a = Clip("a", "m", 0, 0, 1_000_000)
        val doc = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0,
            timeline = Timeline(listOf(Track("v1", TrackKind.VIDEO, listOf(v)), Track("a1", TrackKind.AUDIO, listOf(a)))))
        val out = Dubbing.duckOriginal(doc, 0.2f)
        assertEquals(0.2f, out.timeline.findClip("v").second.props.volume.at(0))
        assertEquals(1f, out.timeline.findClip("a").second.props.volume.at(0))
    }

    @Test fun translatedTrackKeepsVersesAndSource() {
        var n = 0
        val ids = { "id${n++}" }
        val empty = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty())
        val (doc0, _) = Captions.import(empty, listOf(SubtitleCue(0, 1_000_000, "Hello"), SubtitleCue(1_000_000, 2_000_000, "VERSE")), ids)
        val verse = doc0.timeline.track("s1").sortedClips[1]
        val doc = doc0.copy(quranCaptions = mapOf(verse.mediaId to "1:1"))
        val lines = Dubbing.lines(doc, "s1")
        assertEquals(listOf("Hello"), lines.map { it.text })
        val out = Dubbing.addTranslatedTrack(doc, "s1", "s2", lines, listOf("Bonjour"), ids)
        assertEquals(listOf("Bonjour", "VERSE"), out.timeline.track("s2").sortedClips.map { Captions.text(out, it) })
        assertTrue(Captions.isQuran(out, out.timeline.track("s2").sortedClips[1]))
        assertEquals(listOf("Hello", "VERSE"), out.timeline.track("s1").sortedClips.map { Captions.text(out, it) })
    }
}
