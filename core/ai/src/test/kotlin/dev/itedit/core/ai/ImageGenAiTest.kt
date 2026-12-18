package dev.itedit.core.ai

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImageGenAiTest {

    private val png = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3))
    private val gemini = ProviderConfig(AiProvider.GEMINI, enabled = true, apiKey = "k")
    private val router = ProviderConfig(AiProvider.OPENROUTER, enabled = true, apiKey = "k")

    @Test
    fun geminiRequestAndReply() {
        val call = ImageGenAi.build(gemini, "gemini-2.5-flash-image", "a cat")
        assertTrue(call.url.endsWith("/models/gemini-2.5-flash-image:generateContent"))
        assertTrue("IMAGE" in call.body && "a cat" in call.body)
        val body = """{"candidates":[{"content":{"parts":[{"text":"ok"},{"inlineData":{"mimeType":"image/png","data":"$png"}}]}}]}"""
        assertContentEquals(byteArrayOf(1, 2, 3), (ImageGenAi.parse(AiProvider.GEMINI, body) as ImageReply.Bytes).data)
        assertNull(ImageGenAi.parse(AiProvider.GEMINI, """{"candidates":[{"content":{"parts":[{"text":"no"}]}}]}"""))
    }

    @Test
    fun openRouterAndOpenAiReplies() {
        val or = """{"choices":[{"message":{"images":[{"image_url":{"url":"data:image/png;base64,$png"}}]}}]}"""
        assertIs<ImageReply.Bytes>(ImageGenAi.parse(AiProvider.OPENROUTER, or))
        val link = ImageGenAi.parse(AiProvider.OPENAI, """{"data":[{"url":"https://x.test/a.png"}]}""")
        assertEquals(ImageReply.Link("https://x.test/a.png"), link)
        assertIs<ImageReply.Bytes>(ImageGenAi.parse(AiProvider.OPENAI, """{"data":[{"b64_json":"$png"}]}"""))
        assertNull(ImageGenAi.parse(AiProvider.OPENAI, """{"data":[{"url":"http://insecure.test/a.png"}]}"""))
    }

    @Test
    fun chainSkipsFailingAndPaidOpenRouterModels() {
        val calls = mutableListOf<String>()
        val http = HttpTransport { c ->
            calls += c.url
            if ("generativelanguage" in c.url) HttpResponse(429, "") else HttpResponse(200, """{"data":[{"b64_json":"$png"}]}""")
        }
        val openai = ProviderConfig(AiProvider.OPENAI, enabled = true, apiKey = "k")
        val r = ImageGenAi.generate(http, listOf(router, openai, gemini), "x", mapOf(AiProvider.OPENROUTER to "some/paid-model"))
        assertEquals("OpenAI (your own key, may cost money)", (r as ImageResult.Ok).via)
        assertEquals(2, calls.size) // Gemini tried and failed; paid OpenRouter model never called
    }

    @Test
    fun failsWhenNoEngineCanDraw() {
        val r = ImageGenAi.generate({ error("no call") }, listOf(ProviderConfig(AiProvider.GROQ, enabled = true, apiKey = "k")), "x")
        assertIs<ImageResult.Failed>(r)
    }

    @Test
    fun stickerPromptAsksForWhiteBackground() {
        assertTrue("white background" in ImageGenAi.prompt(" a fox ", sticker = true))
        assertEquals("a fox", ImageGenAi.prompt(" a fox ", sticker = false))
    }

    @Test
    fun removesOnlyEdgeConnectedWhite() {
        val w = 5
        val h = 5
        val white = 0xFFFFFFFF.toInt()
        val red = 0xFFFF0000.toInt()
        // A red ring around a white centre: the outside goes clear, the inside white stays.
        val px = IntArray(w * h) { white }
        for (y in 1..3) for (x in 1..3) if (x != 2 || y != 2) px[y * w + x] = red
        val out = ImageGenAi.removeWhiteBackground(px, w, h)
        assertEquals(0, out[0])
        assertEquals(red, out[1 * w + 1])
        assertEquals(white, out[2 * w + 2])
    }
}
