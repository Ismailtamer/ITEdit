package dev.itedit.core.subtitle

import kotlin.test.Test
import kotlin.test.assertEquals

class CueLayoutTest {
    @Test fun reflowSplitsInTimeAndLines() {
        val out = CueLayout.reflow(listOf(SubtitleCue(0, 6_000_000, "one two three four five six")), 2, 2)
        assertEquals(2, out.size)
        assertEquals("one two\nthree four", out[0].text)
        assertEquals("five six", out[1].text)
        assertEquals(out[0].endUs, out[1].startUs)
        assertEquals(6_000_000, out[1].endUs)
    }

    @Test fun reflowSingleLinePages() {
        val out = CueLayout.reflow(listOf(SubtitleCue(0, 4_000_000, "a b c d")), 2, 1)
        assertEquals(listOf("a b", "c d"), out.map { it.text })
    }

    @Test fun autoKeepsCue() {
        val out = CueLayout.reflow(listOf(SubtitleCue(0, 1_000_000, "short text")), 0, 2)
        assertEquals(1, out.size)
    }

    @Test fun scriptReplacesMishearingKeepingTime() {
        val heard = listOf(
            SubtitleCue(0, 2_000_000, "hello every won", "A"),
            SubtitleCue(2_000_000, 4_000_000, "welcome to the show"),
        )
        val out = CueLayout.alignScript(heard, "Hello, everyone. Welcome to the show!")
        assertEquals(listOf("Hello, everyone.", "Welcome to the show!"), out.map { it.text })
        assertEquals(0, out[0].startUs)
        assertEquals(2_000_000, out[1].startUs)
        assertEquals(4_000_000, out[1].endUs)
        assertEquals("A", out[0].speaker)
    }

    @Test fun scriptWithNoMatchLeavesCues() {
        val heard = listOf(SubtitleCue(0, 1_000_000, "abc def"))
        assertEquals(heard, CueLayout.alignScript(heard, "zzz yyy"))
    }
}
