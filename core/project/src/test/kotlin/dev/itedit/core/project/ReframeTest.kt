package dev.itedit.core.project

import dev.itedit.core.timeline.ClipProps
import dev.itedit.core.timeline.Crop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReframeTest {
    private val wide = 16f / 9
    private val tall = 9f / 16

    @Test
    fun centeredSubjectZoomsWithoutPan() {
        val p = Reframe.plan(ClipProps(), wide, tall, List(10) { Reframe.Sample(it * 500_000L, 0.5f) })!!
        assertEquals(wide / tall, p.scale.value, 1e-4f)
        assertEquals(0f, p.x.at(1_000_000), 1e-4f)
        assertTrue(!p.x.isAnimated)
        assertNull(Reframe.plan(ClipProps(), wide, wide, emptyList()))
    }

    @Test
    fun subjectOnTheRightPansLeftAndClampsAtEdge() {
        val s = wide / tall
        val right = Reframe.plan(ClipProps(), wide, tall, List(10) { Reframe.Sample(it * 500_000L, 0.75f) })!!
        assertEquals(s * (1 - 1.5f), right.x.at(0), 1e-3f)
        val edge = Reframe.plan(ClipProps(), wide, tall, List(10) { Reframe.Sample(it * 500_000L, 1f) })!!
        assertEquals(-(s - 1), edge.x.at(0), 1e-3f)
    }

    @Test
    fun movingSubjectMakesFewSmoothKeys() {
        // Subject walks from left to right over 10 s, with one bad detection and a gap.
        val samples = List(41) { i -> Reframe.Sample(i * 250_000L, if (i == 20) 0.05f else if (i in 30..33) null else 0.3f + 0.4f * i / 40) }
        val p = Reframe.plan(ClipProps(), wide, tall, samples, Reframe.Smoothing.FOLLOW)!!
        assertTrue(p.x.isAnimated)
        assertTrue(p.x.keys.size in 2..30, "keys ${p.x.keys.size}")
        assertTrue(p.x.at(0) > p.x.at(10_000_000), "pans left as subject goes right")
        // The single bad sample is filtered out: no jump around 5 s.
        assertTrue(abs(p.x.at(5_000_000) - p.x.at(4_750_000)) < 0.1f)
    }

    @Test
    fun tallSourceIntoWideFramePansVertically() {
        val p = Reframe.plan(ClipProps(), tall, wide, List(5) { Reframe.Sample(it * 1_000_000L, 0.25f) })!!
        val s = wide / tall
        assertEquals(0f, p.x.value)
        // Subject near the top: move the picture down (positive y is down).
        assertEquals((s * 0.5f).coerceAtMost(s - 1), p.y.at(0), 1e-3f)
    }

    @Test
    fun cropIsHonoured() {
        // Left half cropped away: a subject at 0.75 of the full frame is the middle of what remains.
        val props = ClipProps(crop = Crop(left = 0.5f))
        val p = Reframe.plan(props, 32f / 9, tall, List(5) { Reframe.Sample(it * 1_000_000L, 0.75f) })!!
        assertEquals(0f, p.x.at(0), 1e-3f)
    }

    @Test
    fun motionCenterFindsTheChange() {
        val w = 20
        val h = 10
        val a = ByteArray(w * h)
        val b = ByteArray(w * h) { i -> if (i % w in 14..15) 100 else 0 }
        assertEquals(0.75f, Reframe.motionCenter(a, b, w, h, horizontal = true)!!, 0.01f)
        assertNull(Reframe.motionCenter(a, a, w, h, horizontal = true))
    }

    private fun abs(f: Float) = kotlin.math.abs(f)
}
