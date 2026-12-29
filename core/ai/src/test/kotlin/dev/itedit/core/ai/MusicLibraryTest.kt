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

    @Test
    fun readsCcLicenceLinks() {
        assertEquals("by-sa" to "4.0", MusicLibrary.licenseFromUrl("https://creativecommons.org/licenses/by-sa/4.0/"))
        assertEquals("cc0" to "", MusicLibrary.licenseFromUrl("http://creativecommons.org/publicdomain/zero/1.0/"))
        assertEquals(null, MusicLibrary.licenseFromUrl("https://example.com/terms"))
    }

    @Test
    fun jamendoDropsNonCommercialAndNoDerivatives() {
        val body = """{"results": [
          {"id":"1","name":"Free","artist_name":"Ana","duration":120,"license_ccurl":"https://creativecommons.org/licenses/by/3.0/","audiodownload":"https://api.jamendo.com/dl/1","shareurl":"https://jamendo.com/track/1"},
          {"id":"2","name":"NC","artist_name":"Bo","duration":90,"license_ccurl":"https://creativecommons.org/licenses/by-nc/3.0/","audiodownload":"https://api.jamendo.com/dl/2"},
          {"id":"3","name":"ND","artist_name":"Cy","duration":90,"license_ccurl":"https://creativecommons.org/licenses/by-nd/3.0/","audiodownload":"https://api.jamendo.com/dl/3"}
        ]}"""
        val t = MusicLibrary.parseJamendo(body)
        assertEquals(listOf("jamendo-1"), t.map { it.id })
        assertEquals(120_000L, t[0].durationMs)
        assertTrue(t[0].needsCredit && "Ana" in t[0].attribution && "CC BY 3.0" in t[0].attribution)
    }

    @Test
    fun freesoundNeedsPreviewAndOpenLicence() {
        val body = """{"results": [
          {"id":7,"name":"Whoosh","username":"zed","license":"http://creativecommons.org/publicdomain/zero/1.0/","duration":1.5,
           "previews":{"preview-hq-mp3":"https://cdn.freesound.org/p/7.mp3"},"url":"https://freesound.org/s/7/"},
          {"id":8,"name":"NC","username":"zed","license":"http://creativecommons.org/licenses/by-nc/4.0/","duration":2,
           "previews":{"preview-hq-mp3":"https://cdn.freesound.org/p/8.mp3"}}
        ]}"""
        val t = MusicLibrary.parseFreesound(body)
        assertEquals(listOf("freesound-7"), t.map { it.id })
        assertEquals(1500L, t[0].durationMs)
        assertFalse(t[0].needsCredit)
    }

    @Test
    fun catalogFromRepoKeepsOnlySafeTracks() {
        val body = """{"name":"Mine","tracks":[
          {"id":"a1","title":"Calm","creator":"Me","url":"https://x.org/a.ogg","license":"by","licenseVersion":"4.0"},
          {"id":"a2","title":"Bad","creator":"Me","url":"http://x.org/b.mp3","license":"cc0"},
          {"id":"a3","title":"NC","creator":"Me","url":"https://x.org/c.mp3","license":"by-nc"}
        ]}"""
        val t = MusicLibrary.parseCatalog(body, "cat1")
        assertEquals(listOf("cat1-a1"), t.map { it.id })
        assertEquals("ogg", t[0].fileType)
        assertEquals(1, MusicLibrary.filterCatalog(t, "CALM").size)
        assertEquals(0, MusicLibrary.filterCatalog(t, "zzz").size)
    }

    @Test fun earshotIndexIsParsedAndSearchedByWords() {
        val body = """[{"id":"step/pebbles","ms":510,"desc":"steps on gravel"},{"id":"door/shut","ms":2120,"desc":"a door closing"},{"id":"bad id!","ms":1,"desc":"x"}]"""
        val tracks = MusicLibrary.parseEarshot(body)
        assertEquals(2, tracks.size)
        assertEquals("earshot-step__pebbles", tracks[0].id)
        assertEquals(MusicLibrary.EARSHOT_BASE + "s/step__pebbles.ogg", tracks[0].url)
        assertEquals(listOf("door/shut"), MusicLibrary.filterEarshot(tracks, "Door closing").map { it.title.substringBefore(" ") })
        assertEquals(2, MusicLibrary.filterEarshot(tracks, "").size)
    }
}
