package dev.itedit.core.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MusicLibraryTest {

    @Test
    fun searchAsksForCommercialUseOnly() {
        val u = MusicLibrary.searchUrl(" happy beat & more ", MusicLibrary.Kind.SFX, 2)
        assertTrue("q=happy+beat+%26+more" in u)
        assertTrue("category=sound_effect" in u && "license_type=commercial" in u && "page=2" in u)
    }

    @Test
    fun parsesTracksAndSkipsUnplayable() {
        val body = """
            {"result_count": 2, "results": [
              {"id": "8f3a-11", "title": "Sunny Day", "creator": "Ana", "duration": 154000,
               "url": "https://cdn.example.org/a/sunny.mp3", "filetype": "mp3", "license": "by", "license_version": "4.0",
               "attribution": "\"Sunny Day\" by Ana is licensed under CC BY 4.0.", "foreign_landing_url": "https://x.org/1",
               "tags": [{"name": "happy"}]},
              {"id": "c0", "title": "Click", "creator": null, "duration": null, "url": "https://cdn.example.org/c.wav?x=1",
               "filetype": null, "license": "CC0"},
              {"id": "bad", "title": "No file", "url": null}
            ]}
        """.trimIndent()
        val t = MusicLibrary.parse(body)
        assertEquals(listOf("8f3a-11", "c0"), t.map { it.id })
        assertEquals(154_000L, t[0].durationMs)
        assertEquals("CC BY 4.0", t[0].licenseLabel)
        assertTrue(t[0].needsCredit)
        assertEquals("wav", t[1].fileType)
        assertFalse(t[1].needsCredit)
        assertEquals("c0.wav", MusicLibrary.fileName(t[1]))
        assertEquals(emptyList(), MusicLibrary.parse("""{"detail": "throttled"}"""))
    }
}
