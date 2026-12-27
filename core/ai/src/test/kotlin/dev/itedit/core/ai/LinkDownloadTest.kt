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

class YtDlpFormatsTest {
    private fun f(id: String, ext: String, v: String, a: String, h: Int = 0, abr: Double = 0.0) = FormatInfo(id, ext, v, a, h, abr)

    @Test fun mergesHdVideoWithBestAudioWhenOnlyLowQualityIsProgressive() {
        val formats = listOf(
            f("18", "mp4", "avc1.42", "mp4a", 360), f("137", "mp4", "avc1.64", "none", 1080), f("248", "webm", "vp9", "none", 1080),
            f("140", "m4a", "none", "mp4a", 0, 128.0), f("251", "webm", "none", "opus", 0, 160.0), f("401", "mp4", "av01", "none", 2160),
        )
        assertEquals(YtDlpPlan.Merge("137", "140", "mp4"), YtDlpFormats.plan(formats, LinkMode.VIDEO))
    }

    @Test fun usesSingleProgressiveFileWhenItIsAsGoodAsAnyVideoOnly() {
        val formats = listOf(f("hd", "mp4", "avc1", "mp4a", 1080), f("v", "mp4", "avc1", "none", 1080), f("a", "m4a", "none", "mp4a", 0, 128.0))
        assertEquals(YtDlpPlan.Single("hd"), YtDlpFormats.plan(formats, LinkMode.VIDEO))
    }

    @Test fun unknownCodecsCountAsOneFile() {
        assertEquals(YtDlpPlan.Single("0"), YtDlpFormats.plan(listOf(f("0", "mp4", "", "", 720)), LinkMode.VIDEO))
    }

    @Test fun audioModePrefersM4a() {
        val formats = listOf(f("251", "webm", "none", "opus", 0, 160.0), f("140", "m4a", "none", "mp4a", 0, 128.0), f("18", "mp4", "avc1", "mp4a", 360))
        assertEquals(YtDlpPlan.Single("140"), YtDlpFormats.plan(formats, LinkMode.AUDIO))
    }

    @Test fun nonMp4PairGoesToMkvAndNothingUsableGivesNull() {
        val formats = listOf(f("248", "webm", "vp9", "none", 1080), f("251", "webm", "none", "opus", 0, 160.0))
        assertEquals(YtDlpPlan.Merge("248", "251", "mkv"), YtDlpFormats.plan(formats, LinkMode.VIDEO))
        assertEquals(null, YtDlpFormats.plan(emptyList(), LinkMode.VIDEO))
    }

    @Test fun parsesDumpedJsonAndSkipsManifestsAndStoryboards() {
        val page = YtDlpFormats.parse("""warning line
{"title":"Clip","formats":[{"format_id":"sb0","ext":"mhtml","vcodec":"none","acodec":"none"},{"format_id":"hls","ext":"mp4","protocol":"m3u8_native","vcodec":"avc1","acodec":"mp4a"},{"format_id":"22","ext":"mp4","vcodec":"avc1.64","acodec":"mp4a.40","height":720,"abr":null}]}""")
        assertEquals("Clip", page.title)
        assertEquals(listOf("hls", "22"), page.formats.map { it.id })
        assertEquals(listOf(true, false), page.formats.map { it.manifest })
        // A plain file wins over the manifest; the manifest is used when it is all there is.
        assertEquals(YtDlpPlan.Single("22"), YtDlpFormats.plan(page.formats, LinkMode.VIDEO))
        assertEquals(YtDlpPlan.Single("hls"), YtDlpFormats.plan(page.formats.filter { it.manifest }, LinkMode.VIDEO))
        assertFailsWith<IllegalStateException> { YtDlpFormats.parse("nope") }
    }
}
