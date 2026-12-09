package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class HistoryTest {
    @Test fun undoRedoAndLimit() {
        var h = History(present = 0, limit = 3)
        for (i in 1..5) h = h.push(i)
        assertEquals(listOf(2, 3, 4), h.past)
        h = h.undo().undo()
        assertEquals(3, h.present)
        h = h.redo()
        assertEquals(4, h.present)
        h = h.push(9)
        assertFalse(h.canRedo)
        assertEquals(h, h.push(9))
    }
}
