package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.EffectKind
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EffectsTest {
    private val t0 = Timeline(tracks = listOf(Track("v1", TrackKind.VIDEO, listOf(Clip("a", "m", 0, 0, 1_000_000)))))

    @Test fun setEffectAddsUpdatesAndRemovesOnePerKind() {
        var t = Edits.setEffect(t0, "a", EffectKind.BLUR, 0.5f)
        t = Edits.setEffect(t, "a", EffectKind.SHAKE, 0.3f)
        t = Edits.setEffect(t, "a", EffectKind.BLUR, 0.9f)
        assertEquals(listOf(EffectKind.BLUR to 0.9f, EffectKind.SHAKE to 0.3f), t.tracks[0].clips[0].effects.map { it.kind to it.intensity })
        t = Edits.setEffect(t, "a", EffectKind.BLUR, null)
        assertEquals(listOf(EffectKind.SHAKE), t.tracks[0].clips[0].effects.map { it.kind })
    }

    @Test fun curvesStayInRange() {
        for (us in 0L..5_000_000L step 33_333L) {
            val (dx, dy, rot) = EffectMath.shake(us, 1f)
            assertTrue(abs(dx) <= 0.035f + 1e-6 && abs(dy) <= 0.035f + 1e-6 && abs(rot) <= 1.5f + 1e-6)
            // The extra zoom covers the largest shake so frame edges never show.
            assertTrue(EffectMath.shakeZoom(1f) - 1f >= 2 * 0.035f)
            assertTrue(EffectMath.zoomPulse(us, 1f) in 1f..1.12f + 1e-6f)
            assertTrue(EffectMath.flash(us, 1f) in 0f..1f)
            assertTrue(EffectMath.glitchBurst(us, 1f) in 0f..1.4f)
        }
        assertEquals(1f, EffectMath.zoomPulse(123_456, 0f))
        assertEquals(0f, EffectMath.flash(0, 0f))
    }
}
