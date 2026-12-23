package dev.itedit.core.project

import dev.itedit.core.timeline.Erase
import dev.itedit.core.timeline.EraseArea
import dev.itedit.core.timeline.EraseStroke
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ErasingTest {
    private val w = 160
    private val h = 90

    @Test fun maskCoversAreasAndStrokesWithSoftEdge() {
        val m = Erasing.mask(Erase(areas = listOf(EraseArea(0.25f, 0.25f, 0.5f, 0.5f)), feather = 0.05f), w, h)
        assertEquals(1f, m[45 * w + 80])
        assertEquals(0f, m[2 * w + 2])
        val edge = m[45 * w + 40] // on the left edge
        assertTrue(edge in 0.3f..0.7f, "edge $edge")
        val oval = Erasing.mask(Erase(areas = listOf(EraseArea(0.25f, 0.25f, 0.5f, 0.5f, oval = true))), w, h)
        assertEquals(0f, oval[24 * w + 41]) // box corner is outside the oval
        val stroke = Erasing.mask(Erase(strokes = listOf(EraseStroke(listOf(0.1f, 0.5f, 0.9f, 0.5f), 0.05f))), w, h)
        assertEquals(1f, stroke[45 * w + 80])
        assertEquals(0f, stroke[10 * w + 80])
    }

    @Test fun fillRebuildsAreaFromSurroundings() {
        // Smooth left-to-right gradient with a white "watermark" box burned in.
        val img = IntArray(w * h) { i -> val v = (i % w) * 255 / w; (0xFF shl 24) or (v shl 16) or (v shl 8) or v }
        val area = EraseArea(0.4f, 0.4f, 0.2f, 0.2f)
        for (y in 36..53) for (x in 64..95) img[y * w + x] = -1
        val out = Erasing.fill(img, w, h, Erasing.mask(Erase(listOf(area), feather = 0.001f), w, h))
        val center = out[45 * w + 80] and 0xFF
        assertTrue(center in 115..140, "center $center") // the gradient's value there is 127
        assertEquals(img[0], out[0])
    }

    @Test fun findsALogoThatStaysWhileThePictureMoves() {
        val rnd = Random(1)
        val frames = List(5) {
            IntArray(w * h) { rnd.nextInt(256) }.also { f ->
                // A fixed checker "logo" in the top-right corner.
                for (y in 8..20) for (x in 120..150) f[y * w + x] = if ((x / 2 + y / 2) % 2 == 0) 250 else 10
            }
        }
        val found = Erasing.detectStatic(frames, w, h)
        assertEquals(1, found.size, "$found")
        val a = found.single()
        assertTrue(a.x < 120f / w && a.x + a.w > 150f / w && a.y < 8f / h && a.y + a.h > 20f / h, "$a")
    }

    @Test fun findsATextLineInAStillAndNothingOnAFlatPicture() {
        val img = IntArray(w * h) { 120 }
        assertTrue(Erasing.detectText(img, w, h).isEmpty())
        // "Letters": thin vertical strokes along a line near the bottom.
        for (y in 70..78) for (x in 20..140) if (x % 4 == 0) img[y * w + x] = 255
        val found = Erasing.detectText(img, w, h)
        assertTrue(found.isNotEmpty())
        val a = found.first()
        assertTrue(a.y < 70f / h && a.y + a.h > 78f / h && a.w > 0.5f, "$a")
    }

    // A smooth background with the same sparse, irregular glyph (2 x 2 ink blocks) stamped at each of [at] (top-left corners).
    private fun tiled(at: List<Pair<Int, Int>>, gw: Int, gh: Int, bw: Int = 320, bh: Int = 200): IntArray {
        val rnd = Random(7)
        val ink = BooleanArray(gw * gh)
        for (by in 0 until gh / 2) for (bx in 0 until gw / 2) if (rnd.nextFloat() < 0.15f) for (j in 0..1) for (i in 0..1) ink[(by * 2 + j) * gw + bx * 2 + i] = true
        val img = IntArray(bw * bh) { i -> 150 + (i % bw) * 40 / bw }
        for ((px, py) in at) for (y in 0 until gh) for (x in 0 until gw) if (ink[y * gw + x]) img[(py + y) * bw + px + x] -= 60
        return img
    }

    @Test fun findsTheOtherCopiesOfATiledMark() {
        val spots = listOf(20 to 20, 150 to 30, 40 to 110, 200 to 120, 260 to 20)
        val luma = tiled(spots, 50, 24)
        val found = Erasing.findCopies(luma, 320, 200, EraseArea(20f / 320, 20f / 200, 50f / 320, 24f / 200), listOf(EraseArea(20f / 320, 20f / 200, 50f / 320, 24f / 200)))
        assertEquals(4, found.size, "found $found")
        for ((sx, sy) in spots.drop(1)) assertTrue(found.any { kotlin.math.abs(it.x * 320 - sx) < 6 && kotlin.math.abs(it.y * 200 - sy) < 6 }, "missing $sx,$sy in $found")
    }

    @Test fun tightMaskCoversTheLettersNotTheWholeBox() {
        val luma = tiled(listOf(20 to 20), 50, 24)
        val box = EraseArea(16f / 320, 16f / 200, 58f / 320, 32f / 200)
        val m = Erasing.tightMask(Erase(areas = listOf(box)), luma, 320, 200)
        val painted = m.count { it > 0f }
        assertTrue(painted < 58 * 32 * 0.9f, "painted $painted")
        assertTrue(m.slice(20 * 320 + 20..20 * 320 + 69).any { it == 1f }) // some of the glyph is painted
        assertEquals(0f, m[100 * 320 + 100]) // outside the box
        // Nothing stands out: the whole box is painted.
        val flat = IntArray(320 * 200) { 128 }
        val whole = Erasing.tightMask(Erase(areas = listOf(box)), flat, 320, 200)
        assertEquals(1f, whole[30 * 320 + 40])
    }

    @Test fun consensusPaintsTheSharedGlyphOnEveryCopyEvenWhenTheBackgroundDiffers() {
        val spots = listOf(20 to 20, 150 to 30, 40 to 110, 200 to 120)
        val img = tiled(spots, 50, 24)
        val rnd = Random(3)
        for (i in img.indices) img[i] += rnd.nextInt(-3, 4) // plaster-like noise
        val areas = spots.map { (x, y) -> EraseArea((x - 3) / 320f, (y - 2) / 200f, 50f / 320, 24f / 200) }
        val m = Erasing.tightMask(Erase(areas = areas), img, 320, 200)
        for ((x, y) in spots) {
            val painted = (y until y + 24).sumOf { yy -> (x until x + 50).count { xx -> m[yy * 320 + xx] > 0f } }
            assertTrue(painted in 100..1000, "painted $painted at $x,$y")
        }
    }

    @Test fun findsLongThinLinesAndIgnoresBlobs() {
        val bw = 320; val bh = 200
        val img = IntArray(bw * bh) { 180 }
        for (x in 0 until bw) { val y = 150 - x / 2; if (y in 0 until bh) img[y * bw + x] = 120 } // one diagonal
        for (y in 90..130) for (x in 150..200) img[y * bw + x] = 60 // a dark blob
        val lines = Erasing.detectLines(img, bw, bh)
        assertTrue(lines.isNotEmpty(), "no line found")
        // Every piece lies on the diagonal.
        for (s in lines) for (k in 0 until s.points.size step 2) {
            val x = s.points[k] * bw; val y = s.points[k + 1] * bh
            assertTrue(kotlin.math.abs(y - (150 - x / 2)) < 4f, "off line at $x,$y")
        }
    }

    @Test fun detectsATiledMarkWithoutBeingTold() {
        val spots = listOf(20 to 20, 150 to 30, 40 to 110, 200 to 120, 260 to 20)
        val img = tiled(spots, 50, 24)
        val found = Erasing.detectTiled(img, 320, 200)
        assertTrue(found.size >= 4, "found $found")
    }
}
