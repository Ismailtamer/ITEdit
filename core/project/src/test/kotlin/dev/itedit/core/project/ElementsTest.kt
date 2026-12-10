package dev.itedit.core.project

import dev.itedit.core.timeline.Timeline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ElementsTest {
    @Test fun everyElementDrawsSomethingAndNamesAreUnique() {
        for (e in Elements.ALL) assertTrue(e.style.text.isNotBlank() || e.style.blocks.isNotEmpty(), e.name)
        assertEquals(Elements.ALL.size, Elements.ALL.map { it.name }.toSet().size)
        for (c in Elements.Category.entries) assertTrue(Elements.of(c).isNotEmpty(), c.label)
    }

    @Test fun elementLandsAsTitleClip() {
        var n = 0
        val doc = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty())
        val shape = Elements.of(Elements.Category.SHAPES).first().style
        val (next, clipId) = Titles.add(doc, 0, shape, { "id${n++}" })
        val clip = next.timeline.findClip(clipId).second
        assertEquals(shape, Titles.style(next, clip))
    }
}
