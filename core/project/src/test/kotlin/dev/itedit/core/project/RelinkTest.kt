package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RelinkTest {
    private val a = MediaRef("a", MediaKind.VIDEO, "beach.mp4", "content://old/a", sizeBytes = 100, durationUs = 5_000_000)
    private val b = MediaRef("b", MediaKind.VIDEO, "copy.mp4", "content://old/b", sizeBytes = 100, durationUs = 5_000_000)

    @Test fun bestMatchesNeverReusesAFile() {
        val only = MediaCandidate("content://new/1", "beach.mp4", 100, 0)
        val links = Relink.bestMatches(listOf(a, b), listOf(only))
        assertEquals(mapOf("a" to only), links)
    }

    @Test fun nameAloneIsNotEnough() {
        assertEquals(emptyMap(), Relink.bestMatches(listOf(a), listOf(MediaCandidate("u", "beach.mp4", 999, 0))))
    }

    @Test fun applyRewritesUriAndDropsBundledCopy() {
        val doc = ProjectDocument(
            id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0,
            timeline = dev.itedit.core.timeline.Timeline.empty(),
            media = listOf(a.copy(bundledPath = "media/a.mp4"), b),
        )
        val next = Relink.apply(doc, mapOf("a" to "content://new/1"))
        assertEquals("content://new/1", next.mediaById("a")!!.originalUri)
        assertNull(next.mediaById("a")!!.bundledPath)
        assertEquals(b, next.mediaById("b"))
        assertEquals("a.mp4", Relink.collectedName(a))
    }
}
