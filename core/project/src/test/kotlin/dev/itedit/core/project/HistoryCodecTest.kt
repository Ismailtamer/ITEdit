package dev.itedit.core.project

import dev.itedit.core.timeline.Timeline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HistoryCodecTest {
    private fun doc(name: String) = ProjectDocument(id = "p", name = name, createdAtMs = 1, modifiedAtMs = 1, timeline = Timeline.empty())

    @Test fun roundTripKeepsUndoAndRedo() {
        val h = History(present = doc("a")).push(doc("b")).push(doc("c")).undo()
        val back = HistoryCodec.decode(HistoryCodec.encode(h), h.present)
        assertEquals(listOf("a"), back.past.map { it.name })
        assertEquals("b", back.present.name)
        assertEquals(listOf("c"), back.future.map { it.name })
    }

    @Test fun newerOpenedDocumentKeepsSavedPresentAsUndoStep() {
        val h = History(present = doc("a")).push(doc("b"))
        val back = HistoryCodec.decode(HistoryCodec.encode(h), doc("recovered"))
        assertEquals(listOf("a", "b"), back.past.map { it.name })
        assertTrue(!back.canRedo)
    }

    @Test fun missingOrDamagedGivesFreshHistory() {
        assertEquals(History(present = doc("a")), HistoryCodec.decode(null, doc("a")))
        assertEquals(History(present = doc("a")), HistoryCodec.decode("{oops", doc("a")))
    }

    @Test fun stepsAreBounded() {
        var h = History(present = doc("0"), limit = 100)
        for (i in 1..50) h = h.push(doc("$i"))
        assertEquals(HistoryCodec.MAX_STEPS, HistoryCodec.decode(HistoryCodec.encode(h), h.present).past.size)
    }

    @Test fun timestampOnlyDifferenceKeepsRedo() {
        val h = History(present = doc("a")).push(doc("b")).undo()
        val back = HistoryCodec.decode(HistoryCodec.encode(h), h.present.copy(modifiedAtMs = 99))
        assertTrue(back.canRedo)
        assertTrue(back.past.isEmpty())
    }
}
