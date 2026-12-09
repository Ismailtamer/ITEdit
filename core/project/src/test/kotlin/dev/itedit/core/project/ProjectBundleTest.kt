package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.FrameRate
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ProjectBundleTest {
    private val media = MediaRef("m1", MediaKind.VIDEO, "beach.mp4", "content://x/1", sizeBytes = 1_000, durationUs = 5_000_000)

    private fun doc(name: String = "Trip") = ProjectDocument(
        id = "p1", name = name, createdAtMs = 1, modifiedAtMs = 2,
        timeline = Timeline(
            tracks = listOf(
                Track("v1", TrackKind.VIDEO, listOf(Clip("c1", "m1", 0, 0, 5_000_000))),
                Track("s1", TrackKind.SUBTITLE, listOf(Clip("cap", "subtitle:cap", 0, 0, 1_000_000)), locked = true),
            ),
            frameRate = FrameRate.NTSC_29_97,
        ),
        media = listOf(media),
        captions = mapOf("subtitle:cap" to "Hi"),
        subtitleStyles = mapOf("s1" to SubtitleStyle(color = 0xFFFFE14D.toInt())),
    )

    @Test fun jsonRoundTrip() {
        assertEquals(doc(), ProjectCodec.decode(ProjectCodec.encode(doc())))
    }

    @Test fun unknownFieldsAreIgnored() {
        val text = ProjectCodec.encode(doc()).replaceFirst("{", "{\n  \"futureField\": 42,")
        assertEquals(doc(), ProjectCodec.decode(text))
    }

    @Test fun newerSchemaIsRejectedWithClearMessage() {
        val text = ProjectCodec.encode(doc()).replace("\"schemaVersion\": ${ProjectCodec.CURRENT_SCHEMA}", "\"schemaVersion\": 99")
        val e = assertFailsWith<ProjectFormatException> { ProjectCodec.decode(text) }
        assertTrue(e.message!!.contains("newer ITEdit"))
    }

    @Test fun danglingMediaIsRejectedOnSave() {
        val bad = doc().copy(media = emptyList())
        assertFailsWith<ProjectFormatException> { ProjectCodec.encode(bad) }
    }

    @Test fun saveKeepsBackupAndLoadRecoversFromCorruption() {
        val fs = InMemoryBundleFiles()
        val bundle = ProjectBundle(fs)
        bundle.save(doc("v1"))
        bundle.save(doc("v2"))
        assertFalse(fs.exists(BundleLayout.PROJECT_TMP))
        assertEquals("v2", bundle.load().document.name)

        fs.writeText(BundleLayout.PROJECT_JSON, "{ truncated")
        val result = bundle.load()
        assertTrue(result.recoveredFromBackup)
        assertEquals("v1", result.document.name)
    }

    @Test fun newerSchemaDoesNotFallBackToBackup() {
        val fs = InMemoryBundleFiles()
        val bundle = ProjectBundle(fs)
        bundle.save(doc("old"))
        bundle.save(doc("new"))
        fs.writeText(BundleLayout.PROJECT_JSON, fs.readText(BundleLayout.PROJECT_JSON).replace("\"schemaVersion\": ${ProjectCodec.CURRENT_SCHEMA}", "\"schemaVersion\": 99"))
        assertFailsWith<NewerSchemaException> { bundle.load() }
    }

    @Test fun resolverPrefersBundleThenOriginalThenMissing() {
        val bundled = media.copy(bundledPath = "media/beach.mp4")
        assertIs<MediaResolution.Bundled>(MediaResolver.resolve(bundled, { true }, { true }))
        assertIs<MediaResolution.Original>(MediaResolver.resolve(bundled, { false }, { true }))
        assertIs<MediaResolution.Missing>(MediaResolver.resolve(media, { false }, { false }))
    }

    @Test fun relinkRanksBySizeAndDurationNotNameAlone() {
        val candidates = listOf(
            MediaCandidate("u1", "beach.mp4", 999, 9_000_000),        // name only: dropped
            MediaCandidate("u2", "renamed.mp4", 1_000, 5_010_000),    // size + duration: 7
            MediaCandidate("u3", "beach.mp4", 1_000, 5_000_000),      // all: 10
        )
        assertEquals(listOf("u3", "u2"), MediaResolver.relinkCandidates(media, candidates).map { it.uri })
    }
}
