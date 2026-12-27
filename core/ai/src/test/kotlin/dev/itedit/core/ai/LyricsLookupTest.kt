package dev.itedit.core.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LyricsLookupTest {
    @Test fun parsesFencedReply() {
        val f = LyricsLookup.parse("```json\n{\"found\":true,\"title\":\"جادك الغيث\",\"artist\":\"x\",\"lyrics\":\"سطر 1\\nسطر 2\"}\n```", listOf("site"))!!
        assertEquals("جادك الغيث", f.title)
        assertEquals(listOf("site"), f.sources)
        assertTrue(f.lyrics.lines().size == 2)
    }

    @Test fun notFoundOrEmptyOrGarbageIsNull() {
        assertNull(LyricsLookup.parse("{\"found\":false,\"title\":\"\",\"artist\":\"\",\"lyrics\":\"\"}"))
        assertNull(LyricsLookup.parse("{\"found\":true,\"lyrics\":\"  \"}"))
        assertNull(LyricsLookup.parse("I could not find it"))
    }

    @Test fun requestUsesHintAndHeard() {
        val r = LyricsLookup.request("موشح", "أدور الأيام")
        assertTrue("موشح" in r.prompt && "أدور الأيام" in r.prompt)
    }

    @Test fun parsesListenReply() {
        val l = LyricsLookup.parseListen("{\"heard\":\"أذكر الأيام\",\"printed\":\"في ليالي\",\"guess\":\"\"}")!!
        assertTrue("Lyrics printed on screen: في ليالي" in l.clue() && "Possible" !in l.clue())
        assertNull(LyricsLookup.parseListen("{\"heard\":\"\",\"printed\":\"\",\"guess\":\"\"}"))
    }
}
