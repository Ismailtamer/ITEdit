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

    @Test fun oldProjectsKeepTheirLook() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val old = json.decodeFromString(TitleStyle.serializer(), """{"text":"Hi","boxColor":-16777216,"shadow":true}""")
        assertEquals(TitleStyle(text = "Hi", boxColor = 0xFF000000.toInt()), old)
        // Defaults match the renderer's earlier fixed values.
        assertEquals(0xA0000000.toInt(), old.shadowColor)
        assertEquals(0.35f, old.boxPadX)
        assertEquals(1f, old.lineSpacing)
    }

    @Test fun opacityRoundTripsAndKeepsColor() {
        val red = 0xFFFF3B30.toInt()
        val half = TitleStyle.withOpacity(red, 0.5f)
        assertEquals(red and 0xFFFFFF, half and 0xFFFFFF)
        assertEquals(0.5f, TitleStyle.opacity(half), 0.01f)
        assertEquals(0, TitleStyle.withOpacity(red, -1f) ushr 24)
        assertEquals(255, TitleStyle.withOpacity(red, 2f) ushr 24)
    }

    @Test fun looksKeepWordsFontSizeAndMotion() {
        val mine = TitleStyle(text = "مرحبا", fontKey = "gf:Cairo", sizeFraction = 0.12f, animIn = TitleAnim.DROP, align = TitleAlign.RIGHT)
        for ((_, look) in TitleStyle.LOOKS) {
            val s = mine.withLook(look)
            assertEquals(listOf("مرحبا", "gf:Cairo", 0.12f, TitleAnim.DROP, TitleAlign.RIGHT), listOf(s.text, s.fontKey, s.sizeFraction, s.animIn, s.align))
            assertEquals(look.color, s.color)
            assertEquals(look.boxColor, s.boxColor)
        }
        assertEquals("ABC", TitleStyle(text = "abc", uppercase = true).shownText)
        val fresh = TitleStyle(text = "", hint = "Title")
        assertTrue(fresh.isHint)
        assertEquals("Title", fresh.shownText)
        assertEquals("abc", fresh.copy(text = "abc").shownText)
    }

    @Test fun penAndLetterWriteOnNeverStackButKeepTheLastChoice() {
        val both = TextFx(reveal = TextReveal.WRITE, kinetic = KineticFx(KineticKind.WRITE))
        assertEquals(TextReveal.NONE, both.withoutWriteClash(keepKinetic = true).reveal)
        assertEquals(KineticKind.NONE, both.withoutWriteClash(keepKinetic = false).kinetic.kind)
    }

    @Test fun newAnimationsStartAwayAndLand() {
        assertTrue(TitleAnimation.shape(TitleAnim.DROP, 0f).dy < 0f)
        assertTrue(TitleAnimation.shape(TitleAnim.SPIN, 0f).rotation != 0f)
        assertTrue(TitleAnimation.shape(TitleAnim.STRETCH, 0f).scaleX < 0.5f)
        assertTrue(TitleAnimation.shape(TitleAnim.SLIDE_RIGHT, 0.2f).dx < 0f)
    }

    @Test fun animationStrengthScalesTheTravel() {
        val base = TitleStyle(animIn = TitleAnim.SLIDE_UP, animDurationUs = 400_000)
        val normal = TitleAnimation.frame(base, 100_000, 3_000_000)
        val strong = TitleAnimation.frame(base.copy(animStrength = 2f), 100_000, 3_000_000)
        val none = TitleAnimation.frame(base.copy(animStrength = 0f), 100_000, 3_000_000)
        assertEquals(normal.dy * 2f, strong.dy, 1e-5f)
        assertEquals(0f, none.dy)
    }
}
