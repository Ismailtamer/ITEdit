package dev.itedit.core.project

import dev.itedit.core.timeline.Timeline
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class LibraryBackupTest {
    private val voice = MediaRef("v", MediaKind.AUDIO, "voice.m4a", "content://x/v", bundledPath = "media/voice.m4a")
    private val clip = MediaRef("c", MediaKind.VIDEO, "beach.mp4", "content://x/c")

    private fun doc(id: String) = ProjectDocument(
        id = id, name = "Project $id", createdAtMs = 1, modifiedAtMs = 2, timeline = Timeline.empty(),
        media = listOf(voice, clip),
    )

    private val index = LibraryBackup.Index(
        createdAtMs = 5,
        projects = listOf(
            LibraryBackup.Entry("a", "Trip", folder = "Travel"),
            LibraryBackup.Entry("b", "Intro", isTemplate = true, trashedAtMs = 9),
            LibraryBackup.Entry("gone", "Lost"),
        ),
    )

    private fun backup(): ByteArray = ByteArrayOutputStream().also { out ->
        val written = LibraryBackup.write(
            index, out,
            load = { e -> if (e.id == "gone") null else doc(e.id) },
            // Only project-held media go in; gallery clips stay references.
            open = { _, ref -> if (ref.bundledPath != null) ByteArrayInputStream("voice".toByteArray()) else null },
        )
        assertEquals(LibraryBackup.Written(projects = 2, skippedProjects = 1, media = 2), written)
    }.toByteArray()

    @Test fun roundTripKeepsIdsMetadataAndProjectMedia() {
        val restored = mutableMapOf<String, ProjectDocument>()
        val files = mutableMapOf<String, ByteArrayOutputStream>()
        val progress = mutableListOf<Int>()
        val read = LibraryBackup.read(ByteArrayInputStream(backup()), { entry, unpack ->
            restored[entry.id] = unpack { name -> ByteArrayOutputStream().also { files["${entry.id}/$name"] = it } to name }
        }, progress::add)

        assertEquals(index, read)
        assertEquals(setOf("a", "b"), restored.keys)
        val a = restored.getValue("a")
        assertEquals("a", a.id)
        val packed = a.mediaById("v")?.bundledPath ?: error("voice not packed")
        assertNull(a.mediaById("c")?.bundledPath)
        assertEquals("content://x/c", a.mediaById("c")?.originalUri)
        assertEquals("voice", files.getValue("a/" + packed.removePrefix("media/")).toString())
        assertEquals(listOf(33, 66), progress)
    }

    @Test fun rejectsFilesThatAreNotBackups() {
        val plain = ByteArrayOutputStream().also { ZipOutputStream(it).use { z -> z.putNextEntry(ZipEntry("x.txt")) } }
        assertFailsWith<IllegalArgumentException> { LibraryBackup.read(ByteArrayInputStream(plain.toByteArray()), { _, _ -> }) }
        assertFailsWith<IllegalArgumentException> { LibraryBackup.read(ByteArrayInputStream("nope".toByteArray()), { _, _ -> }) }
    }

    @Test fun ignoresProjectsMissingFromTheIndexAndUnsafeNames() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("library.json"))
            z.write("""{"createdAtMs":1,"projects":[{"id":"a","name":"A"}]}""".toByteArray())
            z.putNextEntry(ZipEntry("projects/stranger.itedit.zip"))
            z.putNextEntry(ZipEntry("projects/../evil.itedit.zip"))
        }
        val seen = mutableListOf<String>()
        LibraryBackup.read(ByteArrayInputStream(out.toByteArray()), { e, _ -> seen += e.id })
        assertEquals(emptyList(), seen)
    }

    @Test fun preferencesRoundTripAndUnsafeNamesAreDropped() {
        val out = ByteArrayOutputStream()
        LibraryBackup.write(
            LibraryBackup.Index(createdAtMs = 1, projects = emptyList()), out, { null }, { _, _ -> null },
            extras = mapOf("brand/kit.json" to "{}".toByteArray(), "../evil" to byteArrayOf(1), "brand/logos/x.png" to byteArrayOf(2)),
        )
        val got = mutableMapOf<String, ByteArray>()
        LibraryBackup.read(ByteArrayInputStream(out.toByteArray()), { _, _ -> }, onExtra = got::put)
        assertEquals(setOf("brand/kit.json", "brand/logos/x.png"), got.keys)
    }

}
