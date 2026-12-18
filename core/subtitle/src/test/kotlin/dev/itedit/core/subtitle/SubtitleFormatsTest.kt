package dev.itedit.core.subtitle

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SubtitleFormatsTest {
    private val ass = """
        [Script Info]
        Title: Demo

        [V4+ Styles]
        Format: Name, Fontname
        Style: Default,Arial

        [Events]
        Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        Dialogue: 0,0:00:01.50,0:00:03.00,Default,,0,0,0,,{\b1}Hello{\b0}, world\Nsecond line
        Comment: 0,0:00:04.00,0:00:05.00,Default,,0,0,0,,not shown
        Dialogue: 0,0:00:00.20,0:00:01.00,Default,,0,0,0,,First
    """.trimIndent()

    @Test fun assKeepsTextWithCommasAndSortsByStart() {
        val cues = SubtitleFormats.parse("movie.ASS", ass)
        assertEquals(2, cues.size)
        assertEquals(SubtitleCue(200_000, 1_000_000, "First"), cues[0])
        assertEquals(SubtitleCue(1_500_000, 3_000_000, "Hello, world\nsecond line"), cues[1])
    }

    @Test fun ssaWithShortFormatLine() {
        val ssa = "[Events]\nFormat: Marked, Start, End, Style, Text\nDialogue: Marked=0,0:01:00.00,0:01:02.5,Default,Hi\\hthere\n"
        assertEquals(listOf(SubtitleCue(60_000_000, 62_500_000, "Hi there")), SubtitleFormats.parse("a.ssa", ssa))
    }

    @Test fun badAssTimeReportsLine() {
        val e = assertFailsWith<SubtitleParseException> {
            AssCodec.parse("[Events]\nDialogue: 0,zz,0:00:01.00,D,,0,0,0,,x")
        }
        assertEquals(2, e.line)
    }

    @Test fun sbv() {
        val sbv = "0:00:01.000,0:00:02.500\nHello\nthere\n\n0:00:03.000,0:00:04.000\nBye\n"
        assertEquals(
            listOf(SubtitleCue(1_000_000, 2_500_000, "Hello\nthere"), SubtitleCue(3_000_000, 4_000_000, "Bye")),
            SubtitleFormats.parse("yt.sbv", sbv),
        )
    }

    @Test fun unknownExtensionSniffsContent() {
        assertEquals(1, SubtitleFormats.parse("captions.txt", "WEBVTT\n\n00:01.000 --> 00:02.000\nHi\n").size)
        assertEquals(1, SubtitleFormats.parse("captions", "1\n00:00:01,000 --> 00:00:02,000\nHi\n").size)
        assertEquals(1, SubtitleFormats.parse("yt.txt", "0:00:01.000,0:00:02.000\nHi\n").size)
        assertEquals(1, SubtitleFormats.parse("a.txt", "; comment\n[Events]\nDialogue: 0,0:00:01.00,0:00:02.00,D,,0,0,0,,Hi\n").size)
    }

    @Test fun everyExportFormatReadsBackTheSameCues() {
        val cues = listOf(SubtitleCue(200_000, 1_000_000, "First"), SubtitleCue(1_500_000, 3_250_000, "Hello, world\nsecond line"))
        for (ext in listOf("srt", "vtt", "sbv", "ass")) {
            assertEquals(cues, SubtitleFormats.parse("x.$ext", SubtitleFormats.serialize(ext, cues)), ext)
        }
        assertEquals("First\nHello, world\nsecond line", SubtitleFormats.serialize("txt", cues))
    }
}
