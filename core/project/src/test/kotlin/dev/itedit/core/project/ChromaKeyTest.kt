package dev.itedit.core.project

import dev.itedit.core.timeline.ChromaKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChromaKeyTest {
    private val green = ChromaKey()

    @Test fun keyColorAndItsShadowsVanishWhileSkinStays() {
        assertEquals(0f, ChromaMath.alpha(green, 0f, 0.69f, 0.25f))
        assertEquals(0f, ChromaMath.alpha(green, 0f, 0.45f, 0.16f)) // darker green screen
        assertEquals(1f, ChromaMath.alpha(green, 0.87f, 0.67f, 0.55f)) // skin tone
        assertEquals(1f, ChromaMath.alpha(green, 0.9f, 0.1f, 0.1f))
    }

    @Test fun blueKeyLeavesGreenAlone() {
        val blue = ChromaKey(color = ChromaKey.BLUE)
        assertEquals(0f, ChromaMath.alpha(blue, 0f, 0.28f, 0.73f))
        assertTrue(ChromaMath.alpha(blue, 0f, 0.69f, 0.25f) > 0.99f)
    }
}
