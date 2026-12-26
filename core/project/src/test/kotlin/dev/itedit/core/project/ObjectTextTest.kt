package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ObjectTextTest {
    // 10x10 mask with an object in columns 4..5, rows 2..7.
    private val side = 10
    private val mask = IntArray(side * side) { if (it % side in 4..5 && it / side in 2..7) 255 else 0 }

    @Test fun boundsOfTheObject() {
        val b = assertNotNull(ObjectTextMath.bounds(mask, side))
        assertEquals(0.4f, b[0]); assertEquals(0.2f, b[1]); assertEquals(0.6f, b[2]); assertEquals(0.8f, b[3])
        assertNull(ObjectTextMath.bounds(IntArray(100), side))
    }

    @Test fun bandsThroughTheObjectSplitAndOthersStayWhole() {
        val through = ObjectTextMath.freeSpans(mask, side, 100, 100, 30f, 40f, 0f, 0f, 5f)
        assertEquals(2, through.size)
        assertEquals(0f..40f, through[0]); assertEquals(60f..100f, through[1])
        val above = ObjectTextMath.freeSpans(mask, side, 100, 100, 0f, 10f, 5f, 0f, 5f)
        assertEquals(listOf(5f..95f), above)
    }

    @Test fun gapKeepsTextAwayFromTheEdge() {
        val s = ObjectTextMath.freeSpans(mask, side, 100, 100, 30f, 40f, 0f, 10f, 5f)
        assertEquals(0f..30f, s[0]); assertEquals(70f..100f, s[1])
    }

    @Test fun wordsFlowAroundTheObjectLeftToRight() {
        val widths = FloatArray(8) { 15f }
        val spots = ObjectTextMath.flow(widths, 5f, 10f, 100, 100, 30f, 0f, false) { a, b ->
            ObjectTextMath.freeSpans(mask, side, 100, 100, a, b, 0f, 0f, 5f)
        }
        assertEquals(8, spots.size)
        // Line one: two words left of the object (0..40), then two right of it (60..100).
        assertEquals(listOf(0f, 20f, 60f, 80f), spots.take(4).map { it.x })
        assertTrue(spots.take(4).all { it.y == 30f })
        assertTrue(spots.none { it.x + 15f > 40f && it.x < 60f && it.y in 20f..70f })
    }

    @Test fun rightToLeftStartsAtTheRightEdge() {
        val spots = ObjectTextMath.flow(FloatArray(2) { 15f }, 5f, 10f, 100, 100, 0f, 0f, true) { _, _ -> listOf(0f..100f) }
        assertEquals(85f, spots[0].x); assertEquals(65f, spots[1].x)
        assertTrue(ObjectTextMath.isRtl("مرحبا")); assertTrue(!ObjectTextMath.isRtl("hello"))
    }

    @Test fun rowsMixSizesAndCoverTheBox() {
        val rows = ObjectTextMath.fillRows(10f, 100f, 10f)
        assertTrue(rows.map { it.scale }.toSet().size > 1)
        assertTrue(rows.last().y < 100f && rows.first().y == 10f)
    }

    // A filled disc in a 40x40 grid.
    private val dside = 40
    private val disc = IntArray(dside * dside) { val x = it % dside - 20; val y = it / dside - 20; if (x * x + y * y <= 15 * 15) 255 else 0 }

    @Test fun distanceGrowsTowardTheMiddle() {
        val d = ObjectTextMath.edgeDistance(disc, dside)
        assertEquals(0f, d[0])
        assertTrue(d[20 * dside + 20] > d[20 * dside + 8] && d[20 * dside + 8] > 0f)
        assertTrue(d[20 * dside + 20] in 13f..17f)
    }

    @Test fun meshKeepsOutsideAndEdgeAndSqueezesTheInside() {
        val cols = 40; val rows = 40
        val flat = ObjectTextMath.bendMesh(disc, dside, 400, 400, cols, rows, 0f)
        val bent = ObjectTextMath.bendMesh(disc, dside, 400, 400, cols, rows, 1f)
        fun idx(i: Int, j: Int) = (j * (cols + 1) + i) * 2
        // Outside the disc and the exact centre do not move.
        assertEquals(flat[idx(0, 0)], bent[idx(0, 0)]); assertEquals(flat[idx(20, 20)], bent[idx(20, 20)])
        // Half way to the edge the point moves toward the middle: x of the right half shrinks.
        val i = 30
        assertTrue(bent[idx(i, 20)] < flat[idx(i, 20)] && bent[idx(i, 20)] > 200f)
        val l = 10
        assertTrue(bent[idx(l, 20)] > flat[idx(l, 20)] && bent[idx(l, 20)] < 200f)
        assertTrue(flat.indices.all { bent[it].isFinite() })
    }
}
