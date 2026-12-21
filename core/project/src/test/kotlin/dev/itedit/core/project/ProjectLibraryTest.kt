package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectLibraryTest {
    private val zone: ZoneId = ZoneOffset.UTC
    private fun at(y: Int, mo: Int, d: Int, h: Int = 12) = LocalDateTime.of(y, mo, d, h, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private val now = at(2026, 12, 10, 13)

    private fun item(id: String, name: String = id, edited: Long = now, folder: String = "", trashed: Long? = null, template: Boolean = false, durationUs: Long = 0) =
        LibraryItem(id, name, "content://$id", folder, edited, edited, durationUs, trashed, template)

    @Test fun groupsByEditDateNewestFirst() {
        val items = listOf(
            item("old", edited = at(2026, 10, 1)),
            item("today", edited = at(2026, 12, 10, 0)),
            item("dec3", edited = at(2026, 12, 3)),
            item("nov23", edited = at(2026, 11, 23)),
        )
        val groups = ProjectLibrary.arrange(items, LibraryView.PROJECTS, null, "", LibrarySort.EDITED, now, zone)
        assertEquals(listOf(LibrarySection.TODAY, LibrarySection.PAST_30_DAYS, LibrarySection.OLDER), groups.map { it.section })
        assertEquals(listOf("dec3", "nov23"), groups[1].items.map { it.id })
    }

    @Test fun trashAndTemplatesStayOutOfProjects() {
        val items = listOf(item("a"), item("t", template = true), item("x", trashed = now))
        fun ids(view: LibraryView) =
            ProjectLibrary.arrange(items, view, null, "", LibrarySort.EDITED, now, zone).flatMap { g -> g.items.map { it.id } }
        assertEquals(listOf("a"), ids(LibraryView.PROJECTS))
        assertEquals(listOf("t"), ids(LibraryView.TEMPLATES))
        assertEquals(listOf("x"), ids(LibraryView.TRASH))
    }

    @Test fun folderFilterAndFolderList() {
        val items = listOf(item("a", folder = "Trips"), item("b"), item("c", folder = "Ads"), item("d", folder = "Old", trashed = now))
        val inTrips = ProjectLibrary.arrange(items, LibraryView.PROJECTS, "Trips", "", LibrarySort.NAME, now, zone)
        assertEquals(listOf("a"), inTrips.single().items.map { it.id })
        val inDefault = ProjectLibrary.arrange(items, LibraryView.PROJECTS, ProjectLibrary.DEFAULT_FOLDER, "", LibrarySort.NAME, now, zone)
        assertEquals(listOf("b"), inDefault.single().items.map { it.id })
        assertEquals(listOf("Ads", "Trips"), ProjectLibrary.folders(items))
    }

    @Test fun otherSortsHaveNoSections() {
        val items = listOf(item("b", "Beta", durationUs = 5), item("a", "alpha", durationUs = 9))
        val byName = ProjectLibrary.arrange(items, LibraryView.PROJECTS, null, "", LibrarySort.NAME, now, zone).single()
        assertNull(byName.section)
        assertEquals(listOf("a", "b"), byName.items.map { it.id })
        val byLength = ProjectLibrary.arrange(items, LibraryView.PROJECTS, null, "", LibrarySort.DURATION, now, zone).single()
        assertEquals(listOf("a", "b"), byLength.items.map { it.id })
    }

    @Test fun arabicSearchIgnoresTashkeelAndLetterForms() {
        assertTrue(ProjectLibrary.matches("مكتبة سلمية", "مكتبه"))
        assertTrue(ProjectLibrary.matches("الإمام سلطان محمد شاه", "الامام"))
        assertTrue(ProjectLibrary.matches("إنَّ نموَّ الجماعة", "نمو"))
        assertTrue(ProjectLibrary.matches("حلقة ٣", "3"))
        assertTrue(ProjectLibrary.matches("Café Trip", "cafe"))
        assertTrue(ProjectLibrary.matches("Anything", "  "))
        assertFalse(ProjectLibrary.matches("Trip", "beach"))
    }

    @Test fun badgesAndDates() {
        assertEquals("0:57", ProjectLibrary.durationBadge(56_590_000))
        assertEquals("2:25", ProjectLibrary.durationBadge(145_150_000))
        assertEquals("1:02:03", ProjectLibrary.durationBadge(3_723_000_000))
        assertEquals("13:00", ProjectLibrary.dateLabel(now, now, zone, Locale.US))
        assertEquals("Dec 3", ProjectLibrary.dateLabel(at(2026, 12, 3), now, zone, Locale.US))
        assertEquals("2025-11-23", ProjectLibrary.dateLabel(at(2025, 11, 23), now, zone, Locale.US))
    }

    @Test fun coverSkipsAudioAndStartsAMomentIn() {
        val music = MediaRef("m", MediaKind.AUDIO, "song", "content://m")
        val video = MediaRef("v", MediaKind.VIDEO, "clip", "content://v")
        val doc = ProjectDocument(
            id = "p", name = "p", createdAtMs = 0, modifiedAtMs = 0,
            timeline = Timeline(
                listOf(
                    Track("a", TrackKind.AUDIO, listOf(Clip("c1", "m", 0, 0, 10_000_000))),
                    Track("v", TrackKind.VIDEO, listOf(Clip("c3", "v", 2_000_000, 0, 900_000), Clip("c2", "v", 0, 5_000_000, 9_000_000))),
                ),
            ),
            media = listOf(music, video),
        )
        val point = ProjectLibrary.coverPoint(doc)!!
        assertEquals("v", point.media.id)
        assertEquals(6_000_000L, point.sourceUs)
        assertNull(ProjectLibrary.coverPoint(doc.copy(timeline = Timeline(listOf(doc.timeline.tracks[0])))))
    }

    @Test fun trashExpiresAfterThirtyDays() {
        val day = 86_400_000L
        assertEquals(false, ProjectLibrary.isExpired(0, 29 * day + 1))
        assertEquals(true, ProjectLibrary.isExpired(0, 30 * day))
        assertEquals(30, ProjectLibrary.daysLeft(0, 0))
        assertEquals(1, ProjectLibrary.daysLeft(0, 29 * day + 1))
        assertEquals(0, ProjectLibrary.daysLeft(0, 31 * day))
    }
}
