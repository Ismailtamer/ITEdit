package dev.itedit.core.subtitle

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CueToolsTest {
    private fun cue(s: Double, e: Double, t: String = "Hi") = SubtitleCue((s * 1e6).toLong(), (e * 1e6).toLong(), t)

    @Test fun shiftClipsAtZeroAndDropsEmpty() {
        val out = CueTools.shift(listOf(cue(0.5, 1.0), cue(2.0, 3.0)), -800_000)
        assertEquals(listOf(0L to 200_000L, 1_200_000L to 2_200_000L), out.map { it.startUs to it.endUs })
        assertEquals(1, CueTools.shift(listOf(cue(0.0, 0.5), cue(2.0, 3.0)), -600_000).size)
    }

    @Test fun resyncFixesOffsetAndDrift() {
        // Made at 4% too slow and 1 s late.
        val src = listOf(cue(1.0, 2.0), cue(11.4, 12.4), cue(21.8, 22.8))
        val out = CueTools.resync(src, 0, 20_000_000)
        assertEquals(listOf(0L, 10_000_000L, 20_000_000L), out.map { it.startUs })
        assertEquals(961_538.0, out[0].endUs.toDouble(), 1.0)
    }

    @Test fun fpsConversion() {
        val out = CueTools.convertFps(listOf(cue(25.0, 26.0)), 23.976, 25.0)
        assertEquals(23_976_000L, out[0].startUs)
    }

    @Test fun findReplaceIgnoresCaseAndTashkeel() {
        val cues = listOf(cue(0.0, 1.0, "Hello hello"), cue(1.0, 2.0, "كَتَبَ الكتاب"), cue(2.0, 3.0, "Café"))
        val (out, n) = CueTools.replaceAll(cues, "hello", "Hi")
        assertEquals("Hi Hi", out[0].text)
        assertEquals(2, n)
        val (ar, k) = CueTools.replaceAll(cues, "كتب", "X")
        assertEquals("X الكتاب", ar[1].text)
        assertEquals(1, k)
        assertEquals("Cafe!", CueTools.replaceAll(cues, "cafe", "Cafe!").first[2].text)
        assertEquals(0, CueTools.replaceAll(cues, "cafe", "x", ignoreMarks = false).second)
    }

    @Test fun qaFindsEveryKind() {
        val cues = listOf(
            cue(0.0, 0.5, "short"),
            cue(0.45, 2.0, "This line has far too many characters for its time"),
            cue(2.05, 10.0, "long"),
            cue(10.0, 11.0, " "),
        )
        val kinds = CueTools.qa(cues).map { it.index to it.kind }.toSet()
        assertTrue((0 to CueTools.IssueKind.SHORT) in kinds)
        assertTrue((0 to CueTools.IssueKind.OVERLAP) in kinds)
        assertTrue((1 to CueTools.IssueKind.FAST) in kinds)
        assertTrue((1 to CueTools.IssueKind.GAP) in kinds)
        assertTrue((2 to CueTools.IssueKind.LONG) in kinds)
        assertTrue((3 to CueTools.IssueKind.EMPTY) in kinds)
        assertEquals(cues[2].startUs, CueTools.closeGaps(cues)[1].endUs)
    }

    @Test fun wrapBalancesAndKeepsWords() {
        val w = CueTools.wrap("The quick brown fox jumps over the lazy dog near the river bank", maxCpl = 42)
        val lines = w.lines()
        assertEquals(2, lines.size)
        assertTrue(lines.all { it.length <= 42 })
        assertEquals("Short line", CueTools.wrap("Short\nline"))
        assertEquals(2, CueTools.wrap("这是一个很长的中文字幕需要换行显示才能看清楚的句子", maxCpl = 14).lines().size)
        assertEquals("a\nb", CueTools.merge(cue(0.0, 1.0, "a"), cue(1.0, 2.0, "b")).text)
    }
}
