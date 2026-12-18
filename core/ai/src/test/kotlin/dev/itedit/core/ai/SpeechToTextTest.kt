package dev.itedit.core.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SpeechToTextTest {

    private val groq = ProviderConfig(AiProvider.GROQ, enabled = true, apiKey = "g")
    private val gemini = ProviderConfig(AiProvider.GEMINI, enabled = true, apiKey = "k")

    @Test
    fun wavHeaderAndSamples() {
        val wav = SpeechToText.wav(floatArrayOf(0f, 1f, -1f))
        assertEquals(44 + 6, wav.size)
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals("WAVE", String(wav, 8, 4))
        assertEquals(16_000, (wav[24].toInt() and 0xff) or ((wav[25].toInt() and 0xff) shl 8))
        assertEquals(0x7fff, (wav[46].toInt() and 0xff) or ((wav[47].toInt() and 0xff) shl 8))
    }

    @Test
    fun groqMultipartAndReply() {
        val call = SpeechToText.groqCall(groq, byteArrayOf(1, 2), "en", translate = false)
        assertEquals("https://api.groq.com/openai/v1/audio/transcriptions", call.url)
        assertTrue(call.headers.getValue("Content-Type").startsWith("multipart/form-data; boundary="))
        val text = String(call.bytes!!)
        assertTrue("whisper-large-v3-turbo" in text && "name=\"language\"\r\n\r\nen" in text && "filename=\"audio.wav\"" in text)
        assertTrue(SpeechToText.groqCall(groq, byteArrayOf(), "auto", translate = true).url.endsWith("/audio/translations"))
        val body = """{"segments":[{"start":0.5,"end":2.0,"text":" Hello there."},{"start":2.0,"end":3.1,"text":" "}],
            "words":[{"word":"Hello","start":0.5,"end":0.9},{"word":"there.","start":1.0,"end":2.0}]}"""
        val s = SpeechToText.parseGroq(body)!!
        assertEquals(1, s.size)
        assertEquals(500L, s[0].startMs)
        assertEquals("Hello there.", s[0].text)
        assertEquals(listOf(" Hello", " there."), s[0].words.map { it.text })
        assertNull(SpeechToText.parseGroq("nope"))
    }

    @Test
    fun geminiJsonReplyIsClampedAndSorted() {
        val call = SpeechToText.geminiCall(gemini, byteArrayOf(1), "auto", translate = false)
        assertTrue("inline_data" in call.body && "audio/wav" in call.body && "responseMimeType" in call.body)
        val inner = """[{"start": 3, "end": 99, "text": "Later"}, {"start": 0.2, "end": 1.5, "text": "First"}, {"start": 2, "end": 2, "text": "zero"}]"""
        val reply = """{"candidates":[{"content":{"parts":[{"text":${kotlinx.serialization.json.JsonPrimitive(inner)}}]}}]}"""
        val s = SpeechToText.parseGemini(reply, windowMs = 10_000)!!
        assertEquals(listOf("First", "Later"), s.map { it.text })
        assertEquals(10_000L, s[1].endMs)
    }

    @Test
    fun geminiSpeakersAndLanguages() {
        val call = SpeechToText.geminiCall(gemini, byteArrayOf(1), "auto", translate = false, speakers = true)
        assertTrue("\\\"speaker\\\"" in call.body && "never translate" in call.body)
        assertTrue("\\\"speaker\\\"" !in SpeechToText.geminiCall(gemini, byteArrayOf(1), "en", translate = false).body)
        val inner = """[{"start": 0, "end": 1, "text": "Hi", "language": "en", "speaker": 1},
            {"start": 1, "end": 2, "text": "Ahlan", "language": "ar", "speaker": "2"}]"""
        val reply = """{"candidates":[{"content":{"parts":[{"text":${kotlinx.serialization.json.JsonPrimitive(inner)}}]}}]}"""
        val s = SpeechToText.parseGemini(reply, windowMs = 10_000)!!
        assertEquals(listOf("Speaker 1", "Speaker 2"), s.map { it.speaker })
        assertEquals(listOf("en", "ar"), s.map { it.language })
    }

    @Test
    fun cohereUsesItsModelAutoLanguageAndWordsOnlyReply() {
        val cohere = ProviderConfig(AiProvider.COHERE, enabled = true, apiKey = "c")
        val call = SpeechToText.groqCall(cohere, byteArrayOf(1), "auto", translate = false, prompt = "um")
        assertEquals("https://api.cohere.com/v2/audio/transcriptions", call.url)
        val text = String(call.bytes!!)
        assertTrue("cohere-transcribe-2.0-nano" in text && "name=\"language\"\r\n\r\nauto" in text)
        assertTrue("name=\"prompt\"" !in text && "\r\n\r\nsegment" !in text)
        val s = SpeechToText.parseGroq("""{"text":"Hi there.","words":[{"word":"Hi","start":0.1,"end":0.3},{"word":"there.","start":0.4,"end":0.8}]}""")!!
        assertEquals("Hi there.", s.single().text)
        assertEquals(800L, s.single().endMs)
        assertFalse(AiProvider.COHERE.chat)
    }

    @Test
    fun groqReportsLanguage() {
        val s = SpeechToText.parseGroq("""{"language":"arabic","segments":[{"start":0,"end":1,"text":"Salam"}]}""")!!
        assertEquals("arabic", s.single().language)
    }

    @Test
    fun failuresAreReadable() {
        val http = HttpTransport { HttpResponse(429, "{}") }
        val e = assertFailsWith<IllegalStateException> {
            SpeechToText.transcribe(http, SpeechEngine.GROQ, groq, FloatArray(16), "en", false)
        }
        assertTrue("free limit" in e.message!!)
        assertFailsWith<IllegalStateException> {
            SpeechToText.transcribe(http, SpeechEngine.GEMINI, gemini.copy(apiKey = ""), FloatArray(16), "en", false)
        }
    }

    @Test
    fun geminiCallUsesProvidedAudioPayloadMimeType() {
        val payload = SpeechToText.AudioPayload(byteArrayOf(1, 2, 3), "audio/mp4", "audio.m4a")
        val call = SpeechToText.geminiCall(gemini, payload, "auto", translate = false)
        assertTrue("\"mime_type\":\"audio/mp4\"" in call.body)
        assertFalse("\"mime_type\":\"audio/wav\"" in call.body)

        var seenBody: String? = null
        val http = HttpTransport { c ->
            seenBody = c.body
            HttpResponse(200, """{"candidates":[{"content":{"parts":[{"text":"[]"}]}}]}""")
        }
        SpeechToText.transcribe(http, SpeechEngine.GEMINI, gemini, FloatArray(16), "auto", false, payload = payload)
        assertTrue("\"mime_type\":\"audio/mp4\"" in seenBody!!)
        assertFalse("\"mime_type\":\"audio/wav\"" in seenBody!!)
    }

    @Test
    fun groqCallUsesProvidedAudioPayloadFilenameAndMimeType() {
        val payload = SpeechToText.AudioPayload(byteArrayOf(4, 5, 6), "audio/mp4", "audio.m4a")
        val call = SpeechToText.groqCall(groq, payload, "en", translate = false)
        val text = String(call.bytes!!)
        assertTrue("filename=\"audio.m4a\"" in text)
        assertTrue("Content-Type: audio/mp4" in text)
        assertFalse("filename=\"audio.wav\"" in text)
        assertFalse("Content-Type: audio/wav" in text)

        var seenMultipart: String? = null
        val http = HttpTransport { c ->
            seenMultipart = String(c.bytes!!)
            HttpResponse(200, """{"segments":[]}""")
        }
        SpeechToText.transcribe(http, SpeechEngine.GROQ, groq, FloatArray(16), "en", false, payload = payload)
        assertTrue("filename=\"audio.m4a\"" in seenMultipart!!)
        assertTrue("Content-Type: audio/mp4" in seenMultipart!!)
    }

    @Test
    fun defaultPayloadPreservesWavForBackwardsCompatibility() {
        var groqBody: String? = null
        val groqHttp = HttpTransport { c ->
            groqBody = String(c.bytes!!)
            HttpResponse(200, """{"segments":[]}""")
        }
        SpeechToText.transcribe(groqHttp, SpeechEngine.GROQ, groq, FloatArray(16), "en", false, payload = null)
        assertTrue("filename=\"audio.wav\"" in groqBody!!)
        assertTrue("Content-Type: audio/wav" in groqBody!!)

        var geminiBody: String? = null
        val geminiHttp = HttpTransport { c ->
            geminiBody = c.body
            HttpResponse(200, """{"candidates":[{"content":{"parts":[{"text":"[]"}]}}]}""")
        }
        SpeechToText.transcribe(geminiHttp, SpeechEngine.GEMINI, gemini, FloatArray(16), "auto", false, payload = null)
        assertTrue("\"mime_type\":\"audio/wav\"" in geminiBody!!)
    }

    @Test
    fun hasEnoughSpeechRejectsSubHalfSecondWindows() {
        assertFalse(SpeechToText.hasEnoughSpeech(FloatArray(0)))
        assertFalse(SpeechToText.hasEnoughSpeech(FloatArray(16_000 / 4)))
        assertFalse(SpeechToText.hasEnoughSpeech(FloatArray(16_000 / 2 - 1)))
        assertTrue(SpeechToText.hasEnoughSpeech(FloatArray(16_000 / 2)))
        assertTrue(SpeechToText.hasEnoughSpeech(FloatArray(16_000)))
    }
}
