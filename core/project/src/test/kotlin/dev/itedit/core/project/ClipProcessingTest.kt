package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.EditException
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ClipProcessingTest {

    @Test
    fun reverseChunksRunBackwards() {
        assertEquals(
            listOf(4_000_000L to 5_000_000L, 2_000_000L to 4_000_000L, 0L to 2_000_000L),
            ClipProcessing.reverseChunks(0, 5_000_000),
        )
        assertEquals(listOf(1L to 2L), ClipProcessing.reverseChunks(1, 2))
    }

    @Test
    fun argsUseLgplFiltersAndExactRange() {
        val r = ClipProcessing.reverseChunkArgs("in.mp4", "c0.mp4", 1_500_000, 3_500_000, 8_000_000)
        assertEquals(listOf("-ss", "1.500000", "-to", "3.500000"), r.subList(2, 6))
        assertTrue(r[r.indexOf("-vf") + 1].endsWith(",reverse") && "areverse" in r && "libopenh264" in r)
        assertTrue(ClipProcessing.stabilizeArgs("i", "o", 0, 1, 1).any { "deshake" in it })
        val s = ClipProcessing.smoothArgs("i", "o", 0, 1, speed = 0.25, fps = 30f, bitrateBps = 1)
        assertTrue(s.any { "minterpolate=fps=120" in it })
        assertEquals(240, ClipProcessing.smoothFps(0.1, 60f))
        assertFailsWith<EditException> { ClipProcessing.smoothArgs("i", "o", 0, 1, 1.0, 30f, 1) }
        assertEquals("file '/a/b.mp4'\nfile '/it'\\''s.mp4'", ClipProcessing.concatList(listOf("/a/b.mp4", "/it's.mp4")))
    }

    @Test
    fun applyPointsClipAtNewMediaWithoutGrowing() {
        val doc = ProjectDocument(
            id = "d", name = "p", createdAtMs = 0, modifiedAtMs = 0,
            timeline = Timeline(listOf(Track("v1", TrackKind.VIDEO, listOf(Clip("c", "m", 0, 2_000_000, 6_000_000))))),
            media = listOf(MediaRef("m", MediaKind.VIDEO, "v", "content://v", durationUs = 10_000_000)),
        )
        val rev = MediaRef("r", MediaKind.VIDEO, "Reverse", "file:///r.mp4", durationUs = 4_033_000)
        val next = ClipProcessing.apply(doc, "c", rev)
        val clip = next.timeline.findClip("c").second
        assertEquals(listOf("r", 0L, 4_000_000L), listOf(clip.mediaId, clip.sourceStartUs, clip.sourceEndUs))
        assertEquals(2, next.media.size)
    }

    @Test
    fun audioTreatmentsCopyPictureAndKeepRange() {
        val v = ClipProcessing.audioArgs("in.mp4", "o.mp4", ClipProcess.CLEAN_AUDIO, hasVideo = true)
        assertTrue(listOf("-c:v", "copy").let { c -> v.windowed(2).any { it == c } })
        assertTrue(v[v.indexOf("-af") + 1].contains("afftdn") && "-ss" !in v)
        val a = ClipProcessing.audioArgs("in.m4a", "o.m4a", ClipProcess.ISOLATE_VOICE, hasVideo = false)
        assertTrue("-vn" in a && a[a.indexOf("-af") + 1].contains("agate"))
        assertFailsWith<IllegalArgumentException> { ClipProcessing.audioFilter(ClipProcess.REVERSE) }
        assertTrue(ClipProcessing.audioFilter(ClipProcess.NOISE_CANCEL).let { "anlmdn" in it && "bandreject" in it })
        assertTrue("highpass" in ClipProcessing.audioFilter(ClipProcess.REMOVE_WIND))
        assertTrue("s16le" in ClipProcessing.pcmOutArgs("in.mp4", "a.pcm") && "48000" in ClipProcessing.pcmOutArgs("in.mp4", "a.pcm"))
        val withPicture = ClipProcessing.pcmInArgs("a.pcm", "in.mp4", "o.mp4", hasVideo = true)
        assertTrue("copy" in withPicture && "1:v:0" in withPicture)
        assertTrue("-i" in ClipProcessing.pcmInArgs("a.pcm", "in.m4a", "o.m4a", hasVideo = false) && "1:v:0" !in ClipProcessing.pcmInArgs("a.pcm", "in.m4a", "o.m4a", hasVideo = false))

        val doc = ProjectDocument(
            id = "d", name = "p", createdAtMs = 0, modifiedAtMs = 0,
            timeline = Timeline(listOf(Track("v1", TrackKind.VIDEO, listOf(Clip("c", "m", 0, 2_000_000, 6_000_000))))),
            media = listOf(MediaRef("m", MediaKind.VIDEO, "v", "content://v", durationUs = 10_000_000)),
        )
        val clean = MediaRef("k", MediaKind.VIDEO, "Clean", "file:///k.mp4", durationUs = 10_000_000)
        val clip = ClipProcessing.apply(doc, "c", clean, keepRange = true).timeline.findClip("c").second
        assertEquals(listOf("k", 2_000_000L, 6_000_000L), listOf(clip.mediaId, clip.sourceStartUs, clip.sourceEndUs))
    }

    @Test
    fun voiceEffectsKeepLength() {
        for (fx in ClipProcess.VOICE_EFFECTS) {
            assertTrue(fx.audioOnly)
            val f = ClipProcessing.audioFilter(fx)
            val rate = Regex("asetrate=(\\d+)").find(f)?.groupValues?.get(1)?.toDouble() ?: continue
            val tempo = Regex("atempo=([0-9.]+)").find(f)!!.groupValues[1].toDouble()
            // Speed from the rate change times atempo must be 1, or the clip would change length.
            assertEquals(1.0, rate / 48000 * tempo, 0.001)
        }
    }
}
