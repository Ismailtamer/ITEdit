package dev.itedit.core.project

import dev.itedit.core.timeline.EffectKind
import dev.itedit.core.timeline.TransitionKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PopularLooksTest {
    @Test fun builtInsAreNamedUniqueAndRoundTrip() {
        val all = PopularLooks.all
        assertTrue(all.all { PopularLooks.isPopular(it.name) && PopularLooks.isBuiltIn(it.name) })
        assertEquals(all.size, all.map { it.name }.toSet().size)
        all.forEach { assertEquals(it, Presets.decode(Presets.encode(it))) }
    }

    @Test fun specKeepsOnlyKnownThingsAndClampsNumbers() {
        val p = assertNotNull(
            PopularLooks.fromSpec(
                """```json
                {"name":"Pop","color":{"saturation":5,"contrast":-9,"vignette":3},
                 "effects":[{"kind":"glitch","intensity":9},{"kind":"MAGIC_SPARKLE"},{"kind":"CUSTOM"},{"kind":"GLITCH"}],
                 "transition":"zoom_in"}```""",
            ),
        )
        assertEquals("Popular: Pop", p.name)
        assertEquals(listOf(EffectKind.GLITCH), p.effects!!.map { it.kind })
        assertEquals(1f, p.effects!![0].intensity)
        assertEquals(1f, p.color!!.saturation)
        assertEquals(-0.5f, p.color!!.contrast)
        assertEquals(1f, p.color!!.vignette)
        assertEquals(TransitionKind.ZOOM_IN, p.transition!!.kind)
    }

    @Test fun specWithNothingUsableOrBrokenJsonIsNull() {
        assertNull(PopularLooks.fromSpec("""{"name":"x","effects":[{"kind":"NOPE"}],"transition":"TELEPORT"}"""))
        assertNull(PopularLooks.fromSpec("not json"))
    }

    @Test fun statsGiveBlackAndWhiteVignetteForGreyDarkEdgedFrames() {
        val p = PopularLooks.fromStats("Tribute", PopularLooks.FrameStats(0.02f, 0.3f, 0.35f, 0.05f, 0.25f, 4f))
        val kinds = p.effects!!.map { it.kind }
        assertTrue(EffectKind.BLACK_WHITE in kinds && EffectKind.VIGNETTE in kinds)
        assertEquals(TransitionKind.FADE_BLACK, p.transition!!.kind)
    }

    @Test fun fastCutsGetZoomPulse() {
        val p = PopularLooks.fromStats("Fast", PopularLooks.FrameStats(0.5f, 0.3f, 0.5f, 0f, 0f, 60f))
        assertTrue(p.effects!!.any { it.kind == EffectKind.ZOOM_PULSE })
        assertEquals(TransitionKind.ZOOM_IN, p.transition!!.kind)
    }

    @Test fun missingListIsReadAndCapped() {
        assertEquals(listOf("gold dust"), PopularLooks.missing("""{"missing":["gold dust"," "]}"""))
        assertEquals(emptyList(), PopularLooks.missing("nope"))
    }

    @Test fun templateHasPhotoSlotLookAndTexts() {
        val look = PopularLooks.all.first()
        val doc = PopularTemplates.document("x", "T", look, PopularTemplates.photoRef(10))
        val clip = doc.timeline.tracks.first().clips.single()
        assertEquals(look.effects, clip.effects)
        assertEquals("PORTRAIT_9_16", doc.outputAspect)
        assertEquals(2, doc.titles.size)
    }
}
