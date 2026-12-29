package dev.itedit.core.project

import dev.itedit.core.timeline.ColorAdjust
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PolishTest {
    private fun flat(vararg v: Int) = ByteArray(576) { v[it % v.size].toByte() }

    @Test fun darkFlatPictureGetsLifted() {
        val c = assertNotNull(Polish.autoColor(listOf(flat(30, 60, 90))))
        assertTrue(c.brightness > 0.1f && c.contrast > 0.1f, "$c")
    }

    @Test fun balancedPictureIsLeftAlone() {
        assertNull(Polish.autoColor(listOf(flat(5, 90, 100, 107, 107, 250))))
    }

    @Test fun brightPictureIsPulledDownAndKeepsOtherGrade() {
        val c = assertNotNull(Polish.autoColor(listOf(flat(200, 230, 255)), ColorAdjust(temperature = 0.3f)))
        assertTrue(c.brightness < 0f)
        assertEquals(0.3f, c.temperature)
    }

    @Test fun noFramesNoChange() = assertNull(Polish.autoColor(emptyList()))

    @Test fun soundStepCleansThenLevels() {
        val f = ClipProcessing.audioFilter(ClipProcess.POLISH_SOUND)
        assertTrue(f.startsWith(ClipProcessing.audioFilter(ClipProcess.CLEAN_AUDIO)) && "loudnorm=I=-16" in f)
    }

    @Test fun squashKeepsOneUndoStep() {
        var h = History(present = "a").push("b")
        h = h.push("c").push("d").push("e")
        val s = h.squash(2, "c")
        assertEquals(listOf("a", "b", "c"), s.past)
        assertEquals("e", s.present)
        assertEquals(h, h.squash(2, "x"))
        assertEquals(h, h.squash(1, "d"))
    }
}
