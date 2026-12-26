package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AlignSnapTest {
    @Test fun snapsToFrameCentre() {
        val h = AlignSnap.snap(0.505f, 0.1f, emptyList(), 0.012f)
        assertEquals(0.5f, 0.505f + h.delta, 1e-5f)
        assertEquals(0.5f, h.line)
    }

    @Test fun snapsLeftEdgeToOtherBoxEdge() {
        val h = AlignSnap.snap(0.7f, 0.1f, listOf(0.61f), 0.012f) // left edge 0.6 -> 0.61
        assertEquals(0.01f, h.delta, 1e-5f)
        assertEquals(0.61f, h.line)
    }

    @Test fun farAwayDoesNotSnap() {
        assertNull(AlignSnap.snap(0.8f, 0.05f, listOf(0.2f), 0.012f).line)
    }
}
