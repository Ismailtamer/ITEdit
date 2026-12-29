package dev.itedit.core.project

import dev.itedit.core.project.SceneChanges.Change
import dev.itedit.core.project.SceneChanges.Kind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SoundDesignTest {
    private fun c(s: Double, k: Kind = Kind.CUT, str: Float = 0.5f) = Change((s * 1_000_000).toLong(), k, str)

    @Test fun mapsKindsToSounds() {
        val cues = SoundDesign.plan(listOf(c(1.0, Kind.CUT), c(2.0, Kind.FLASH), c(3.0, Kind.FADE), c(4.0, Kind.SPIKE)), { it })
        assertEquals(listOf("swipe", "snap", "close", "press"), cues.map { it.sound })
    }

    @Test fun closeChangesKeepTheStrongerOne() {
        val cues = SoundDesign.plan(listOf(c(1.0, str = 0.3f), c(1.2, Kind.FLASH, 0.9f), c(3.0)), { it })
        assertEquals(listOf("snap", "swipe"), cues.map { it.sound })
        assertEquals(1_200_000L, cues.first().timeUs)
    }

    @Test fun shiftsToTimelineAndLimitsCount() {
        val many = (1..100).map { c(it.toDouble(), str = it / 100f) }
        val cues = SoundDesign.plan(many, { it + 5_000_000L })
        assertEquals(SoundDesign.MAX_CUES, cues.size)
        assertTrue(cues.zipWithNext().all { (a, b) -> a.timeUs < b.timeUs })
        assertEquals(66_000_000L, cues.first().timeUs) // strongest 40 start at change 61 s
    }

    @Test fun strongerChangesAreLouder() {
        assertTrue(SoundDesign.volumeFor(1f) > SoundDesign.volumeFor(0f))
        assertTrue(SoundDesign.volumeFor(5f) <= SoundDesign.volumeFor(1f))
    }

    @Test fun titlesAndTransitionsGetSounds() {
        val extra = SoundDesign.extraEvents(listOf(2_000_000L), listOf(5_000_000L))
        val cues = SoundDesign.plan(listOf(c(1.0)), { it }, extra)
        assertEquals(listOf("swipe", "open", "swipe"), cues.map { it.sound })
        assertEquals(listOf(1_000_000L, 2_000_000L, 5_000_000L), cues.map { it.timeUs })
    }
}
