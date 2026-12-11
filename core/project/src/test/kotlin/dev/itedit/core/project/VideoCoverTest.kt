package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VideoCoverTest {

    private val video = MediaRef("v", MediaKind.VIDEO, "v.mp4", "content://v")
    private val photo = MediaRef("p", MediaKind.IMAGE, "p.jpg", "content://p")

    private fun doc(vararg tracks: Track) = ProjectDocument(
        id = "d", name = "d", createdAtMs = 0, modifiedAtMs = 0,
        timeline = Timeline(tracks.toList()), media = listOf(video, photo),
    )

    private fun clip(id: String, media: String, start: Long, srcStart: Long, srcEnd: Long) =
        Clip(id = id, mediaId = media, startUs = start, sourceStartUs = srcStart, sourceEndUs = srcEnd)

    @Test
    fun frameIsClampedInsideTheTimeline() {
        assertEquals(0, VideoCover.frameUs(-5, 10_000_000))
        assertEquals(2_000_000, VideoCover.frameUs(2_000_000, 10_000_000))
        assertTrue(VideoCover.frameUs(20_000_000, 10_000_000) < 10_000_000)
        assertEquals(0, VideoCover.frameUs(3, 0))
    }

    @Test
    fun sourceComesFromTheMainTrackAtThatMoment() {
        val main = Track("m", TrackKind.VIDEO, listOf(clip("a", "v", 0, 5_000_000, 9_000_000)))
        val p = VideoCover.sourceAt(doc(main), 1_000_000)!!
        assertEquals("v", p.media.id)
        assertEquals(6_000_000, p.sourceUs)
    }

    @Test
    fun gapFallsBackToOverlayThenNull() {
        val main = Track("m", TrackKind.VIDEO, listOf(clip("a", "v", 0, 0, 1_000_000)))
        val over = Track("o", TrackKind.OVERLAY, listOf(clip("b", "p", 2_000_000, 0, 3_000_000)))
        assertEquals("p", VideoCover.sourceAt(doc(main, over), 2_500_000)!!.media.id)
        assertEquals(0, VideoCover.sourceAt(doc(main, over), 2_500_000)!!.sourceUs)
        assertNull(VideoCover.sourceAt(doc(main, over), 1_500_000))
    }

    @Test
    fun textSitsInsideTheFrame() {
        val bottom = VideoCover.textLayout(1080, 1920, CoverTextPosition.BOTTOM)
        assertEquals(97.2f, bottom.textSizePx, 0.01f)
        val top = bottom.topFor(200)
        assertTrue(top > 0 && top + 200 < 1920)
        val mid = VideoCover.textLayout(1080, 1920, CoverTextPosition.MIDDLE)
        assertEquals(860f, mid.topFor(200))
        assertEquals(153.6f, VideoCover.textLayout(1080, 1920, CoverTextPosition.TOP).topFor(200), 0.01f)
    }

    @Test
    fun coverSurvivesSaveAndLoad() {
        val d = doc().copy(cover = VideoCover(atUs = 1_234, text = "مرحبا", textPosition = CoverTextPosition.TOP))
        assertEquals(d.cover, ProjectCodec.decode(ProjectCodec.encode(d)).cover)
    }

    @Test
    fun ffmpegAttachesCoverWithoutReencoding() {
        val a = FfmpegArgs.attachCover("in.mp4", "c.jpg", "out.mp4", hasVideo = true)
        assertEquals("copy", a[a.indexOf("-c") + 1])
        assertEquals("attached_pic", a[a.indexOf("-disposition:v:1") + 1])
        assertEquals("out.mp4", a.last())
        assertTrue("-disposition:v:0" in FfmpegArgs.attachCover("in.m4a", "c.jpg", "out.m4a", hasVideo = false))
    }
}
