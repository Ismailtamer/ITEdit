package dev.itedit.core.project

import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.TrackKind
import kotlin.test.Test
import kotlin.test.assertEquals

class ImportPlannerTest {
    private fun emptyDoc() = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty())
    private fun ids(): () -> String { var n = 0; return { "c${n++}" } }
    private fun video(id: String, dur: Long) = MediaRef(id, MediaKind.VIDEO, "$id.mp4", "content://$id", durationUs = dur)
    private fun audio(id: String, dur: Long) = MediaRef(id, MediaKind.AUDIO, "$id.mp3", "content://$id", durationUs = dur)

    @Test fun classifiesByMimeThenExtension() {
        assertEquals(ImportType.VIDEO, MediaTypes.classify("video/x-matroska", "a.mkv"))
        assertEquals(ImportType.VIDEO, MediaTypes.classify("application/octet-stream", "a.MOV"))
        assertEquals(ImportType.SUBTITLE, MediaTypes.classify("text/plain", "a.srt"))
        assertEquals(ImportType.FONT, MediaTypes.classify("application/octet-stream", "Inter.otf"))
        assertEquals(ImportType.AUDIO, MediaTypes.classify(null, "song.flac"))
        assertEquals(ImportType.UNSUPPORTED, MediaTypes.classify(null, "doc.pdf"))
    }

    @Test fun videosAndImagesAppendToMainTrack() {
        val image = MediaRef("i", MediaKind.IMAGE, "i.png", "content://i")
        val r = ImportPlanner.place(emptyDoc(), listOf(video("v", 2_000_000), image), atUs = 0, newId = ids())
        val main = r.document.timeline.track("v1").sortedClips
        assertEquals(listOf(0L, 2_000_000L), main.map { it.startUs })
        assertEquals(ImportPlanner.DEFAULT_IMAGE_DURATION_US, main[1].durationUs)
        assertEquals(2, r.document.media.size)
    }

    @Test fun overlappingAudioGetsANewTrack() {
        val r = ImportPlanner.place(emptyDoc(), listOf(audio("a", 5_000_000), audio("b", 5_000_000)), atUs = 0, newId = ids())
        val audioTracks = r.document.timeline.tracks.filter { it.kind == TrackKind.AUDIO }
        assertEquals(2, audioTracks.size)
        assertEquals(listOf(1, 1), audioTracks.map { it.clips.size })
    }

    @Test fun zeroDurationMediaIsSkipped() {
        val r = ImportPlanner.place(emptyDoc(), listOf(video("bad", 0)), atUs = 0, newId = ids())
        assertEquals(1, r.skipped.size)
        assertEquals(0, r.newClipIds.size)
    }
}
