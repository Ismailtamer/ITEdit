package dev.itedit.core.project

import dev.itedit.core.project.PhotoMotionMath.KenBurnsPreset
import dev.itedit.core.timeline.CameraMove
import dev.itedit.core.timeline.Easing
import dev.itedit.core.timeline.KenBurns
import dev.itedit.core.timeline.Parallax
import dev.itedit.core.timeline.ViewRect
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PhotoMotionTest {
    private fun close(a: Float, b: Float, eps: Float = 1e-3f) = assertTrue(abs(a - b) < eps, "$a != $b")

    @Test fun kenBurnsHitsStartAndEnd() {
        val kb = KenBurns(ViewRect(0.4f, 0.5f, 1.25f), ViewRect(0.6f, 0.5f, 1.5f), Easing.LINEAR)
        assertEquals(kb.start, PhotoMotionMath.viewAt(kb, 0f))
        val end = PhotoMotionMath.viewAt(kb, 1f)
        close(end.cx, 0.6f); close(end.zoom, 1.5f)
    }

    @Test fun zoomMovesEvenlyInLogSpace() {
        val kb = KenBurns(ViewRect(zoom = 1f), ViewRect(zoom = 4f), Easing.LINEAR)
        close(PhotoMotionMath.viewAt(kb, 0.5f).zoom, 2f)
    }

    @Test fun windowNeverLeavesThePicture() {
        for (preset in KenBurnsPreset.entries) for (i in 0..20) {
            val t = PhotoMotionMath.kenBurnsTransform(preset.motion(), i / 20f)
            assertTrue(t.coversFrame, "$preset at $i shows an edge: $t")
        }
        // A window at the very edge is pulled back inside.
        val c = PhotoMotionMath.clamp(ViewRect(0f, 1f, 2f))
        close(c.cx, 0.25f); close(c.cy, 0.75f)
    }

    @Test fun kenBurnsCenterLandsInTheMiddle() {
        val kb = KenBurns(ViewRect(0.3f, 0.7f, 2f), ViewRect(0.3f, 0.7f, 2f))
        val (x, y) = PhotoMotionMath.kenBurnsTransform(kb, 0.5f).sample(0.5f, 0.5f)
        close(x, 0.3f); close(y, 0.7f)
    }

    @Test fun everyParallaxMoveKeepsEveryLayerCovering() {
        val depths = listOf(0.1f, 0.5f, 0.9f)
        for (move in CameraMove.entries) for (focus in listOf(0f, 0.5f, 1f)) {
            val p = Parallax(move, strength = 1f, focus = focus)
            for (i in 0..30) PhotoMotionMath.layerTransforms(p, depths, i / 30f).forEach {
                assertTrue(it.coversFrame, "$move focus $focus at $i: $it")
            }
        }
    }

    @Test fun nearLayersMoveMoreThanFarOnes() {
        val p = Parallax(CameraMove.PAN_RIGHT, strength = 1f, easing = Easing.LINEAR)
        val (far, near) = PhotoMotionMath.layerTransforms(p, listOf(0.1f, 0.9f), 1f)
        assertTrue(abs(near.dx) > abs(far.dx))
        // The camera goes right, so the scene slides left.
        assertTrue(near.dx < 0f)
    }

    @Test fun focusLayerStaysStill() {
        val p = Parallax(CameraMove.SWAY, strength = 1f, focus = 0.5f)
        val a = PhotoMotionMath.layerTransforms(p, listOf(0.5f), 0.1f).single()
        val b = PhotoMotionMath.layerTransforms(p, listOf(0.5f), 0.3f).single()
        assertEquals(a, b)
    }

    @Test fun pushInGrowsNearLayersFaster() {
        val p = Parallax(CameraMove.DOLLY_IN, strength = 1f)
        val start = PhotoMotionMath.layerTransforms(p, listOf(0f, 1f), 0f)
        val end = PhotoMotionMath.layerTransforms(p, listOf(0f, 1f), 1f)
        assertTrue(end[1].scale / start[1].scale > end[0].scale / start[0].scale)
    }
}
