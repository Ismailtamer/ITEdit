package dev.itedit.core.project.quran

import dev.itedit.core.project.CaptionBatch
import dev.itedit.core.project.Captions
import dev.itedit.core.project.ProjectDocument
import dev.itedit.core.project.SpokenWord
import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.TrackKind
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QuranTest {
    private val quran = Quran.instance

    @Test fun bundledTextIsTanzilsFileUnchanged() {
        val bytes = Quran::class.java.getResourceAsStream("/quran/quran-uthmani.txt")!!.use { it.readBytes() }
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        // Tanzil quran-uthmani.txt (v1.1, txt-2). A different hash means the verse text was edited: never allowed.
        assertEquals("bf4f57b968d03f4131c070b1e285da9be0e0a108a21c910e872801ca273312c8", sha)
        assertTrue(String(bytes, Charsets.UTF_8).contains("CHANGING IT IS NOT ALLOWED"))
    }

    @Test fun hasEveryVerse() {
        assertEquals(114, quran.surahs.size)
        assertEquals(6236, quran.all().size)
        for (s in quran.surahs) assertEquals(s.verses, quran.all().count { it.first.surah == s.number }, "surah ${s.number}")
        // Compared by letter skeleton so no verse text is typed into the test.
        assertEquals(QuranMatcher.key("الله لا اله الا هو الحي القيوم"), QuranMatcher.key(quran.verse(VerseRef(2, 255))!!).take(QuranMatcher.key("الله لا اله الا هو الحي القيوم").length))
        // The basmala Tanzil prepends to verse 1 is not part of the verse; surah 1 keeps it as verse 1.
        assertEquals("بسم", QuranMatcher.key(quran.verse(VerseRef(1, 1))!!).take(3))
        assertEquals("لم", QuranMatcher.key(quran.verse(VerseRef(2, 1))!!))
        assertEquals("قل اعوذ برب الناس".split(' ').map(QuranMatcher::key), quran.verse(VerseRef(114, 1))!!.split(' ').map(QuranMatcher::key))
        assertEquals(emptyList(), quran.all().filter { (r, t) -> r.ayah == 1 && r.surah > 1 && QuranMatcher.key(t).startsWith("بسم") }.map { it.first })
    }

    @Test fun scriptOnlySplitsNeverChanges() {
        for ((ref, text) in quran.all()) {
            val lines = Quran.lines(text, 6)
            assertEquals(text, lines.joinToString(" "), "$ref")
            assertTrue(lines.all { it.split(' ').size <= 6 }, "$ref")
        }
        assertEquals(2, quran.script(VerseRange(112, 1, 2), 6).lines().size)
    }

    private val noisy = Regex("[\\u064B-\\u065F\\u0670\\u06D6-\\u06ED]")

    @Test fun findsVersesFromNoisyRecognition() {
        val verses = quran.all().filter { it.second.split(' ').size >= 8 }
        val rnd = Random(7)
        val matcher = QuranMatcher(quran)
        var trials = 0; var top1 = 0; var top3 = 0
        repeat(300) {
            val (ref, text) = verses[rnd.nextInt(verses.size)]
            val w = text.split(' ')
            val from = rnd.nextInt(0, w.size - 7)
            val len = minOf(w.size - from, rnd.nextInt(7, 13))
            // A speech engine writes without marks, drops ~12% of words and garbles ~12% of letters-runs.
            val heard = w.subList(from, from + len).filter { rnd.nextInt(100) >= 12 }.map { word ->
                val plain = noisy.replace(word, "")
                if (rnd.nextInt(100) < 12 && plain.length > 3) plain.removeRange(1, 2) else plain
            }.joinToString(" ")
            val found = matcher.find(heard)
            trials++
            if (found.firstOrNull()?.let { it.range.surah == ref.surah && ref.ayah in it.range.from..it.range.to } == true) top1++
            if (found.take(3).any { it.range.surah == ref.surah && ref.ayah in it.range.from..it.range.to }) top3++
        }
        println("QURAN MATCH top1=$top1/$trials top3=$top3/$trials")
        assertTrue(top3 >= trials * 90 / 100, "top3 $top3/$trials")
    }

    @Test fun shortOrUnrelatedSpeechGivesNoCandidates() {
        val m = QuranMatcher(quran)
        assertTrue(m.find("مرحبا").isEmpty())
        assertTrue(m.find("hello everyone welcome back to the channel").isEmpty())
    }

    private fun docWithSpeech(text: String): ProjectDocument {
        val base = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty())
        val words = text.split(' ').mapIndexed { i, w -> SpokenWord(1_000_000L + i * 500_000L, 1_000_000L + i * 500_000L + 400_000L, w) }
        val end = 1_000_000L + words.size * 500_000L + 1_000_000L
        val tl = base.timeline.copy(tracks = base.timeline.tracks.map {
            if (it.kind == TrackKind.VIDEO) it.copy(clips = listOf(Clip("c1", "m1", 0, 0, end))) else it
        })
        return base.copy(timeline = tl, words = mapOf("m1" to words))
    }

    @Test fun versesAreTimedToTheRecitationAndLocked() {
        val range = VerseRange(112, 1, 4)
        val verseText = quran.verses(range).joinToString(" ") { it.second }
        // The engine heard it without marks and with one word wrong.
        val heard = noisy.replace(verseText, "").replace("كفوا", "كفو")
        val doc = docWithSpeech(heard)
        val built = QuranCaptions.build(doc, range, 0, 20_000_000)
        assertTrue(built.bySpeech)
        assertEquals(verseText, built.cues.joinToString(" ") { it.text })
        assertTrue(built.cues.zipWithNext().all { (a, b) -> a.endUs <= b.startUs })
        assertTrue(built.cues.first().startUs >= 900_000)

        var n = 0
        val ids = { "n${n++}" }
        val done = QuranCaptions.add(doc, built, range, "sq", ids)
        val clips = done.timeline.tracks.first { it.id == "sq" }.clips
        assertEquals(built.cues.size, clips.size)
        assertTrue(clips.all { Captions.isQuran(done, it) })
        assertEquals("112:1-4", QuranCaptions.reference(done, clips.first()))
        // Word timings of the verse replace what was heard, so word-synced styles follow the recitation.
        assertTrue(done.words.getValue("m1").map { it.text }.containsAll(verseText.split(' ')))

        // No tool may change the text.
        val c = clips.first()
        assertEquals(done, Captions.setText(done, c.id, "changed", ids))
        assertEquals(done.captions, CaptionBatch.setText(done, c.id, "changed", true, ids).captions)
        assertTrue(Captions.rawCues(done, "sq").isEmpty())
        val (replaced, _) = Captions.replaceCues(done, "sq", listOf(SubtitleCue(0, 1_000_000, "x")), ids)
        assertEquals(clips.size, replaced.timeline.tracks.first { it.id == "sq" }.clips.size - 1)
        assertEquals(done.captions.filterKeys { it in done.quranCaptions }, replaced.captions.filterKeys { it in done.quranCaptions })
        assertEquals(done, CaptionBatch.mergeDown(done, listOf(c.id)))
    }

    @Test fun noSpeechSpreadsTheVerseOverTheWindow() {
        val doc = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty())
        val built = QuranCaptions.build(doc, VerseRange(1, 1, 7), 0, 28_000_000, maxWords = 4)
        assertTrue(!built.bySpeech)
        assertEquals(quran.verses(VerseRange(1, 1, 7)).joinToString(" ") { it.second }, built.cues.joinToString(" ") { it.text })
        assertTrue(built.cues.last().endUs <= 28_000_000)
    }
}
