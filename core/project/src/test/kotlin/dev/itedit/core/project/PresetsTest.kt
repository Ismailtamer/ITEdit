package dev.itedit.core.project

import dev.itedit.core.timeline.AudioFx
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.ClipEffect
import dev.itedit.core.timeline.ColorAdjust
import dev.itedit.core.timeline.EditException
import dev.itedit.core.timeline.EffectKind
import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.FrameRate
import dev.itedit.core.timeline.Mask
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class PresetsTest {
    private val sec = 1_000_000L
    private fun timeline() = Timeline(
        tracks = listOf(
            Track("v1", TrackKind.VIDEO, listOf(Clip("a", "m", 0, 0, 4 * sec), Clip("b", "m", 4 * sec, 0, 4 * sec))),
        ),
        frameRate = FrameRate.FPS_30,
    )

    @Test fun captureTakesOnlyChangedPartsAndAppliesThem() {
        var t = Edits.setColor(timeline(), "a", ColorAdjust(brightness = 0.3f))
        t = Edits.addEffect(t, "a", EffectKind.BLUR, 0.4f)
        t = Edits.addEffect(t, "a", EffectKind.BLUR, 0.9f)
        t = Edits.setMask(t, "a", Mask())
        val a = t.findClip("a").second
        assertEquals(setOf(PresetPart.COLOR, PresetPart.EFFECTS, PresetPart.MASK), Presets.partsOf(a))
        val p = Presets.capture(" Dreamy ", a)
        assertEquals("Dreamy", p.name)
        assertNull(p.audio)
        val applied = Presets.apply(t, listOf("b"), Presets.decode(Presets.encode(p))).findClip("b").second
        assertEquals(a.color, applied.color)
        assertEquals(a.effects, applied.effects)
        assertEquals(a.mask, applied.mask)
        assertEquals(AudioFx(), applied.audio)
    }

    @Test fun effectStackAllowsDuplicatesReorderAndDisable() {
        var t = Edits.addEffect(timeline(), "a", EffectKind.BLUR)
        t = Edits.addEffect(t, "a", EffectKind.GLITCH)
        t = Edits.addEffect(t, "a", EffectKind.BLUR, 0.2f)
        t = Edits.moveEffect(t, "a", 2, 0)
        t = Edits.updateEffect(t, "a", 1, enabled = false)
        val fx = t.findClip("a").second.effects
        assertEquals(listOf(EffectKind.BLUR, EffectKind.BLUR, EffectKind.GLITCH), fx.map { it.kind })
        assertEquals(listOf(true, false, true), fx.map { it.enabled })
        assertEquals(0.2f, fx[0].intensity)
        assertEquals(2, Edits.removeEffect(t, "a", 0).findClip("a").second.effects.size)
        assertFailsWith<EditException> { Edits.updateEffect(t, "a", 7, intensity = 1f) }
    }

    @Test fun badFilesGiveAPlainReason() {
        val e = assertFailsWith<IllegalArgumentException> { Presets.decode("{\"nope\":") }
        assertEquals("Not an ITEdit preset file", e.message)
        // Old effect entries without "enabled" still load.
        val p = Presets.decode("""{"name":"x","effects":[{"kind":"BLUR","intensity":0.5}]}""")
        assertEquals(listOf(ClipEffect(EffectKind.BLUR, 0.5f)), p.effects)
    }
}

class TitlePresetTest {
    @Test fun titlePresetKeepsWordsAndBlocks() {
        val style = TitleStyle.PRESETS.first { it.first == "Lower third" }.second.copy(text = "Hello")
        val p = Presets.decode(Presets.encode(Presets.captureTitle("Mine", style)))
        assertEquals("", p.title?.text)
        val applied = Presets.titleStyle(TitleStyle(text = "Keep me"), p)
        assertEquals("Keep me", applied.text)
        assertEquals(2, applied.blocks.size)
        assertEquals(TitleShape.BAR, applied.blocks[0].shape)
        assertEquals("title style", p.summary)
    }

    @Test fun builtInLooksSurviveEncodingAndHaveUniqueNames() {
        assertEquals(VideoLooks.all.size, VideoLooks.all.map { it.name }.toSet().size)
        for (p in VideoLooks.all) {
            assertEquals(p, Presets.decode(Presets.encode(p)))
            Presets.apply(timeline(), listOf("a"), p)
        }
    }
}
