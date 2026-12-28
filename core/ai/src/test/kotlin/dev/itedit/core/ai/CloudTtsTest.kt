package dev.itedit.core.ai

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CloudTtsTest {
    private val gemini = ProviderConfig(AiProvider.GEMINI, true, "k")
    private val groq = ProviderConfig(AiProvider.GROQ, true, "k")
    private fun pcm(n: Int) = ByteArray(n) { 1 }
    private fun geminiBody(data: ByteArray, mime: String = "audio/L16;codec=pcm;rate=24000") =
        """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"$mime","data":"${Base64.getEncoder().encodeToString(data)}"}}]}}]}"""

    @Test fun wavRoundTripAndJoin() {
        val a = Wav.encode(Pcm(24000, 1, pcm(10)))
        val d = assertNotNull(Wav.decode(a))
        assertEquals(24000, d.sampleRate); assertEquals(10, d.data.size)
        assertEquals(30, Wav.decode(assertNotNull(Wav.join(listOf(a, a, a))))!!.data.size)
        assertEquals(null, Wav.join(listOf(a, Wav.encode(Pcm(16000, 1, pcm(4))))))
    }

    @Test fun streamedWavWithUnknownSizeIsRead() {
        val w = Wav.encode(Pcm(24000, 1, pcm(8)))
        for (i in 40..43) w[i] = 0xFF.toByte()
        assertEquals(8, Wav.decode(w)!!.data.size)
    }

    @Test fun chunksArabicSentencesWithinLimit() {
        val text = "مرحبا بكم في القناة. هذه جملة ثانية؟ وهذه ثالثة! " + "كلمة ".repeat(80)
        val parts = CloudTts.chunks(text, 60)
        assertTrue(parts.all { it.length <= 60 }, parts.toString())
        assertEquals(text.replace(Regex("\\s+"), ""), parts.joinToString("").replace(Regex("\\s+"), ""))
        assertEquals(listOf("a. b."), CloudTts.chunks("a. b.", 190))
    }

    @Test fun geminiRequestHasVoiceAndStyle() {
        val c = CloudTts.build(gemini, "gemini-2.5-flash-preview-tts", "Gacrux", "مرحبا", "Say slowly")
        assertTrue(c.url.endsWith("/models/gemini-2.5-flash-preview-tts:generateContent"))
        assertTrue("\"voiceName\":\"Gacrux\"" in c.body && "Say slowly: مرحبا" in c.body && "\"AUDIO\"" in c.body)
    }

    @Test fun groqRequestUsesArabicModel() {
        val c = CloudTts.build(groq, CloudTts.GROQ_MODEL, "noura", "مرحبا", "")
        assertTrue(c.url.endsWith("/audio/speech"))
        assertTrue("canopylabs/orpheus-arabic-saudi" in c.body && "\"voice\":\"noura\"" in c.body && "\"wav\"" in c.body)
    }

    @Test fun parsesRawPcmAndWav() {
        val wav = assertNotNull(CloudTts.parseGemini(geminiBody(pcm(6), "audio/L16;rate=16000")))
        assertEquals(16000, Wav.decode(wav)!!.sampleRate)
        val ready = Wav.encode(Pcm(24000, 1, pcm(6)))
        assertEquals(6, Wav.decode(assertNotNull(CloudTts.parseGemini(geminiBody(ready))))!!.data.size)
        assertEquals(null, CloudTts.parseGemini("""{"candidates":[{"finishReason":"OTHER"}]}"""))
    }

    @Test fun geminiFallsBackToSecondModel() {
        val seen = mutableListOf<String>()
        val r = CloudTts.generate({ c ->
            seen += c.url
            if ("3.1" in c.url) 429 to ByteArray(0) else 200 to geminiBody(pcm(4)).toByteArray()
        }, gemini, "Kore", "مرحبا", "")
        assertIs<TtsResult.Ok>(r)
        assertEquals(2, seen.size)
    }

    @Test fun groqSplitsLongTextAndJoins() {
        var calls = 0
        val wav = Wav.encode(Pcm(24000, 1, pcm(4)))
        val r = CloudTts.generate({ calls++; 200 to wav }, groq, "fahad", "جملة قصيرة. ".repeat(40), "")
        val ok = assertIs<TtsResult.Ok>(r)
        assertTrue(calls > 1)
        assertEquals(4 * calls, Wav.decode(ok.wav)!!.data.size)
    }

    @Test fun reportsMissingKeyAndLimits() {
        assertIs<TtsResult.Failed>(CloudTts.generate({ error("no") }, ProviderConfig(AiProvider.GROQ, true, ""), "noura", "x", ""))
        val r = CloudTts.generate({ 429 to ByteArray(0) }, groq, "noura", "x", "")
        assertTrue("free limit" in assertIs<TtsResult.Failed>(r).message)
    }
}
