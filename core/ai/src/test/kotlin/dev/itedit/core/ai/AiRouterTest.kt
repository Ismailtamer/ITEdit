package dev.itedit.core.ai

import dev.itedit.core.subtitle.SubtitleCue
import dev.itedit.core.subtitle.SubtitleValidator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiRouterTest {

    private val req = AiRequest("sys", "hello")
    private val gemini = ProviderConfig(AiProvider.GEMINI, enabled = true, apiKey = "k1")
    private val router = ProviderConfig(AiProvider.OPENROUTER, enabled = true, apiKey = "k2")

    @Test
    fun geminiSearchCallUsesFreeGroundingModel() {
        val call = ProviderCalls.geminiSearch(gemini, req)
        assertTrue(call.url.endsWith("/models/gemini-2.5-flash-lite:generateContent"))
        assertTrue("\"google_search\"" in call.body)
        val body = """{"candidates":[{"groundingMetadata":{"groundingChunks":[{"web":{"title":"a.com"}},{"web":{"title":"a.com"}},{"web":{"title":"b.org"}}]}}]}"""
        assertEquals(listOf("a.com", "b.org"), ProviderCalls.groundingSources(body))
        assertTrue(ProviderCalls.groundingSources("{}").isEmpty())
    }

    @Test
    fun geminiCallAndReply() {
        val call = ProviderCalls.build(gemini, req)
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent", call.url)
        assertEquals("k1", call.headers["x-goog-api-key"])
        assertTrue("\"systemInstruction\"" in call.body && "hello" in call.body)
        val body = """{"candidates":[{"content":{"parts":[{"text":"Hi "},{"text":"there"}]}}]}"""
        assertEquals("Hi there", ProviderCalls.parse(AiProvider.GEMINI, body))
        assertNull(ProviderCalls.parse(AiProvider.GEMINI, """{"candidates":[]}"""))
        assertNull(ProviderCalls.parse(AiProvider.GEMINI, "not json"))
    }

    @Test
    fun openRouterAndOllamaShapes() {
        val call = ProviderCalls.build(router, req)
        assertEquals("https://openrouter.ai/api/v1/chat/completions", call.url)
        assertEquals("Bearer k2", call.headers["Authorization"])
        assertEquals("ok", ProviderCalls.parse(AiProvider.OPENROUTER, """{"choices":[{"message":{"content":"ok"}}]}"""))
        val ollama = ProviderConfig(AiProvider.OLLAMA, enabled = true, baseUrl = "http://192.168.0.5:11434/")
        val oc = ProviderCalls.build(ollama, req)
        assertEquals("http://192.168.0.5:11434/api/chat", oc.url)
        assertTrue("\"stream\":false" in oc.body)
        assertEquals("yo", ProviderCalls.parse(AiProvider.OLLAMA, """{"message":{"role":"assistant","content":"yo"}}"""))
    }

    @Test
    fun freeModelsAndLocalHttpOnly() {
        assertNotNull(router.copy(model = "openai/gpt-5").problem())
        assertNull(router.copy(model = "meta/llama:free").problem())
        val ollama = ProviderConfig(AiProvider.OLLAMA, enabled = true)
        assertNull(ollama.copy(baseUrl = "http://10.0.0.3:11434").problem())
        assertNull(ollama.copy(baseUrl = "http://pc.local:11434").problem())
        assertNotNull(ollama.copy(baseUrl = "http://example.com:11434").problem())
        assertNull(ollama.copy(baseUrl = "https://example.com").problem())
        assertFalse(ProviderConfig.isLocalHost("172.32.0.1"))
        assertTrue(ProviderConfig.isLocalHost("172.20.0.1"))
        assertFalse(ProviderConfig.isLocalHost("192.168.0.1.nip.io"))
        assertFalse("k1" in gemini.toString())
    }

    @Test
    fun fallsThroughFailuresInOrder() {
        val seen = mutableListOf<String>()
        val http = HttpTransport { call ->
            seen += call.url
            if ("generativelanguage" in call.url) HttpResponse(429, "{}")
            else HttpResponse(200, """{"choices":[{"message":{"content":"done"}}]}""")
        }
        val result = AiRouter(http).complete(listOf(gemini, router), req)
        assertEquals(AiResult.Ok("done", AiProvider.OPENROUTER), result)
        assertEquals(2, seen.size)
    }

    @Test
    fun pickedEngineOnlyAndOpenAiShape() {
        val openai = ProviderConfig(AiProvider.OPENAI, enabled = true, apiKey = "sk")
        val seen = mutableListOf<HttpCall>()
        val http = HttpTransport { call -> seen += call; HttpResponse(200, """{"choices":[{"message":{"content":"hola"}}]}""") }
        val r = AiRouter(http).complete(listOf(gemini, router, openai), req, only = AiProvider.OPENAI)
        assertEquals(AiResult.Ok("hola", AiProvider.OPENAI), r)
        assertEquals("https://api.openai.com/v1/chat/completions", seen.single().url)
        assertEquals("Bearer sk", seen.single().headers["Authorization"])
        val off = AiRouter(http).complete(listOf(gemini), req, only = AiProvider.OPENAI)
        assertIs<AiResult.Failed>(off)
        assertTrue("OpenAI" in off.message)
    }

    @Test
    fun claudeUsesMessagesApi() {
        val claude = ProviderConfig(AiProvider.ANTHROPIC, enabled = true, apiKey = "ak")
        val call = ProviderCalls.build(claude, req)
        assertEquals("https://api.anthropic.com/v1/messages", call.url)
        assertEquals("ak", call.headers["x-api-key"])
        assertEquals("2023-06-01", call.headers["anthropic-version"])
        assertTrue("\"system\":\"sys\"" in call.body && "claude-opus-5-5" in call.body && "max_tokens" in call.body)
        val body = """{"content":[{"type":"thinking","thinking":""},{"type":"text","text":"مرحبا"}],"stop_reason":"end_turn"}"""
        assertEquals("مرحبا", ProviderCalls.parse(AiProvider.ANTHROPIC, body))
        assertNull(ProviderCalls.parse(AiProvider.ANTHROPIC, """{"content":[],"stop_reason":"refusal"}"""))
    }

    @Test
    fun openAiStyleProviders() {
        for ((p, url) in listOf(
            AiProvider.XAI to "https://api.x.ai/v1/chat/completions",
            AiProvider.DEEPSEEK to "https://api.deepseek.com/chat/completions",
            AiProvider.QWEN to "https://dashscope-intl.aliyuncs.com/compatible-mode/v1/chat/completions",
        )) {
            val call = ProviderCalls.build(ProviderConfig(p, enabled = true, apiKey = "k"), req)
            assertEquals(url, call.url)
            assertEquals("Bearer k", call.headers["Authorization"])
            assertEquals("ok", ProviderCalls.parse(p, """{"choices":[{"message":{"content":"ok"}}]}"""))
            assertNotNull(p.cost)
        }
    }

    @Test
    fun bestForArabicOrderBeatsSettingsOrder() {
        val seen = mutableListOf<String>()
        val http = HttpTransport { call -> seen += call.url; HttpResponse(500, "") }
        val claude = ProviderConfig(AiProvider.ANTHROPIC, enabled = true, apiKey = "a")
        val groq = ProviderConfig(AiProvider.GROQ, enabled = true, apiKey = "g")
        AiRouter(http).complete(listOf(groq, router, claude, gemini), req, order = AiRouter.BEST_FOR_ARABIC)
        assertEquals(listOf("generativelanguage", "anthropic", "openrouter", "groq"), seen.map { u -> listOf("generativelanguage", "anthropic", "openrouter", "groq").first { it in u } })
    }

    @Test
    fun translatePromptHandlesMixedLanguages() {
        val mixed = listOf(SubtitleCue(0, 1_000_000, "مرحبا يا جماعة, welcome back"), SubtitleCue(1_000_000, 2_000_000, "Today we cook"))
        val r = CaptionAi.request(CaptionAi.Task.TRANSLATE, mixed, "French")
        assertTrue("into French" in r.system && "each line's language on its own" in r.system)
        val parsed = CaptionAi.parse(mixed, "1| Salut tout le monde, bon retour\n2| Aujourd'hui on cuisine")
        assertTrue(parsed.ok)
        assertEquals(mixed.map { it.endUs }, parsed.edited.map { it.endUs })
    }

    @Test
    fun clipboardAndNothingConfigured() {
        val http = HttpTransport { throw java.io.IOException("offline") }
        val clip = ProviderConfig(AiProvider.CLIPBOARD, enabled = true)
        val r = AiRouter(http).complete(listOf(gemini, clip), req)
        assertIs<AiResult.Clipboard>(r)
        assertTrue(r.prompt.startsWith("sys") && "hello" in r.prompt)
        val none = AiRouter(http).complete(listOf(gemini.copy(apiKey = "")), req)
        assertIs<AiResult.Failed>(none)
        val failed = AiRouter(http).complete(listOf(gemini), req)
        assertIs<AiResult.Failed>(failed)
        assertTrue("can't connect" in failed.message && "k1" !in failed.message)
    }

    private val cues = listOf(
        SubtitleCue(0, 1_000_000, "helo world"),
        SubtitleCue(1_000_000, 2_000_000, "line one\nline two"),
        SubtitleCue(2_000_000, 3_000_000, "Fine."),
    )

    @Test
    fun captionPromptRoundTrip() {
        val r = CaptionAi.request(CaptionAi.Task.CLEANUP, cues)
        assertEquals("1| helo world\n2| line one <br> line two\n3| Fine.", r.prompt)
        val parsed = CaptionAi.parse(cues, "```\n1| Hello world.\n2. Line one <br> line two\n3| Fine.\n```")
        assertTrue(parsed.ok)
        assertEquals("Line one\nline two", parsed.edited[1].text)
        assertEquals(listOf(0, 1), parsed.changes.map { it.index })
        assertEquals(cues.map { it.startUs }, parsed.edited.map { it.startUs })
    }

    @Test
    fun captionReplyWithMissingOrExtraLinesIsRejected() {
        assertIs<SubtitleValidator.Problem.CountMismatch>(CaptionAi.parse(cues, "1| a\n3| c").problems.single())
        assertFalse(CaptionAi.parse(cues, "1| a\n2| b\n3| c\n4| d").ok)
        assertFalse(CaptionAi.parse(cues, "1| a\n2| \n3| c").ok)
    }
}
