package dev.itedit.core.project

import dev.itedit.core.subtitle.SrtCodec
import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Timeline
import kotlin.test.Test
import kotlin.test.assertEquals

class CaptionsTest {
    private var n = 0
    private val ids = { "id${n++}" }
    private fun empty() = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty())

    @Test fun importSnapsAndFollowsTimelineEdits() {
        val (doc, added) = Captions.import(empty(), listOf(SubtitleCue(1_000_010, 2_000_000, "Hello")), ids)
        assertEquals(1, added)
        val clip = doc.timeline.tracks.single { it.id == "s1" }.clips.single()
        assertEquals(1_000_000, clip.startUs)
        val moved = doc.copy(timeline = Edits.move(doc.timeline, clip.id, 3_000_000))
        assertEquals(listOf(SubtitleCue(3_000_000, 4_000_000, "Hello")), Captions.cues(moved, "s1"))
    }

    @Test fun placementIsPerCaptionUnlessAppliedToAll() {
        val (doc, _) = Captions.import(empty(), listOf(SubtitleCue(0, 1_000_000, "A"), SubtitleCue(1_000_000, 2_000_000, "B")), ids)
        val clips = doc.timeline.tracks.single { it.id == "s1" }.clips
        val p = CaptionPlacement(x = 0.3f, y = 0.4f, scale = 1.5f)
        val one = Captions.setPlacement(doc, clips[0].id, p)
        assertEquals(listOf(p, null), CaptionWords.cues(one, "s1").map { it.placement })
        val all = Captions.applyPlacementToTrack(one, clips[0].id)
        assertEquals(listOf(p, p), CaptionWords.cues(all, "s1").map { it.placement })
        assertEquals(listOf<CaptionPlacement?>(null, null), CaptionWords.cues(Captions.applyPlacementToTrack(Captions.setPlacement(all, clips[0].id, null), clips[0].id), "s1").map { it.placement })
    }

    @Test fun splitHalfInheritsPlacement() {
        val (doc, _) = Captions.import(empty(), listOf(SubtitleCue(0, 2_000_000, "Hi")), ids)
        val id = doc.timeline.tracks.single { it.id == "s1" }.clips.single().id
        val p = CaptionPlacement(y = 0.2f)
        val placed = Captions.setPlacement(doc, id, p)
        val split = placed.copy(timeline = Edits.split(placed.timeline, id, 1_000_000, "half"))
        assertEquals(listOf(p, p), CaptionWords.cues(Captions.inheritPlacements(placed, split), "s1").map { it.placement })
    }

    @Test fun splitHalvesShareTextUntilEdited() {
        val (doc, _) = Captions.import(empty(), listOf(SubtitleCue(0, 2_000_000, "Hi")), ids)
        val id = doc.timeline.tracks.single { it.id == "s1" }.clips.single().id
        val split = doc.copy(timeline = Edits.split(doc.timeline, id, 1_000_000, "half"))
        assertEquals(listOf("Hi", "Hi"), Captions.cues(split, "s1").map { it.text })
        val edited = Captions.setText(split, "half", "There", ids)
        assertEquals(listOf("Hi", "There"), Captions.cues(edited, "s1").map { it.text })
        val deleted = edited.copy(timeline = Edits.delete(edited.timeline, "half"))
        assertEquals(1, Captions.prune(deleted).captions.size)
    }

    @Test fun translationTrackGoesAboveAndKeepsOriginal() {
        val (doc, _) = Captions.import(empty(), listOf(SubtitleCue(0, 1_000_000, "مرحبا", "A"), SubtitleCue(1_000_000, 2_000_000, "Hi")), ids)
        val styled = Captions.setStyle(doc, "s1", SubtitleStyle(positionY = 0.5f))
        val out = Captions.addTrackAbove(styled, "s1", "s-tr", listOf(SubtitleCue(0, 1_000_000, "Hello", "A"), SubtitleCue(1_000_000, 2_000_000, "Hi")), ids)
        assertEquals("s-tr", Captions.primaryTrack(out)?.id)
        assertEquals(listOf("A: Hello", "Hi"), Captions.cues(out, "s-tr").map { it.text })
        assertEquals(listOf("A: مرحبا", "Hi"), Captions.cues(out, "s1").map { it.text })
        assertEquals(0.5f, Captions.style(out, "s-tr").positionY)
    }

    @Test fun fiveHundredCueRoundTripIsByteStable() {
        val cues = (0 until 500).map { SubtitleCue(it * 2_000_000L + 123, it * 2_000_000L + 1_500_000, "Line $it\nsecond") }
        val first = SrtCodec.serialize(Captions.cues(Captions.import(empty(), cues, ids).first, "s1"))
        val second = SrtCodec.serialize(Captions.cues(Captions.import(empty(), SrtCodec.parse(first), ids).first, "s1"))
        assertEquals(first, second)
    }

    @Test fun migratesV1Subtitles() {
        val v1 = """
            {"schemaVersion": 1, "id": "p", "name": "P", "createdAtMs": 0, "modifiedAtMs": 0,
             "timeline": {"tracks": [{"id": "s1", "kind": "SUBTITLE",
               "clips": [{"id": "c1", "mediaId": "subtitle:s1", "startUs": 0, "sourceStartUs": 0, "sourceEndUs": 1000000}]}]},
             "subtitles": {"s1": [{"startUs": 0, "endUs": 1000000, "text": "Old"}]}}
        """.trimIndent()
        val doc = ProjectCodec.decode(v1)
        assertEquals(listOf(SubtitleCue(0, 1_000_000, "Old")), Captions.cues(doc, "s1"))
    }

    @Test fun addBeforeExistingCaptionsAndSkipOverlaps() {
        val (doc, _) = Captions.import(empty(), listOf(SubtitleCue(10_000_000, 12_000_000, "Late")), ids)
        val early = Captions.add(doc, 2_000_000, 1_000_000, "Early", ids)
        assertEquals(listOf("Early", "Late"), Captions.cues(early, "s1").map { it.text })
        assertEquals(0, Captions.import(early, listOf(SubtitleCue(11_000_000, 13_000_000, "Clash")), ids).second)
    }

    @Test fun speakersShowFollowSplitsAndRename() {
        val (doc, _) = Captions.import(empty(), listOf(SubtitleCue(0, 2_000_000, "Hi there", "Speaker 1"), SubtitleCue(2_000_000, 3_000_000, "Yo")), ids)
        assertEquals(listOf("Speaker 1: Hi there", "Yo"), Captions.cues(doc, "s1").map { it.text })
        val first = doc.timeline.tracks.single { it.id == "s1" }.sortedClips.first().id
        val (split, _) = CaptionBatch.split(doc, first, 1_000_000, ids)
        assertEquals(listOf("Speaker 1", "Speaker 1", null), Captions.cues(split, "s1").map { it.speaker })
        val renamed = Captions.renameSpeaker(split, "Speaker 1", "Ali")
        assertEquals(listOf("Ali"), Captions.speakers(renamed))
        val last = renamed.timeline.tracks.single { it.id == "s1" }.sortedClips.last().id
        val tagged = Captions.setSpeaker(renamed, listOf(last), "Sara", ids)
        assertEquals(listOf("Ali", "Sara"), Captions.speakers(tagged))
        val hidden = Captions.setStyle(tagged, "s1", SubtitleStyle(showSpeakers = false))
        assertEquals("Yo", Captions.cues(hidden, "s1").last().text)
        val cleared = Captions.setSpeaker(tagged, listOf(last), " ", ids)
        assertEquals(listOf("Ali"), Captions.speakers(Captions.prune(cleared)))
        assertEquals(2, Captions.prune(cleared).captionSpeakers.size)
    }

    @Test fun replaceCuesSwapsTextsAndKeepsSpeakers() {
        val cues = listOf(SubtitleCue(0, 1_000_000, "One", "Ana"), SubtitleCue(1_000_000, 2_000_000, "Two"))
        val (doc, _) = Captions.import(empty(), cues, ids)
        val raw = Captions.rawCues(doc, "s1")
        assertEquals(listOf("One", "Two"), raw.map { it.text })
        val shifted = raw.map { it.copy(startUs = it.startUs + 500_000, endUs = it.endUs + 500_000, text = it.text.uppercase()) }
        val (next, added) = Captions.replaceCues(doc, "s1", shifted, ids)
        assertEquals(2, added)
        assertEquals(listOf("ONE", "TWO"), Captions.rawCues(next, "s1").map { it.text })
        assertEquals("Ana", Captions.rawCues(next, "s1").first().speaker)
        assertEquals(2, next.captions.size) // old texts pruned
    }
    @Test fun pickFollowsTheMultiSelect() {
        val (doc0, _) = Captions.import(empty(), listOf(SubtitleCue(0, 1_000_000, "One"), SubtitleCue(1_000_000, 2_000_000, "Two"), SubtitleCue(3_000_000, 4_000_000, "Three")), ids)
        val video = dev.itedit.core.timeline.Clip("v", "m", 900_000, 0, 1_500_000)
        val doc = doc0.copy(timeline = doc0.timeline.copy(tracks = doc0.timeline.tracks.map { if (it.id == "v1") it.copy(clips = listOf(video)) else it }))
        val caps = doc.timeline.tracks.single { it.id == "s1" }.sortedClips
        fun texts(ids: Set<String>) = Captions.pick(doc, ids)?.second?.map { Captions.text(doc, it) }
        assertEquals(listOf("One", "Two", "Three"), texts(emptySet()))
        assertEquals(listOf("Three"), texts(setOf(caps[2].id, "v")), "selected captions win over clips")
        assertEquals(listOf("One", "Two"), texts(setOf("v")), "captions under a selected clip")
    }

    @Test fun primaryTrackSkipsMutedTopTrackAndReturnsUnmutedTrackBelow() {
        val (doc, _) = Captions.import(empty(), listOf(SubtitleCue(0, 1_000_000, "مرحبا")), ids)
        val withTr = Captions.addTrackAbove(doc, "s1", "s-tr", listOf(SubtitleCue(0, 1_000_000, "Hello")), ids)
        assertEquals("s-tr", Captions.primaryTrack(withTr)?.id)
        val mutedTop = withTr.copy(
            timeline = withTr.timeline.copy(
                tracks = withTr.timeline.tracks.map { if (it.id == "s-tr") it.copy(muted = true) else it },
            ),
        )
        assertEquals("s1", Captions.primaryTrack(mutedTop)?.id)
    }

    @Test fun visibleTracksRespectsSingleVsBilingualModeAndExcludesMuted() {
        val (doc, _) = Captions.import(empty(), listOf(SubtitleCue(0, 1_000_000, "مرحبا")), ids)
        val bilingual = Captions.addTrackAbove(doc, "s1", "s-tr", listOf(SubtitleCue(0, 1_000_000, "Hello")), ids)
        // Default STACKED_BOTTOM: source track at bottom (index 0), translated track stacked above (index 1).
        assertEquals(listOf("s1", "s-tr"), Captions.visibleTracks(bilingual).map { it.id })
        // SPLIT_TOP_BOTTOM: same order (index 0 = bottom, index 1 = top).
        assertEquals(listOf("s1", "s-tr"), Captions.visibleTracks(bilingual.copy(bilingualMode = BilingualMode.SPLIT_TOP_BOTTOM)).map { it.id })
        // SINGLE: only the primary unmuted track.
        assertEquals(listOf("s-tr"), Captions.visibleTracks(bilingual.copy(bilingualMode = BilingualMode.SINGLE)).map { it.id })
        // Muting top track reveals only source track in both modes.
        val mutedTop = bilingual.copy(
            timeline = bilingual.timeline.copy(
                tracks = bilingual.timeline.tracks.map { if (it.id == "s-tr") it.copy(muted = true) else it },
            ),
        )
        assertEquals(listOf("s1"), Captions.visibleTracks(mutedTop).map { it.id })
        assertEquals(listOf("s1"), Captions.visibleTracks(mutedTop.copy(bilingualMode = BilingualMode.SINGLE)).map { it.id })
        // Muting all tracks hides all visible tracks.
        val allMuted = mutedTop.copy(
            timeline = mutedTop.timeline.copy(
                tracks = mutedTop.timeline.tracks.map { if (it.id == "s1") it.copy(muted = true) else it },
            ),
        )
        assertEquals(emptyList(), Captions.visibleTracks(allMuted))
    }

    @Test fun addTranslatedTracksKeepsSourceAndFirstTranslationUnmutedAndMutesTrack3Plus() {
        val (doc, _) = Captions.import(empty(), listOf(SubtitleCue(0, 1_000_000, "مرحبا")), ids)
        val out = Captions.addTranslatedTracks(
            doc = doc,
            sourceTrackId = "s1",
            tracks = listOf(
                "s-en" to listOf(SubtitleCue(0, 1_000_000, "Hello")),
                "s-fr" to listOf(SubtitleCue(0, 1_000_000, "Bonjour")),
                "s-es" to listOf(SubtitleCue(0, 1_000_000, "Hola")),
            ),
            newId = ids,
        )
        val byId = out.timeline.tracks.associateBy { it.id }
        assertEquals(false, byId.getValue("s1").muted)
        assertEquals(false, byId.getValue("s-en").muted)
        assertEquals(true, byId.getValue("s-fr").muted)
        assertEquals(true, byId.getValue("s-es").muted)
        assertEquals(listOf("s1", "s-en"), Captions.visibleTracks(out).map { it.id })
    }
}
