package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WordAnimationTest {
    private val text = "one two. three four five"
    private val words = CaptionWords.align(text, 0, 0, 5_000_000, emptyList()).let { t ->
        t.mapIndexed { i, w -> w.copy(startUs = i * 1_000_000L, endUs = i * 1_000_000L + 800_000) }
    }

    @Test fun groupsBreakAtSizeAndSentence() {
        assertEquals(listOf(0..1, 2..4), WordAnimation.groups(text, words, 3))
        assertEquals(listOf(0..4), WordAnimation.groups(text, words, 0))
        val g = WordAnimation.groups(text, words, 1)
        assertEquals(0, WordAnimation.activeGroup(g, words, 500_000))
        assertEquals(3, WordAnimation.activeGroup(g, words, 3_100_000))
    }

    @Test fun karaokeFillsAcrossTheWord() {
        assertEquals(0f, WordAnimation.frame(WordFx.KARAOKE, words, 1, 900_000, 5_000_000).fill)
        assertEquals(0.5f, WordAnimation.frame(WordFx.KARAOKE, words, 1, 1_400_000, 5_000_000).fill, 0.01f)
        assertEquals(1f, WordAnimation.frame(WordFx.KARAOKE, words, 1, 2_500_000, 5_000_000).fill)
    }

    @Test fun cloudCondensesThenDissolvesWhenNextWordStarts() {
        val before = WordAnimation.frame(WordFx.CLOUD, words, 1, 900_000, 5_000_000)
        assertTrue(!before.visible)
        val solid = WordAnimation.frame(WordFx.CLOUD, words, 1, 1_500_000, 5_000_000)
        assertEquals(1f, solid.alpha)
        assertEquals(0f, solid.blur)
        val going = WordAnimation.frame(WordFx.CLOUD, words, 1, 2_200_000, 5_000_000)
        assertTrue(going.alpha in 0.01f..0.99f && going.blur > 0f && going.dy < 0f && going.scale > 1f)
        assertTrue(!WordAnimation.frame(WordFx.CLOUD, words, 1, 2_700_000, 5_000_000).visible)
        // The last word dissolves before the caption ends.
        assertTrue(!WordAnimation.frame(WordFx.CLOUD, words, 4, 4_999_999, 5_000_000).visible)
    }

    @Test fun kashidaGrowsOnlyOnTheSpokenWord() {
        assertEquals(0, WordAnimation.frame(WordFx.KASHIDA, words, 2, 1_500_000, 5_000_000).kashida)
        assertEquals(4, WordAnimation.frame(WordFx.KASHIDA, words, 2, 2_500_000, 5_000_000).kashida)
    }

    @Test fun presetKeepsFontAndPosition() {
        val cur = SubtitleStyle(fontKey = "f", positionY = 0.3f)
        val out = CaptionPresets.apply(cur, CaptionPresets.ALL.first { it.id == "cloud" })
        assertEquals("f", out.fontKey)
        assertEquals(0.3f, out.positionY)
        assertEquals(WordFx.CLOUD, out.wordFx)
        assertEquals(CaptionPresets.ALL.size, CaptionPresets.ALL.map { it.id }.toSet().size)
    }

    @Test fun speedStrengthAndDirectionAdjustTheEffect() {
        val t = 1_000_000L + 100_000
        val slow = WordAnimation.frame(WordFx.SLIDE_UP, words, 1, t, 5_000_000, speed = 0.5f)
        val fast = WordAnimation.frame(WordFx.SLIDE_UP, words, 1, t, 5_000_000, speed = 2f)
        assertTrue(slow.alpha < fast.alpha, "faster speed gets further in the same time")
        val soft = WordAnimation.frame(WordFx.POP, words, 1, 1_120_000, 5_000_000, strength = 0.5f)
        val hard = WordAnimation.frame(WordFx.POP, words, 1, 1_120_000, 5_000_000, strength = 2f)
        assertTrue(hard.scale > soft.scale && soft.scale > 1f)
        val left = WordAnimation.frame(WordFx.SLIDE_UP, words, 1, t, 5_000_000, direction = WordAnimation.DIR_LEFT)
        assertEquals(0f, left.dy)
        assertTrue(left.dx < 0f)
        val plain = WordAnimation.frame(WordFx.KARAOKE, words, 1, 1_400_000, 5_000_000, direction = WordAnimation.DIR_LEFT)
        assertEquals(0f, plain.dx)
    }
}
