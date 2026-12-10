package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Marker
import dev.itedit.core.timeline.Speed
import dev.itedit.core.timeline.Timeline
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BeatsTest {
    /** Clicks every [periodS] from [offsetS] with an exponential decay, over a low noise floor. */
    private fun clicks(seconds: Int, periodS: Double, offsetS: Double): Waveform {
        val pps = 100
        val peaks = ByteArray(seconds * pps) { i ->
            val t = i / pps.toDouble()
            val since = ((t - offsetS) % periodS + periodS) % periodS
            val v = 20 + 220 * kotlin.math.exp(-since * 25)
            v.toInt().coerceAtMost(255).toByte()
        }
        return Waveform(pps, peaks)
    }

    private fun assertOnGrid(beats: List<Long>, periodS: Double, offsetS: Double) {
        val periodUs = periodS * 1e6
        for (b in beats.drop(1).dropLast(1)) {
            val phase = ((b - offsetS * 1e6) % periodUs + periodUs) % periodUs
            assertTrue(minOf(phase, periodUs - phase) <= 20_000, "beat at $b is off the grid")
        }
    }

    @Test fun finds120Bpm() {
        val r = Beats.detect(clicks(20, 0.5, 0.0), 0, 20_000_000)!!
        assertEquals(120f, r.bpm, 3f)
        assertTrue(r.beatsUs.size in 37..41, "${r.beatsUs.size} beats")
        assertOnGrid(r.beatsUs, 0.5, 0.0)
    }

    @Test fun finds90BpmWithOffsetInsideARange() {
        val r = Beats.detect(clicks(30, 60.0 / 90, 0.13), 5_000_000, 25_000_000)!!
        assertEquals(90f, r.bpm, 3f)
        assertTrue(r.beatsUs.all { it in 5_000_000 until 25_000_000 })
        assertOnGrid(r.beatsUs, 60.0 / 90, 0.13)
    }

    @Test fun silenceAndShortRangesHaveNoBeats() {
        assertNull(Beats.detect(Waveform(100, ByteArray(3000)), 0, 30_000_000))
        assertNull(Beats.detect(clicks(1, 0.5, 0.0), 0, 1_000_000))
    }

    @Test fun mapsToTimelineAndReplacesOnlyBeatMarkers() {
        val clip = Clip("c", "m", 10_000_000, 2_000_000, 6_000_000, speed = Speed(2f))
        val times = Beats.onTimeline(clip, listOf(1_000_000L, 2_000_000, 3_000_000, 4_000_000, 5_000_000, 6_000_000), every = 2)
        assertEquals(listOf(10_000_000L, 11_000_000), times)

        val user = Marker("u", 10_000_000, "M1")
        var n = 0
        val tl = Timeline.empty().copy(markers = listOf(user, Marker("old", 10_500_000, Beats.LABEL, Beats.COLOR)))
        val next = Beats.setMarkers(tl, 10_000_000, 12_000_000, times) { "b${n++}" }
        assertEquals(listOf("u", "b0"), next.markers.map { it.id }) // same-time beat skipped, old beat replaced
        assertEquals(listOf("u"), Beats.clear(next).markers.map { it.id })
    }
}
