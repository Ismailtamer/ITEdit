package dev.itedit.core.project

import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.timeline.Timeline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SpeakerLookTest {
    private var n = 0
    private val ids = { "id${n++}" }
    private fun docWithSpeakers(): ProjectDocument {
        val empty = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty())
        val (doc, _) = Captions.import(empty, listOf(SubtitleCue(0, 1_000_000, "A", "Ali"), SubtitleCue(1_000_000, 2_000_000, "B", "Sara")), ids)
        return doc
    }

    @Test fun cueCarriesOnlyItsSpeakersLook() {
        val look = SpeakerLook(color = 0xFFFF0000.toInt(), sizeScale = 1.25f)
        val doc = Captions.setSpeakerLook(docWithSpeakers(), "Ali", look)
        assertEquals(listOf(look, null), CaptionWords.cues(doc, "s1").map { it.look })
        val style = look.applyTo(SubtitleStyle(sizeFraction = 0.04f))
        assertEquals(0xFFFF0000.toInt(), style.color)
        assertEquals(0.05f, style.sizeFraction, 1e-6f)
    }

    @Test fun defaultLookIsRemovedAndRenameMovesIt() {
        val doc = Captions.setSpeakerLook(docWithSpeakers(), "Ali", SpeakerLook(uppercase = true))
        assertEquals(setOf("Ali"), doc.speakerLooks.keys)
        assertEquals(setOf("Omar"), Captions.renameSpeaker(doc, "Ali", "Omar").speakerLooks.keys)
        assertNull(Captions.setSpeakerLook(doc, "Ali", SpeakerLook()).speakerLooks["Ali"])
    }

    @Test fun fontOverridesTrackFontOnlyWhenSet() {
        val base = SubtitleStyle(fontKey = "track")
        assertEquals("track", SpeakerLook(color = 1).applyTo(base).fontKey)
        assertEquals("own", SpeakerLook(fontKey = "own").applyTo(base).fontKey)
        assertEquals(false, SpeakerLook(fontKey = "own").isDefault)
    }
}
