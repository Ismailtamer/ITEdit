package dev.itedit.core.project

import dev.itedit.core.project.Matching.Mood
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MatchingTest {
    @Test fun scriptWordsPickTheMood() {
        val top = Matching.moods("We were alone, in tears. A sad goodbye to a lost memory.").first()
        assertEquals(Mood.SAD, top.mood)
    }

    @Test fun emptyScriptHasNoMood() = assertTrue(Matching.moods("").isEmpty())

    @Test fun fastCuttingAddsEnergy() {
        val scenes = List(30) { SceneChanges.Scene(it * 2_000_000L, (it + 1) * 2_000_000L, SceneChanges.Move.STATIC, 0f, 0.5f) }
        val changes = (1 until 30).map { SceneChanges.Change(it * 2_000_000L, SceneChanges.Kind.CUT, 0.8f) }
        assertEquals(Mood.ENERGETIC, Matching.moods("", Matching.Footage(scenes, changes)).first().mood)
    }

    @Test fun keywordsDropFillerAndKeepOrder() {
        assertEquals(listOf("mountain", "sunrise"), Matching.keywords("And then the mountain at sunrise is it").take(2))
    }

    @Test fun brollSlotsSitInsideTheLineAndSnapToACut() {
        val seg = listOf(Transcripts.Segment(0, 10_000, "Walking through the forest after rain", emptyList()))
        val plain = Matching.brollSlots(seg).single()
        assertEquals(3_500_000L, plain.startUs)
        val snapped = Matching.brollSlots(seg, listOf(SceneChanges.Change(3_700_000, SceneChanges.Kind.CUT, 1f))).single()
        assertEquals(3_700_000L, snapped.startUs)
    }

    @Test fun evenSegmentsSplitSentences() {
        assertEquals(2, Matching.evenSegments("One thing. Another thing.", 10_000_000).size)
    }
}
