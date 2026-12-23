package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FaithfulSrTest {
    private fun rgb(r: Int, g: Int, b: Int) = (255 shl 24) or (r shl 16) or (g shl 8) or b

    @Test fun colourShiftIsRemovedButDetailStays() {
        val w = 4; val h = 4; val s = 4
        val src = IntArray(w * h) { rgb(100, 120, 140) }
        // The network result is too bright (+30) and has a fine checker pattern (+-10).
        val sr = IntArray(w * h * s * s) { i -> val d = if ((i % 2 == 0) == ((i / (w * s)) % 2 == 0)) 10 else -10; rgb(130 + d, 150 + d, 170 + d) }
        FaithfulSr.backProject(sr, src, w, h, s)
        // Block average is back at the source colour...
        var r = 0
        for (y in 0 until s) for (x in 0 until s) r += sr[(8 + y) * w * s + 8 + x] shr 16 and 255
        assertEquals(100, (r / (s * s.toDouble())).toInt())
        // ...and the pattern survived.
        assertTrue(sr.map { it shr 16 and 255 }.toSet().size > 1)
    }

    @Test fun matchingResultIsUnchanged() {
        val sr = IntArray(2 * 2 * 16) { rgb(50, 60, 70) }
        FaithfulSr.backProject(sr, IntArray(4) { rgb(50, 60, 70) }, 2, 2, 4)
        assertTrue(sr.all { it == rgb(50, 60, 70) })
    }
}
