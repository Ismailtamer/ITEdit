package dev.itedit.core.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AddedEnginesTest {

    private val src = AddedEngines.Source("Some-Dev", "fast.asr")

    @Test
    fun parsesRepoLinks() {
        assertEquals(src, AddedEngines.parseLink("https://github.com/Some-Dev/fast.asr"))
        assertEquals(src, AddedEngines.parseLink("github.com/Some-Dev/fast.asr.git/"))
        assertEquals(src.copy(ref = "v2"), AddedEngines.parseLink("https://github.com/Some-Dev/fast.asr/tree/v2"))
        assertEquals(
            src.copy(ref = "main", path = "engines/small.json"),
            AddedEngines.parseLink("https://github.com/Some-Dev/fast.asr/blob/main/engines/small.json"),
        )
        assertEquals(
            src.copy(ref = "main", path = "itedit-engine.json"),
            AddedEngines.parseLink("https://raw.githubusercontent.com/Some-Dev/fast.asr/main/itedit-engine.json"),
        )
        assertEquals("https://raw.githubusercontent.com/Some-Dev/fast.asr/HEAD/itedit-engine.json", src.manifestUrl)
        assertNull(AddedEngines.parseLink("https://gitlab.com/a/b"))
        assertNull(AddedEngines.parseLink("https://github.com/onlyowner"))
        assertNull(AddedEngines.parseLink("https://github.com/a/b/issues/3"))
    }

    @Test
    fun readsApiAndWhisperManifests() {
        val engines = AddedEngines.fromManifest(
            """[
              {"itedit": 1, "id": "cloud", "name": "Fast ASR", "kind": "speech", "runtime": "openai-api",
               "baseUrl": "https://api.example.com/v1", "model": "fast-1", "needsKey": true,
               "keyPage": "https://example.com/keys", "translateToEnglish": true, "unknown": 5},
              {"id": "small", "kind": "speech", "runtime": "whisper.cpp",
               "files": [{"url": "https://example.com/ggml-small-ar.bin", "sizeMb": 466}]},
              {"id": "mt", "name": "Translator", "kind": "translation", "runtime": "openai-api",
               "baseUrl": "http://192.168.1.5:8000/v1", "model": "nllb"}
            ]""",
            src,
        )
        assertEquals(listOf("some-dev-fast-asr-cloud", "some-dev-fast-asr-small", "some-dev-fast-asr-mt"), engines.map { it.id })
        val (api, local, mt) = engines
        assertTrue(api.needsKey && api.canTranslate && !api.onPhone)
        assertEquals("fast.asr", local.name)
        assertTrue(local.onPhone && local.canTranslate)
        assertEquals(466, local.approxMb)
        assertEquals("https://github.com/Some-Dev/fast.asr", mt.source)
        val config = mt.config("")
        assertEquals("Translator", config.name)
        assertNull(config.problem())
    }

    @Test
    fun rejectsUnsafeOrBrokenManifests() {
        fun fails(body: String) = assertFailsWith<IllegalArgumentException> { AddedEngines.fromManifest(body, src) }
        fails("not json")
        fails("[]")
        fails("""{"kind": "speech", "runtime": "python"}""")
        fails("""{"itedit": 2, "kind": "speech", "runtime": "openai-api", "baseUrl": "https://a.com", "model": "m"}""")
        // Plain http only to the user's own network.
        fails("""{"kind": "speech", "runtime": "openai-api", "baseUrl": "http://evil.com/v1", "model": "m"}""")
        fails("""{"kind": "speech", "runtime": "openai-api", "baseUrl": "https://a.com/v1"}""")
        fails("""{"kind": "translation", "runtime": "whisper.cpp", "files": [{"url": "https://a.com/m.bin"}]}""")
        fails("""{"kind": "speech", "runtime": "whisper.cpp", "files": [{"url": "http://a.com/m.bin"}]}""")
        fails("""{"kind": "speech", "runtime": "whisper.cpp", "files": [{"url": "https://a.com/m.bin", "sha256": "abc"}]}""")
        fails("""[{"id": "a", "kind": "speech", "runtime": "openai-api", "baseUrl": "https://a.com", "model": "m"},
                  {"id": "a", "kind": "speech", "runtime": "openai-api", "baseUrl": "https://a.com", "model": "m"}]""")
    }

    @Test
    fun offersWhisperModelsFromLatestRelease() {
        val body = """{"assets": [
            {"name": "ggml-medium-q5.bin", "size": 539000000, "browser_download_url": "https://github.com/x/y/releases/download/v1/ggml-medium-q5.bin"},
            {"name": "source.zip", "size": 10, "browser_download_url": "https://github.com/x/y/releases/download/v1/source.zip"}
        ]}"""
        val found = AddedEngines.fromRelease(body, src)
        assertEquals(1, found.size)
        assertEquals("fast.asr · medium-q5", found[0].name)
        assertEquals(539, found[0].approxMb)
        assertTrue(found[0].onPhone)
        assertTrue(AddedEngines.fromRelease("{}", src).isEmpty())
        assertTrue(AddedEngines.fromRelease("oops", src).isEmpty())
    }

    @Test
    fun apiSpeechCallAndReply() {
        val engine = AddedEngines.fromManifest(
            """{"kind": "speech", "runtime": "openai-api", "baseUrl": "https://api.example.com/v1/", "model": "fast-1"}""", src,
        ).single()
        val call = AddedEngines.speechCall(engine, "", byteArrayOf(1), "ar", translate = false)
        assertEquals("https://api.example.com/v1/audio/transcriptions", call.url)
        assertFalse("Authorization" in call.headers)
        val text = String(call.bytes!!)
        assertTrue("fast-1" in text && "name=\"language\"\r\n\r\nar" in text)
        var sent: HttpCall? = null
        val http = HttpTransport { sent = it; HttpResponse(200, """{"segments": [{"start": 0.5, "end": 1.5, "text": " مرحبا"}]}""") }
        val segments = AddedEngines.transcribe(http, engine, "k", FloatArray(16), "auto", translate = true)
        assertEquals("مرحبا", segments.single().text)
        // This engine can't translate: it transcribes instead.
        assertTrue(sent!!.url.endsWith("/audio/transcriptions"))
        assertEquals("Bearer k", sent!!.headers["Authorization"])
        val needsKey = engine.copy(needsKey = true)
        assertFailsWith<IllegalStateException> { AddedEngines.transcribe(http, needsKey, "", FloatArray(16), "en", false) }
    }

    @Test
    fun routerUsesAddedTranslationEngineByName() {
        val config = ProviderConfig(AiProvider.ADDED, true, "", "nllb", "https://mt.example.com/v1", "My MT")
        val http = HttpTransport { HttpResponse(500, "") }
        val result = AiRouter(http).complete(listOf(config), AiRequest("s", "p"))
        assertTrue(result is AiResult.Failed && result.message.startsWith("My MT:"))
        val ok = AiRouter { HttpResponse(200, """{"choices":[{"message":{"content":"hola"}}]}""") }.complete(listOf(config), AiRequest("s", "p"))
        assertEquals(AiResult.Ok("hola", AiProvider.ADDED, "My MT"), ok)
    }

    @Test
    fun storedListRoundTrips() {
        val engines = AddedEngines.fromRelease(
            """{"assets": [{"name": "ggml-base.bin", "size": 1, "browser_download_url": "https://a.com/ggml-base.bin"}]}""", src,
        )
        assertEquals(engines, AddedEngines.decode(AddedEngines.encode(engines)))
        assertTrue(AddedEngines.decode(null).isEmpty())
        assertTrue(AddedEngines.decode("garbage").isEmpty())
    }
}
