package dev.itedit.core.project

import dev.itedit.core.project.SceneChanges.FrameSig
import dev.itedit.core.project.SceneChanges.H
import dev.itedit.core.project.SceneChanges.Kind
import dev.itedit.core.project.SceneChanges.Move
import dev.itedit.core.project.SceneChanges.W
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SceneChangesTest {
    private fun scene(seed: Long, dx: Float = 0f, dy: Float = 0f, zoom: Float = 1f, gain: Float = 1f): ByteArray {
        val r = Random(seed)
        // Smooth, high-contrast texture (sum of sines) so shifts and zooms are measurable and different seeds differ a lot.
        val fx = DoubleArray(8) { (r.nextDouble() - 0.5) * 1.0 }
        val fy = DoubleArray(8) { (r.nextDouble() - 0.5) * 1.0 }
        val ph = DoubleArray(8) { r.nextDouble() * 6.28 }
        return ByteArray(W * H) { i ->
            val x = (i % W - (W - 1) / 2.0) / zoom + (W - 1) / 2.0 + dx
            val y = (i / W - (H - 1) / 2.0) / zoom + (H - 1) / 2.0 + dy
            var v = 128.0
            for (k in 0 until 8) v += 22 * Math.sin(fx[k] * x + fy[k] * y + ph[k])
            (v * gain).coerceIn(0.0, 255.0).toInt().toByte()
        }
    }

    private fun sigs(frames: List<ByteArray>) = frames.mapIndexed { i, f -> FrameSig(i * 200_000L, f) }

    @Test fun hardCutIsFoundOnceAndSplitsScenes() {
        val frames = List(10) { scene(1) } + List(10) { scene(2) }
        val r = SceneChanges.analyze(sigs(frames))
        assertEquals(listOf(Kind.CUT), r.changes.map { it.kind })
        assertEquals(10 * 200_000L, r.changes.single().timeUs)
        assertEquals(2, r.scenes.size)
    }

    @Test fun panIsNotACutAndIsNamed() {
        val frames = List(12) { scene(3, dx = it * 0.8f) }
        val r = SceneChanges.analyze(sigs(frames))
        assertTrue(r.changes.isEmpty(), "pan flagged: ${r.changes}")
        assertEquals(Move.PAN_RIGHT, r.scenes.single().move)
    }

    @Test fun zoomInIsRecognised() {
        val frames = List(12) { scene(4, zoom = 1f + it * 0.05f) }
        val r = SceneChanges.analyze(sigs(frames))
        assertTrue(r.changes.isEmpty(), "zoom flagged: ${r.changes}")
        assertEquals(Move.ZOOM_IN, r.scenes.single().move)
    }

    @Test fun staticShotIsStatic() {
        val r = SceneChanges.analyze(sigs(List(10) { scene(5) }))
        assertEquals(Move.STATIC, r.scenes.single().move)
    }

    @Test fun oneFrameFlashIsAFlashNotACut() {
        val frames = List(5) { scene(6) } + listOf(scene(6, gain = 3.5f)) + List(5) { scene(6) }
        val r = SceneChanges.analyze(sigs(frames))
        assertEquals(listOf(Kind.FLASH), r.changes.map { it.kind })
    }

    @Test fun fadeToBlackIsAFade() {
        val frames = List(4) { scene(7) } + listOf(0.7f, 0.4f, 0.15f, 0f, 0f).map { scene(7, gain = it) }
        val r = SceneChanges.analyze(sigs(frames))
        assertTrue(r.changes.any { it.kind == Kind.FADE }, "no fade: ${r.changes}")
        assertTrue(r.changes.none { it.kind == Kind.CUT })
    }

    @Test fun fewerThanTwoSamplesGivesNothing() {
        assertTrue(SceneChanges.analyze(emptyList()).changes.isEmpty())
    }
}
