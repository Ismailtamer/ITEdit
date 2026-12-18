package dev.itedit.core.timeline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SpotTest {
    private val sec = US_PER_SECOND
    private val base = Timeline(listOf(
        Track("v1", TrackKind.VIDEO, listOf(Clip("a", "m", startUs = 0, sourceStartUs = 0, sourceEndUs = 4 * sec, linkId = "link"))),
        Track("a1", TrackKind.AUDIO, listOf(Clip("music", "m2", startUs = 0, sourceStartUs = 0, sourceEndUs = 4 * sec))),
    ))

    @Test fun blurSpotIsAMaskedMutedCopyOnANewLaneAbove() {
        val t = Edits.addSpot(base, "a", SpotKind.BLUR, "s", "o1")
        val (lane, spot) = t.findClip("s")
        assertEquals(TrackKind.OVERLAY, lane.kind)
        assertTrue(lane.muted)
        assertEquals(0L, spot.startUs)
        assertEquals(4 * sec, spot.endUs)
        assertNotNull(spot.mask)
        assertEquals(null, spot.linkId)
        assertEquals(listOf(EffectKind.BLUR), spot.effects.map { it.kind })
        assertEquals(base.findClip("a").second, t.findClip("a").second)
    }

    @Test fun mosaicAndMagnifier() {
        assertEquals(listOf(EffectKind.PIXELATE), Edits.addSpot(base, "a", SpotKind.MOSAIC, "s", "o1").findClip("s").second.effects.map { it.kind })
        val m = Edits.addSpot(base, "a", SpotKind.MAGNIFIER, "s", "o1").findClip("s").second
        assertEquals(2f, m.props.scale.value)
        assertTrue(m.effects.isEmpty())
    }

    @Test fun refusesAudioClips() {
        assertFailsWith<EditException> { Edits.addSpot(base, "music", SpotKind.BLUR, "s", "o1") }
    }
}
