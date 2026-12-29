package dev.itedit.core.project

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrendsTest {
    private fun item(id: String, lang: String) = """{"id":"$id","name":"N $id","lang":"$lang"}"""

    @Test fun parsesFencedReplyAndCleansValues() {
        val reply = "```json\n[{\"id\":\"Neon Pop!\",\"name\":\" Neon \",\"lang\":\"AR\",\"wordsOnScreen\":99,\"sizeFraction\":5}]\n```"
        val s = Trends.parse(reply).single()
        assertEquals("neon-pop", s.id); assertEquals("ar", s.lang); assertEquals(5, s.wordsOnScreen); assertEquals(0.14f, s.sizeFraction)
    }

    @Test fun parsesManifestObjectAndForcesSource() {
        val s = Trends.parse("""{"styles":[${item("a", "en")}]}""", "GitHub x/y").single()
        assertEquals("GitHub x/y", s.source)
    }

    @Test fun replyCannotClaimToBeLive() {
        val s = Trends.parse("""[{"id":"a","name":"A","live":true}]""").single()
        assertEquals(false, s.live); assertEquals(true, Trends.markLive(listOf(s)).single().live)
    }

    @Test fun arabicGroupIsAlwaysArabicAndUnknownGroupIsTrend() {
        val l = Trends.parse("""[{"id":"a","name":"A","group":"ARABIC","lang":"en"},{"id":"b","name":"B","group":"x"}]""")
        assertEquals("ar", l[0].lang); assertEquals("arabic", l[0].group); assertEquals("trend", l[1].group)
    }

    @Test fun depthAndKineticApplyButLetterMotionIsDroppedForArabic() {
        val depth = Depth3D.PRESETS.first().first; val letters = KineticFx.PRESETS.first { it.second.unit == KineticUnit.LETTER }.first
        val en = Trends.parse("""[{"id":"e","name":"E","lang":"en","depth":"$depth","kinetic":"$letters"}]""").single()
        assertTrue(Trends.apply(SubtitleStyle(), en).fx!!.kinetic.isOn)
        val ar = en.copy(lang = "ar")
        val out = Trends.apply(SubtitleStyle(), ar).fx
        assertTrue(out!!.depth.isOn); assertEquals(false, out.kinetic.isOn)
    }

    @Test fun badReplyGivesNothing() { assertTrue(Trends.parse("sorry, I can't").isEmpty()) }

    @Test fun balanceKeepsArabicAtHalf() {
        val list = Trends.parse("[" + (1..3).joinToString(",") { item("a$it", "ar") } + "," + (1..8).joinToString(",") { item("e$it", "en") } + "]")
        val b = Trends.balance(list)
        assertEquals(3, b.count { it.lang == "ar" }); assertEquals(3, b.count { it.lang != "ar" })
    }

    @Test fun applyKeepsFontAndMapsUnknownNamesToNone() {
        val t = Trends.parse("""[{"id":"x","name":"X","wordFx":"karaoke","sparkle":"bogus","color":"#FF0000","boxColor":"zz","box":"#00FF00"}]""").single()
        val out = Trends.apply(SubtitleStyle(fontKey = "font1", positionY = 0.5f), t)
        assertEquals("font1", out.fontKey); assertEquals(0.5f, out.positionY)
        assertEquals(WordFx.KARAOKE, out.wordFx); assertEquals(0xFFFF0000.toInt(), out.color); assertEquals(0xFF00FF00.toInt(), out.boxColor)
        assertNull(out.fx); assertEquals("trend:x", out.presetId); assertTrue(Trends.apply(SubtitleStyle(), t.copy(bold = true)).bold)
    }

    @Test fun balanceKeepsBundledExplainerLooks() {
        val fixed = Trends.parse("""[{"id":"x","name":"X","source":"x"}]""", Trends.EXPLAINER_SOURCE).single()
        val list = Trends.parse("[" + item("a1", "ar") + "," + (1..5).joinToString(",") { item("e$it", "en") } + "]")
        assertTrue(fixed in Trends.balance(list + fixed))
        assertEquals("AI", Trends.parse("""[{"id":"y","name":"Y","source":"${Trends.EXPLAINER_SOURCE}"}]""").single().source)
    }
}
