package dev.itedit.core.project

import dev.itedit.core.timeline.Edits
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.TrackKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class TitlesTest {
    private val sec = 1_000_000L
    private fun ids(): () -> String { var n = 0; return { "id${n++}" } }
    private fun empty() = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty())

    @Test fun addPlacesTitleOnTextTrackAndStacksWhenBusy() {
        val ids = ids()
        val (d1, a) = Titles.add(empty(), sec, TitleStyle(text = "Hello"), ids)
        val (d2, b) = Titles.add(d1, 2 * sec, TitleStyle(text = "مرحبا"), ids)
        val text = d2.timeline.tracks.filter { it.kind == TrackKind.TEXT }
        assertEquals(2, text.size)
        assertTrue(d2.danglingMediaIds().isEmpty())
        val layers = RenderPlan.from(d2).titles
        assertEquals(listOf("Hello", "مرحبا"), layers.map { it.style.text })
        assertNotEquals(a, b)
    }

    @Test fun setAfterSplitCopiesStyle() {
        val ids = ids()
        val (d, clipId) = Titles.add(empty(), 0, TitleStyle(text = "A"), ids)
        val split = d.copy(timeline = Edits.split(d.timeline, clipId, sec, "right"))
        val edited = Titles.set(split, "right", TitleStyle(text = "B"), ids)
        val texts = edited.timeline.tracks.flatMap { it.clips }.map { Titles.style(edited, it).text }
        assertEquals(listOf("A", "B"), texts)
        val pruned = Titles.prune(edited.copy(timeline = Edits.delete(edited.timeline, "right")))
        assertEquals(1, pruned.titles.size)
    }

    @Test fun animationsSettleAndStartHidden() {
        val style = TitleStyle(animIn = TitleAnim.FADE, animOut = TitleAnim.SLIDE_UP)
        assertEquals(0f, TitleAnimation.frame(style, 0, 3 * sec).alpha)
        assertEquals(TitleFrame(), TitleAnimation.frame(style, sec, 3 * sec))
        val leaving = TitleAnimation.frame(style, 3 * sec - 100_000, 3 * sec)
        assertTrue(leaving.dy > 0f && leaving.alpha < 1f)
        for (a in TitleAnim.entries) assertEquals(TitleFrame().copy(), TitleAnimation.shape(a, 1f).let { f -> f.copy(scale = Math.round(f.scale * 1000) / 1000f) })
        assertEquals(0.5f, TitleAnimation.shape(TitleAnim.TYPEWRITER, 0.5f).chars)
    }
}
