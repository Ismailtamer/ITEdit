package dev.itedit.core.project

import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.ClipProps
import dev.itedit.core.timeline.Timeline
import dev.itedit.core.timeline.Track
import dev.itedit.core.timeline.TrackKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BrandingTest {
    private fun ids(): () -> String { var n = 0; return { "id${n++}" } }

    @Test fun creditGoesFirstOrLastOnMainTrack() {
        val doc = ProjectDocument(
            id = "d", name = "p", createdAtMs = 0, modifiedAtMs = 0,
            timeline = Timeline(listOf(Track("v1", TrackKind.VIDEO, listOf(Clip("c", "m", 0, 0, 2_000_000))))),
            media = listOf(MediaRef("m", MediaKind.VIDEO, "v", "content://v", durationUs = 2_000_000)),
        )
        val credit = MediaRef("cr", MediaKind.VIDEO, "credit", "file:///c.mp4", durationUs = 1_000_000)
        val (intro, introId) = Branding.addCredit(doc, credit, intro = true, newId = ids())!!
        val clips = intro.timeline.tracks.first { it.id == "v1" }.clips.sortedBy { it.startUs }
        assertEquals(introId, clips.first().id)
        assertEquals(0L, clips.first().startUs)
        assertEquals(1_000_000L, clips.last().startUs)
        val (outro, outroId) = Branding.addCredit(doc, credit, intro = false, newId = ids())!!
        assertEquals(2_000_000L, outro.timeline.tracks.first().clips.first { it.id == outroId }.startUs)
        assertNull(Branding.addCredit(doc, credit.copy(durationUs = 0), true, ids()))
    }

    @Test fun parsesHexAndRgb() {
        assertEquals(0xFFFF8800.toInt(), Branding.parseColor("#FF8800"))
        assertEquals(0xFFFF8800.toInt(), Branding.parseColor(" ff8800 "))
        assertEquals(0xFFFF8800.toInt(), Branding.parseColor("#F80"))
        assertEquals(0x80FF8800.toInt(), Branding.parseColor("#80FF8800"))
        assertEquals(0xFF0A141E.toInt(), Branding.parseColor("10, 20, 30"))
        assertNull(Branding.parseColor("#GG0000"))
        assertNull(Branding.parseColor("#12345"))
        assertNull(Branding.parseColor("300, 0, 0"))
        assertEquals("#FF8800", Branding.hex(0xFFFF8800.toInt()))
        assertEquals("#80FF8800", Branding.hex(0x80FF8800.toInt()))
        assertEquals("255, 136, 0", Branding.rgb(0xFFFF8800.toInt()))
    }

    @Test fun cornerSpotsKeepTheMarginFromTheEdges() {
        // 16:9 frame, square logo 0.1 frame heights tall, margin 0.05.
        val style = Branding.defaultStyle("k", 1f).copy(logoMargin = 0.05f, logoSpot = LogoSpot.BOTTOM_RIGHT)
        val a = 16f / 9f
        val (x, y) = Branding.position(style, a)!!
        // Right edge of the logo in frame heights: center + half width = a - margin.
        val cx = (x + 1) / 2 * a
        val cy = (y + 1) / 2
        assertEquals(a - 0.05f, cx + 0.05f, 1e-4f)
        assertEquals(1f - 0.05f, cy + 0.05f, 1e-4f)
        assertEquals(0f to 0f, Branding.position(style.copy(logoSpot = LogoSpot.CENTER), a))
        val (tlx, tly) = Branding.position(style.copy(logoSpot = LogoSpot.TOP_LEFT), a)!!
        assertEquals(-x, tlx, 1e-4f)
        assertEquals(-y, tly, 1e-4f)
        assertNull(Branding.position(style.copy(logoSpot = null), a))
    }

    @Test fun plateWidensTheLogoAndScaleIsCounted() {
        val style = Branding.defaultStyle("k", 2f).copy(sizeFraction = 0.1f)
        assertEquals(0.2f to 0.1f, Branding.size(style))
        val plated = style.copy(boxColor = 0xFF000000.toInt(), boxPadX = 0.5f, boxPadY = 0.25f)
        val (w, h) = Branding.size(plated, scale = 2f)
        assertEquals(0.6f, w, 1e-5f)
        assertEquals(0.3f, h, 1e-5f)
    }

    @Test fun movesWithNewSizeOnlyWhileStillAtTheSpot() {
        val style = Branding.defaultStyle("k", 1f)
        val placed = Branding.placed(ClipProps(), style, 1f)
        assertTrue(Branding.isAt(placed, style, 1f))
        assertFalse(Branding.isAt(ClipProps(), style, 1f))
    }

    @Test fun paletteFindsMainColorsAndSkipsTransparent() {
        val red = 0xFFE01010.toInt()
        val blue = 0xFF1030E0.toInt()
        val pixels = IntArray(1000) { i -> when { i < 600 -> red; i < 900 -> blue; i < 902 -> 0xFF00FF00.toInt(); else -> 0x00FFFFFF } }
        // Slightly different red shades merge into one color.
        pixels[0] = 0xFFE21212.toInt()
        val p = Branding.palette(pixels)
        assertEquals(2, p.size)
        assertEquals(0xE0, (p[0] shr 16) and 0xFF)
        assertEquals(blue, p[1])
    }

    @Test fun addLogoOverWholeVideoAtItsSpot() {
        val video = Track("v1", TrackKind.VIDEO, listOf(Clip("c", "m", 0, 0, 5_000_000)))
        val doc = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline(listOf(video)))
        val logo = BrandLogo("k", "Logo", Branding.defaultStyle("k", 1f))
        val (d, id) = Branding.addLogo(doc, logo, 1_000_000, 16f / 9f, wholeVideo = true, newId = ids())
        val (_, clip) = d.timeline.findClip(id)
        assertEquals(0L, clip.startUs)
        assertEquals(5_000_000L, clip.durationUs)
        assertTrue(clip.props.x.value > 0.8f && clip.props.y.value > 0.8f)
        val layer = assertNotNull(Titles.layers(d).single())
        assertEquals("k", layer.style.logo)
        val kit = BrandKit(listOf(logo), listOf(0xFFFF0000.toInt()))
        assertEquals(kit, Branding.decode(Branding.encode(kit)))
    }

    @Test fun restyleKeepsALogoAtItsSpotButNotWhenDragged() {
        val doc = ProjectDocument(id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0, timeline = Timeline.empty())
        val logo = BrandLogo("k", "Logo", Branding.defaultStyle("k", 1f))
        val (d, id) = Branding.addLogo(doc, logo, 0, 1f, wholeVideo = false, newId = ids())
        val bigger = logo.style.copy(sizeFraction = 0.3f)
        val d2 = Branding.restyle(d, id, bigger, 1f, ids())
        assertTrue(Branding.isAt(d2.timeline.findClip(id).second.props, bigger, 1f))
        // Dragged away: a new size leaves it where it is.
        val dragged = d2.copy(timeline = d2.timeline.copy(tracks = d2.timeline.tracks.map { t ->
            t.copy(clips = t.clips.map { if (it.id == id) it.copy(props = ClipProps()) else it })
        }))
        val d3 = Branding.restyle(dragged, id, bigger.copy(sizeFraction = 0.2f), 1f, ids())
        assertEquals(ClipProps(), d3.timeline.findClip(id).second.props)
        // Picking a spot moves it again.
        val d4 = Branding.restyle(d3, id, bigger.copy(logoSpot = LogoSpot.TOP_LEFT), 1f, ids())
        assertTrue(d4.timeline.findClip(id).second.props.x.value < 0f)
    }

    @Test fun cornerTourLoopsBackToTheStart() {
        val style = Branding.defaultStyle("k", 1f).copy(logoSpot = LogoSpot.BOTTOM_RIGHT, logoMotion = LogoMotion.CORNERS)
        val p = Branding.placed(ClipProps(), style, 1.78f, 0, 12_000_000)
        assertTrue(p.x.isAnimated && p.y.isAnimated)
        assertEquals(p.x.keys.first().value, p.x.keys.last().value)
        assertEquals(12_000_000, p.x.keys.last().sourceUs)
        assertTrue(p.x.keys.map { it.value }.distinct().size >= 2)
    }

    @Test fun driftStaysNearItsSpot() {
        val style = Branding.defaultStyle("k", 1f).copy(logoMotion = LogoMotion.DRIFT)
        val p = Branding.placed(ClipProps(), style, 1.78f, 0, 3_000_000)
        assertEquals(p.x.keys.first().value, p.x.keys.last().value)
        assertTrue(p.x.keys.all { kotlin.math.abs(it.value - p.x.value) <= 0.13f })
    }

    @Test fun noMotionStaysFixed() {
        val p = Branding.placed(ClipProps(), Branding.defaultStyle("k", 1f), 1.78f, 0, 5_000_000)
        assertFalse(p.x.isAnimated)
    }

    @Test fun framesAndLinesSurviveTheKitFileAndBecomeTitleLayers() {
        val kit = BrandKit(
            colors = listOf(0xFFD4AF37.toInt()),
            frames = listOf(
                BrandFrame("a", "Gold", FrameKind.DOUBLE, 0xFFD4AF37.toInt(), 0.01f, 0.05f),
                BrandFrame("b", "Rule", FrameKind.LINE, 0xFFFFFFFF.toInt(), 0.006f, 0.5f, 0.4f),
            ),
        )
        val back = Branding.decode(Branding.encode(kit))
        assertEquals(kit.frames, back.frames)
        assertEquals(listOf(TitleShape.FRAME, TitleShape.FRAME), Branding.frameStyle(kit.frames[0]).blocks.map { it.shape })
        val inner = Branding.frameStyle(kit.frames[0]).blocks[1]
        assertTrue(inner.extent > 0.05f && inner.sizeFraction < 0.01f)
        val line = Branding.frameStyle(kit.frames[1]).blocks.single()
        assertEquals(TitleShape.LINE, line.shape)
        assertEquals(0.4f, line.offsetY)

        val doc = ProjectDocument(
            id = "p", name = "P", createdAtMs = 0, modifiedAtMs = 0,
            timeline = Timeline(listOf(Track("v1", TrackKind.VIDEO, listOf(Clip("c", "m", 0, 0, 4_000_000))))),
        )
        val (next, id) = Branding.addFrame(doc, kit.frames[1], 0, wholeVideo = true, newId = ids())
        val clip = next.timeline.tracks.flatMap { it.clips }.first { it.id == id }
        assertEquals(4_000_000L, clip.durationUs)
    }

    @Test fun oldKitFilesWithoutFramesStillLoad() {
        assertTrue(Branding.decode("""{"colors":[1]}""").frames.isEmpty())
    }
}
