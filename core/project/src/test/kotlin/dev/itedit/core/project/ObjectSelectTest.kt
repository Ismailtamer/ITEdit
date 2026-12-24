package dev.itedit.core.project

import dev.itedit.core.timeline.Cutout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ObjectSelectTest {
    private val side = 64
    private val red = 0xCC3322
    private val blue = 0x2244AA

    /** A red square on blue, with a second red square far away that must not be picked. */
    private fun scene(x0: Int, y0: Int, size: Int = 20): IntArray = IntArray(side * side) { i ->
        val x = i % side
        val y = i / side
        when {
            x in x0 until x0 + size && y in y0 until y0 + size -> red
            x in 2..8 && y in 50..58 -> red
            else -> blue
        }
    }

    private fun FloatArray.at(x: Int, y: Int) = this[y * side + x]

    @Test fun boxPicksTheObjectInsideIt() {
        val p = ObjectSelect.pick(scene(20, 20), side, ObjectSelect.Prompt.Box(0.25f, 0.25f, 0.7f, 0.7f))
        assertTrue(p.at(30, 30) > 0.9f)
        assertTrue(p.at(10, 10) < 0.1f)
        assertTrue(p.at(5, 54) < 0.1f, "the other red square is outside the box")
    }

    @Test fun tapGrowsToTheWholeObjectOnly() {
        val p = ObjectSelect.pick(scene(20, 20), side, ObjectSelect.Prompt.Tap(30f / side, 30f / side))
        assertTrue(p.at(22, 22) > 0.8f && p.at(37, 37) > 0.8f)
        assertTrue(p.at(60, 5) < 0.1f)
        assertTrue(p.at(5, 54) < 0.1f, "not connected to the tap")
    }

    @Test fun lassoPicksWhatIsInsideTheLine() {
        val loop = listOf(0.25f to 0.25f, 0.7f to 0.2f, 0.75f to 0.7f, 0.2f to 0.75f)
        val p = ObjectSelect.pick(scene(20, 20), side, ObjectSelect.Prompt.Lasso(loop))
        assertTrue(p.at(30, 30) > 0.9f)
        assertTrue(p.at(10, 10) < 0.1f)
        assertTrue(p.at(5, 54) < 0.1f)
        assertTrue(ObjectSelect.pick(scene(20, 20), side, ObjectSelect.Prompt.Lasso(listOf(0.1f to 0.1f))).all { it == 0f })
    }

    @Test fun sensitivityGrabsMoreOrLess() {
        // A soft-edged blob: a bright core fading to the background.
        val rgb = IntArray(side * side) { i ->
            val d = kotlin.math.hypot((i % side - 32).toDouble(), (i / side - 32).toDouble())
            val t = ((d - 8) / 10).coerceIn(0.0, 1.0)
            val r = (0xCC + (0x22 - 0xCC) * t).toInt(); val b = (0x22 + (0xAA - 0x22) * t).toInt()
            (r shl 16) or (0x33 shl 8) or b
        }
        val tap = ObjectSelect.Prompt.Tap(0.5f, 0.5f)
        fun area(s: Float) = ObjectSelect.pick(rgb, side, tap, s).count { it > 0.5f }
        assertTrue(area(1f) >= area(0.5f) && area(0.5f) >= area(0f))
        assertTrue(area(1f) > area(0f))
    }

    @Test fun personShapeRestoresFaceAndSkipsOthers() {
        // A colour pick that lost a "face" at the top, and a person prior that has the whole body plus a stranger.
        val pick = FloatArray(side * side) { i -> val x = i % side; val y = i / side; if (x in 20..39 && y in 20..49 && !(x in 26..33 && y in 20..27)) 1f else 0f }
        val person = FloatArray(side * side) { i -> val x = i % side; val y = i / side; if ((x in 20..39 && y in 20..49) || (x in 50..60 && y in 20..49)) 1f else 0f }
        val out = ObjectSelect.withPeople(pick, person, side, ObjectSelect.Prompt.Box(0.25f, 0.25f, 0.7f, 0.8f))
        assertTrue(out.at(30, 23) > 0.5f, "face restored")
        assertTrue(out.at(55, 30) < 0.1f, "stranger outside the box stays out")
    }

    @Test fun withoutAPersonOnlySmallHolesAreFilled() {
        val ring = FloatArray(side * side) { i -> val x = i % side; val y = i / side
            if (x in 10..50 && y in 10..50 && !(x in 22..38 && y in 22..38)) 1f else 0f }
        val out = ObjectSelect.withPeople(ring, FloatArray(side * side), side, ObjectSelect.Prompt.Box(0.1f, 0.1f, 0.85f, 0.85f))
        assertTrue(out.at(30, 30) < 0.5f, "a big gap is left alone")
        val dot = FloatArray(side * side) { i -> val x = i % side; val y = i / side
            if (x in 10..50 && y in 10..50 && !(x in 29..31 && y in 29..31)) 1f else 0f }
        assertTrue(ObjectSelect.withPeople(dot, FloatArray(side * side), side, ObjectSelect.Prompt.Box(0.1f, 0.1f, 0.85f, 0.85f)).at(30, 30) > 0.5f)
    }

    @Test fun outlineIsTheEdgeOfTheMask() {
        val m = FloatArray(side * side) { if (it % side in 10..19 && it / side in 10..19) 1f else 0f }
        val o = ObjectSelect.outline(m, side)
        assertEquals(36, o.size)
    }

    @Test fun followCarriesTheMaskToTheNextPicture() {
        val first = ObjectSelect.pick(scene(20, 20), side, ObjectSelect.Prompt.Box(0.25f, 0.25f, 0.7f, 0.7f))
        val next = ObjectSelect.follow(scene(24, 23), side, first)
        assertTrue(next.at(40, 36) > 0.8f, "moved edge is now inside")
        assertTrue(next.at(18, 20) < 0.2f, "old edge is now outside")
    }

    @Test fun followReturnsEmptyWhenTheMaskIsEmpty() {
        val empty = ObjectSelect.follow(scene(20, 20), side, FloatArray(side * side))
        assertTrue(empty.all { it == 0f })
    }

    @Test fun statsAreWeightedByTheMask() {
        val img = scene(20, 20)
        val mask = FloatArray(side * side) { if (img[it] == red) 1f else 0f }
        val s = ObjectSelect.weightedStats(img, mask)
        assertEquals(0xCC / 255f, s[0], 0.01f)
        assertEquals(0f, s[3], 0.01f)
    }

    @Test fun colourMatchMovesTheSubjectTowardsTheScene() {
        val c = Cutout("m")
        val (gain, bias) = CutoutMath.matchGainBias(floatArrayOf(0.8f, 0.2f, 0.1f, 0.1f, 0.1f, 0.1f), floatArrayOf(0.2f, 0.3f, 0.6f, 0.1f, 0.1f, 0.1f))
        val on = c.copy(match = 1f, matchGain = gain, matchBias = bias)
        assertEquals(0.2f, CutoutMath.matched(0.8f, 0, on), 0.001f)
        assertEquals(0.6f, CutoutMath.matched(0.1f, 2, on), 0.001f)
        assertEquals(0.8f, CutoutMath.matched(0.8f, 0, c), 0f)
        assertEquals(0.5f, CutoutMath.matched(0.8f, 0, on.copy(match = 0.5f)), 0.001f)
    }

    @Test fun gainStaysInRange() {
        val (gain, _) = CutoutMath.matchGainBias(floatArrayOf(0.5f, 0.5f, 0.5f, 0.001f, 0.5f, 0.1f), floatArrayOf(0.5f, 0.5f, 0.5f, 0.5f, 0.01f, 0.1f))
        assertEquals(1.6f, gain[0]); assertEquals(0.6f, gain[1]); assertEquals(1f, gain[2], 0.001f)
    }

    @Test fun shadowShowsOnlyWhereTheSubjectIsNot() {
        val c = Cutout("m", shadow = 0.5f)
        val under = CutoutMath.withShadow(floatArrayOf(1f, 0f, 0f), 0f, CutoutMath.shadowAlpha(1f, c))
        assertEquals(0.5f, under[3], 0.001f); assertEquals(0f, under[0], 0.001f)
        val solid = CutoutMath.withShadow(floatArrayOf(1f, 0f, 0f), 1f, CutoutMath.shadowAlpha(1f, c))
        assertEquals(1f, solid[3], 0.001f); assertEquals(1f, solid[0], 0.001f)
        assertEquals(0f, CutoutMath.withShadow(floatArrayOf(1f, 1f, 1f), 0f, 0f)[3])
    }
}
