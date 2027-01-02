package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ParticleMathTest {
    private val p = Particles(count = 50)

    @Test fun sameSeedAndTimeGiveSameField() {
        assertEquals(ParticleMath.dots(p, 2_000_000, 0.5625f), ParticleMath.dots(p, 2_000_000, 0.5625f))
        assertNotEquals(ParticleMath.dots(p, 2_000_000, 0.5625f), ParticleMath.dots(p.copy(seed = 8), 2_000_000, 0.5625f))
    }

    @Test fun dotsStayInFrameAndMove() {
        for (kind in ParticleKind.entries) {
            val a = ParticleMath.dots(p.copy(kind = kind), 0, 0.5625f)
            val b = ParticleMath.dots(p.copy(kind = kind), 5_000_000, 0.5625f)
            assertEquals(50, a.size)
            assertTrue((a + b).all { it.x in 0f..1f && it.y in 0f..1f && it.alpha in 0f..1f && it.radius >= 0f }, kind.name)
            assertNotEquals(a.map { it.y }, b.map { it.y }, kind.name)
        }
    }

    @Test fun floatRisesAndFallFalls() {
        val up = ParticleMath.dots(p, 0, 1f).map { it.y } to ParticleMath.dots(p, 1_000_000, 1f).map { it.y }
        val down = ParticleMath.dots(p.copy(kind = ParticleKind.FALL), 0, 1f).map { it.y } to ParticleMath.dots(p.copy(kind = ParticleKind.FALL), 1_000_000, 1f).map { it.y }
        // Small steps only: wrap-around at the edge is the rare exception.
        assertTrue(up.first.zip(up.second).count { (a, b) -> b < a } > 40)
        assertTrue(down.first.zip(down.second).count { (a, b) -> b > a } > 40)
    }

    @Test fun countIsCapped() {
        assertEquals(ParticleMath.MAX_COUNT, ParticleMath.dots(p.copy(count = 5000), 0, 1f).size)
        assertEquals(0, ParticleMath.dots(p.copy(count = 0), 0, 1f).size)
    }
}
