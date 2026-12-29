package dev.itedit.core.ai

import dev.itedit.core.project.KineticKind
import dev.itedit.core.project.TextSparkle
import dev.itedit.core.project.TitleAnim
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TitleMotionAiTest {
    @Test fun picksKnownNamesAndIgnoresUnknown() {
        val t = assertNotNull(
            TitleMotionAi.parse(
                """```{"text":"Big Sale","look":"neon","color":"#FFD54F","effect":"Light emerge","motion":"rise words","depth":"made up","enter":"zoom","exit":"nope","size":"huge"}```""",
            ),
        )
        val s = t.style
        assertEquals("Big Sale", s.text)
        assertNotNull(s.glowColor) // Neon look
        assertEquals(0xFFFFD54F.toInt(), s.color)
        assertEquals(TextSparkle.EMERGE, s.fx?.sparkle)
        assertEquals(KineticKind.RISE, s.fx?.kinetic?.kind)
        assertFalse(s.fx!!.depth.isOn)
        assertEquals(TitleAnim.ZOOM, s.animIn)
        assertEquals(TitleAnim.FADE, s.animOut)
        assertEquals(0.16f, s.sizeFraction)
        assertNull(t.font)
    }

    @Test fun arabicKeepsJoinsAndGetsAnArabicFont() {
        val t = assertNotNull(
            TitleMotionAi.parse("""{"text":"مرحبا بكم","look":"Spaced caps","enter":"typewriter","motion":"Drop letters"}"""),
        )
        assertEquals(0f, t.style.letterSpacing)
        assertFalse(t.style.uppercase)
        assertTrue(t.style.animIn != TitleAnim.TYPEWRITER)
        assertEquals(TitleMotionAi.ARABIC_FONT, t.font)
    }

    @Test fun noWordsGivesNull() {
        assertNull(TitleMotionAi.parse("""{"look":"Neon"}"""))
        assertNull(TitleMotionAi.parse("sorry"))
    }

    @Test fun plainReplyHasNoEffects() {
        val t = assertNotNull(TitleMotionAi.parse("""{"text":"Hi","effect":"none","motion":"none"}"""))
        assertNull(t.style.fx)
    }
}
