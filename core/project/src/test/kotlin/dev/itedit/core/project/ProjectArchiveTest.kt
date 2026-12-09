package dev.itedit.core.project

import dev.itedit.core.timeline.Timeline
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProjectArchiveTest {
    private val doc = ProjectDocument(
        id = "p1", name = "Trip", createdAtMs = 1, modifiedAtMs = 2, timeline = Timeline.empty(),
        media = listOf(
            MediaRef("a", MediaKind.VIDEO, "clip.mp4", "content://a"),
            MediaRef("b", MediaKind.AUDIO, "song.mp3", "content://b"),
            MediaRef("c", MediaKind.IMAGE, "gone.jpg", "content://c"),
        ),
    )

    @Test fun roundTripPacksReadableMediaAndRewritesPaths() {
        val bytes = mapOf("a" to "VIDEO".toByteArray(), "b" to "AUDIO".toByteArray())
        val out = ByteArrayOutputStream()
        val written = ProjectArchive.write(doc, out, { ref -> bytes[ref.id]?.let(::ByteArrayInputStream) })
        assertEquals(ProjectArchive.Written(packed = 2, skipped = 1), written)

        val files = HashMap<String, ByteArrayOutputStream>()
        val back = ProjectArchive.read(ByteArrayInputStream(out.toByteArray()), "new-id") { name ->
            // Simulate a provider that appends an extension.
            val actual = "$name.bin"
            ByteArrayOutputStream().also { files[actual] = it } to actual
        }
        assertEquals("new-id", back.id)
        assertEquals("Trip", back.name)
        assertEquals("media/a.mp4.bin", back.mediaById("a")?.bundledPath)
        assertEquals("VIDEO", files.getValue("a.mp4.bin").toString())
        assertEquals("AUDIO", files.getValue("b.mp3.bin").toString())
        assertNull(back.mediaById("c")?.bundledPath, "unreadable media keeps its old reference")
    }

    @Test fun ignoresEntriesThatTryToEscapeTheProject() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for (name in listOf("media/../../evil.sh", "media/sub/x.mp4", "../project.json", "media/.hidden", "media/ok.mp4")) {
                zip.putNextEntry(ZipEntry(name)); zip.write(1); zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry("project.json")); zip.write(ProjectCodec.encode(doc).toByteArray()); zip.closeEntry()
        }
        val written = mutableListOf<String>()
        ProjectArchive.read(ByteArrayInputStream(out.toByteArray()), "x") { name ->
            written += name
            ByteArrayOutputStream() to name
        }
        assertEquals(listOf("ok.mp4"), written)
        assertFalse(ProjectArchive.isSafe(".."))
        assertTrue(ProjectArchive.isSafe("clip 1.mp4"))
    }

    @Test fun rejectsFilesThatAreNotArchives() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip -> zip.putNextEntry(ZipEntry("readme.txt")); zip.write(1); zip.closeEntry() }
        assertFailsWith<IllegalArgumentException> {
            ProjectArchive.read(ByteArrayInputStream(out.toByteArray()), "x") { ByteArrayOutputStream() to it }
        }
    }
}
