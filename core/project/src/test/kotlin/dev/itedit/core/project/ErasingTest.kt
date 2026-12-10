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
}
