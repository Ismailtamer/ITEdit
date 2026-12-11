package dev.itedit.core.project

import dev.itedit.core.timeline.AudioFx
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Timeline
import kotlin.math.abs
import kotlin.math.log10
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AudioFxTest {
    private val sec = 1_000_000L
    private fun db(x: Double) = 20 * log10(x)

    @Test fun fadesRampAtBothEnds() {
        assertEquals(0f, AudioMath.fadeGain(0, 10 * sec, sec, sec))
        assertEquals(0.5f, AudioMath.fadeGain(sec / 2, 10 * sec, sec, sec), 1e-4f)
        assertEquals(1f, AudioMath.fadeGain(5 * sec, 10 * sec, sec, sec))
        assertEquals(0f, AudioMath.fadeGain(10 * sec, 10 * sec, sec, sec))
    }

    @Test fun eqBandsHitTheirGains() {
        val fs = 48_000.0
        val (low, mid, high) = AudioMath.eqBands(6f, -4f, 9f, fs)
        assertEquals(6.0, db(low.magnitude(20.0, fs)), 0.2)
        assertEquals(0.0, db(low.magnitude(10_000.0, fs)), 0.2)
        assertEquals(-4.0, db(mid.magnitude(1000.0, fs)), 0.05)
        assertEquals(9.0, db(high.magnitude(18_000.0, fs)), 0.3)
        assertEquals(0.0, db(high.magnitude(50.0, fs)), 0.1)
        val flat = AudioMath.eqBands(0f, 0f, 0f, fs)
        assertTrue(flat.all { abs(it.process(0.5) - 0.5) < 1e-9 })
    }

    @Test fun duckingDipsInsideRangesWithRamps() {
        val ranges = listOf(sec until 3 * sec)
        assertEquals(1f, AudioMath.duckGain(0, ranges))
        assertEquals(AudioMath.dbToGain(-12f), AudioMath.duckGain(2 * sec, ranges), 1e-5f)
        val mid = AudioMath.duckGain(sec - 125_000, ranges)
        assertTrue(mid < 1f && mid > AudioMath.dbToGain(-12f))
    }

    @Test fun fadesAreCappedToTheClipAndDuckRangesMerge() {
        val d = ImportPlanner.place(
            ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty()),
            listOf(MediaRef("a", MediaKind.VIDEO, "a.mp4", "content://a", durationUs = 2 * sec), MediaRef("b", MediaKind.VIDEO, "b.mp4", "content://b", durationUs = sec)),
            0,
        ) { "c" + it() }.document
        val t = Edits.setAudioFx(d.timeline, d.timeline.tracks[0].clips[1].id, AudioFx(fadeInUs = 3 * sec, fadeOutUs = 3 * sec))
        val fx = t.tracks[0].clips[1].audio
        assertEquals(sec, fx.fadeInUs)
        assertEquals(0L, fx.fadeOutUs)
        assertEquals(listOf(0L until 3 * sec), RenderPlan.from(d).duckRanges)
    }

    private var n = 0
    private fun it() = n++.toString()

    @Test
    fun panKeepsCentreAndPower() {
        val (l, r) = AudioMath.panGains(0f)
        assertEquals(1f, l, 1e-5f); assertEquals(1f, r, 1e-5f)
        for (p in listOf(-1f, -0.4f, 0.7f, 1f)) {
            val (a, b) = AudioMath.panGains(p)
            assertEquals(2f, a * a + b * b, 1e-4f)
        }
        val (hl, hr) = AudioMath.panGains(-1f)
        assertTrue(hr < 1e-5f && hl > 1.41f)
    }

    @Test
    fun compressorSquashesLoudPartsAndLiftsQuietOnes() {
        val c = AudioMath.Compressor(48_000.0)
        assertEquals(6f, c.staticGainDb(-40f), 1e-4f)
        assertEquals(6f - 12f * (2f / 3f), c.staticGainDb(-12f), 1e-4f)
        // Settled on a loud constant signal, output is quieter than input; on a quiet one, louder.
        var y = 0.0
        repeat(48_000) { y = c.process(0.5) }
        assertTrue(y < 0.5)
        val q = AudioMath.Compressor(48_000.0)
        repeat(48_000) { y = q.process(0.01) }
        assertTrue(y > 0.01)
    }
}
