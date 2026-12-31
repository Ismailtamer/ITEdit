package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BehindTest {
    private val b = BehindSubject("m", clipStartUs = 1_000_000, sourceStartUs = 5_000_000)

    @Test fun sourceTimeFollowsTheBaseClip() {
        assertEquals(5_000_000, b.sourceAt(1_000_000))
        assertEquals(6_000_000, b.sourceAt(2_000_000))
        assertEquals(5_000_000, b.sourceAt(0))
    }

    @Test fun subjectPixelsHideAndBackgroundStays() {
        val data = byteArrayOf(0, 0, 255.toByte(), 255.toByte())
        val out = IntArray(2)
        BehindMath.hideMask(data, 2, 2, 5_000_000, 1_000_000, b, 1_000_000, out)
        assertEquals(0, out[0] ushr 24)
        assertEquals(0, out[1] ushr 24)
        BehindMath.hideMask(data, 2, 2, 5_000_000, 1_000_000, b, 2_000_000, out)
        assertEquals(255, out[0] ushr 24)
        assertEquals(255, out[1] ushr 24)
    }

    @Test fun blendsBetweenSamples() {
        val data = byteArrayOf(0, 255.toByte())
        val out = IntArray(1)
        BehindMath.hideMask(data, 2, 1, 5_000_000, 1_000_000, b, 1_500_000, out)
        assertTrue(out[0] ushr 24 in 1..254)
    }

    @Test fun splitOnlyWhenSomethingStaysInFront() {
        val plain = TitleStyle(behind = b, blocks = listOf(TitleBlock(text = "one")))
        assertTrue(!plain.splitsBehind)
        assertTrue(plain.copy(blocks = listOf(TitleBlock(text = "one", inFront = true))).splitsBehind)
        assertTrue(plain.copy(behind = b.copy(mainInFront = true)).splitsBehind)
        assertTrue(!plain.copy(behind = b.copy(mode = BehindMode.INSIDE, mainInFront = true)).splitsBehind)
        assertEquals(setOf("a", "b"), TitleStyle(fontKey = "a", blocks = listOf(TitleBlock(fontKey = "b"), TitleBlock())).fontKeys)
    }
}
