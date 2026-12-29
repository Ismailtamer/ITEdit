package dev.itedit.core.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StockClipsTest {
    private val pexels = """{"videos":[{"id":123,"url":"https://www.pexels.com/video/x-123/","image":"https://i/t.jpg","duration":12,
        "user":{"name":"Ann"},"video_files":[
        {"quality":"sd","file_type":"video/mp4","width":640,"height":360,"link":"https://v/sd.mp4"},
        {"quality":"hd","file_type":"video/mp4","width":1920,"height":1080,"link":"https://v/hd.mp4"},
        {"quality":"uhd","file_type":"video/mp4","width":3840,"height":2160,"link":"https://v/uhd.mp4"},
        {"quality":"hls","file_type":"application/x-mpegURL","width":0,"height":0,"link":"https://v/x.m3u8"}]},
        {"id":9,"video_files":[]}]}"""

    @Test fun pexelsPicksFullHdAndSkipsEmpty() {
        val c = StockClips.parsePexels(pexels).single()
        assertEquals("https://v/hd.mp4", c.fileUrl)
        assertEquals("https://v/sd.mp4", c.previewUrl)
        assertEquals(12_000, c.durationMs)
        assertEquals("Video by Ann on Pexels", c.credit)
        assertEquals("pexels-123.mp4", c.fileName)
    }

    @Test fun pixabayPicksMediumAndFallsBack() {
        val body = """{"hits":[{"id":5,"pageURL":"https://pixabay.com/v/5","duration":8,"user":"Bob","videos":{
            "large":{"url":"","width":0,"height":0,"size":0},
            "medium":{"url":"https://p/m.mp4","width":1920,"height":1080,"size":900,"thumbnail":"https://p/m.jpg"},
            "tiny":{"url":"https://p/t.mp4","width":640,"height":360,"size":100,"thumbnail":"https://p/t.jpg"}}},
            {"id":6,"videos":{"medium":{"url":"","size":0}}}]}"""
        val c = StockClips.parsePixabay(body).single()
        assertEquals("https://p/m.mp4", c.fileUrl)
        assertEquals("https://p/t.mp4", c.previewUrl)
        assertEquals(8_000, c.durationMs)
    }

    @Test fun urlsCarryShapeAndHideNothingElse() {
        val u = StockClips.searchUrl(StockClips.Provider.PEXELS, "sea waves", "K", StockClips.Shape.PORTRAIT)
        assertTrue("query=sea+waves" in u && "orientation=portrait" in u && "K" !in u.substringAfter('?').replace("per_page", ""))
        assertTrue("key=K" in StockClips.searchUrl(StockClips.Provider.PIXABAY, "sea", "K"))
        assertFalse("K" in StockClips.cacheKey(StockClips.Provider.PIXABAY, "sea", StockClips.Shape.ANY, 1))
    }

    @Test fun arabicGoesThroughTranslation() {
        assertTrue(StockClips.needsTranslation("أمواج البحر"))
        assertFalse(StockClips.needsTranslation("sea waves"))
        assertEquals("sea waves sunset", StockClips.cleanTranslation("\"sea waves, sunset.\"\nextra"))
        assertNull(StockClips.cleanTranslation("   "))
    }

    @Test fun shapeFilter() {
        val c = StockClips.Clip("1", StockClips.Provider.PIXABAY, "", "", "", 1080, 1920, 0, "", "")
        assertTrue(StockClips.matches(c, StockClips.Shape.PORTRAIT))
        assertFalse(StockClips.matches(c, StockClips.Shape.LANDSCAPE))
    }
}
