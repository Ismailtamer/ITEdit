package dev.itedit.core.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinkDownloadTest {
    private val noHttp = object : LinkHttp {
        override fun postJson(url: String, body: String, headers: Map<String, String>) = error("no network in this test")
    }

    @Test fun directLinksAreRecognisedByExtension() {
        assertTrue(DirectLinkPlugin.accepts("https://cdn.example.com/a/clip.MP4?x=1"))
        assertFalse(DirectLinkPlugin.accepts("https://www.youtube.com/watch?v=abc"))
        assertFalse(DirectLinkPlugin.accepts("ftp://example.com/a.mp4"))
        val f = DirectLinkPlugin.resolve("https://cdn.example.com/a/my%20clip.mp4", LinkMode.VIDEO, emptyMap(), noHttp).single()
        assertEquals("my clip.mp4", f.fileName)
    }

    @Test fun pickPrefersDirectForFileLinksAndCobaltForPages() {
        assertEquals("direct", LinkPlugins.pick("https://x.com/a.jpg", "cobalt")?.id)
        assertEquals("cobalt", LinkPlugins.pick("https://www.tiktok.com/@a/video/1", null)?.id)
        assertNull(LinkPlugins.pick("not a link", null))
    }

    @Test fun extractsLinkFromSharedText() {
        assertEquals("https://youtu.be/abc?t=3", LinkPlugins.extractLink("Look at this https://youtu.be/abc?t=3. Great!"))
        assertNull(LinkPlugins.extractLink("no link"))
    }

    @Test fun safeNameStripsBadCharsAndAddsExtension() {
        assertEquals("a_b_c.mp4", LinkPlugins.safeName("a/b:c", "mp4"))
        assertEquals("song.mp3", LinkPlugins.safeName("song.mp3", "mp4"))
        assertEquals("download.jpg", LinkPlugins.safeName("", "jpg"))
    }

    @Test fun cobaltTunnelAndPicker() {
        val t = CobaltPlugin.parse("""{"status":"tunnel","url":"https://t.example/x","filename":"clip.mp4"}""").single()
        assertEquals(ResolvedFile("https://t.example/x", "clip.mp4"), t)
        val p = CobaltPlugin.parse("""{"status":"picker","picker":[{"type":"photo","url":"https://a/1"},{"type":"video","url":"https://a/2"}],"audio":"https://a/au","audioFilename":"s.mp3"}""")
        assertEquals(listOf("cobalt-1.jpg", "cobalt-2.mp4", "s.mp3"), p.map { it.fileName })
    }

    @Test fun cobaltErrorsAreInPlainWords() {
        val e = assertFailsWith<IllegalStateException> { CobaltPlugin.parse("""{"status":"error","error":{"code":"error.api.auth.key.missing"}}""") }
        assertTrue(e.message!!.contains("API key"))
        assertFailsWith<IllegalStateException> { CobaltPlugin.parse("<html>") }
    }

    @Test fun cobaltRequestAndSetup() {
        assertTrue(CobaltPlugin.requestBody("https://a/b", LinkMode.AUDIO).contains("\"downloadMode\":\"audio\""))
        assertEquals("Api-Key k", CobaltPlugin.headers(" k ")["Authorization"])
        assertFalse(CobaltPlugin.headers("").containsKey("Authorization"))
        assertEquals("https://h.example/", CobaltPlugin.endpoint("https://h.example//"))
        assertFailsWith<IllegalArgumentException> { CobaltPlugin.endpoint("") }
    }

    @Test fun cobaltResolveUsesInstanceAndKey() {
        var seen = ""
        val http = object : LinkHttp {
            override fun postJson(url: String, body: String, headers: Map<String, String>): String {
                seen = url + "|" + headers["Authorization"]
                return """{"status":"redirect","url":"https://r/x","filename":"v.mp4"}"""
            }
            }
        CobaltPlugin.resolve("https://youtu.be/a", LinkMode.VIDEO, mapOf("instance" to "https://c.example", "key" to "K"), http)
        assertEquals("https://c.example/|Api-Key K", seen)
    }
}

class MediaProvidersTest {
    @Test fun searchUrlEncodesQueryAndFallsBackToHome() {
        val yt = MediaProviders.all.first { it.label == "YouTube" }
        assertEquals("https://m.youtube.com/results?search_query=sea+waves%26sun", yt.searchUrl(" sea waves&sun "))
        assertEquals("https://m.youtube.com/", yt.searchUrl("  "))
        assertTrue(MediaProviders.all.all { it.searchUrl("x").startsWith("https://") })
    }
}
