package dev.itedit.core.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MyVoicesTest {
    private val voice = MyVoice("1", "جدي", Habibi.DIALECTS[3], "نص العينة", "a.wav", true)
    private fun wav(n: Int) = Wav.encode(Pcm(24000, 1, ByteArray(n)))

    private class Fake(val stream: String, val audio: ByteArray) : GradioHttp {
        val posted = mutableListOf<String>()
        override fun upload(base: String, name: String, bytes: ByteArray) = "/tmp/gradio/x/sample.wav"
        override fun postJson(url: String, body: String): String { posted += body; return """{"event_id":"abc"}""" }
        override fun getText(url: String) = stream
        override fun getBytes(url: String) = audio
    }

    @Test fun indexRoundTripAndBadInput() {
        val book = MyVoiceBook("https://x.example", listOf(voice))
        assertEquals(book, MyVoiceIndex.decode(MyVoiceIndex.encode(book)))
        assertEquals(MyVoiceBook(), MyVoiceIndex.decode("not json"))
    }

    @Test fun savingNeedsSampleTextAndConsent() {
        assertNull(MyVoiceIndex.problem("n", "t", true, true))
        assertTrue(MyVoiceIndex.problem("n", "t", false, true)!!.contains("agreed"))
        assertTrue(MyVoiceIndex.problem("", "t", true, true)!!.contains("name"))
        assertTrue(MyVoiceIndex.problem("n", " ", true, true)!!.contains("exactly"))
        assertTrue(MyVoiceIndex.problem("n", "t", true, false)!!.contains("sample"))
    }

    @Test fun requestCarriesDialectSampleAndTexts() {
        val b = Habibi.requestBody("EGY (Egyptian, Saidi, etc.)", "/tmp/s.wav", "ref", "hello")
        assertTrue("\"Unified\"" in b && "gradio.FileData" in b && "\"/tmp/s.wav\"" in b && "\"hello\"" in b && "EGY" in b)
    }

    @Test fun parsesCompleteAndErrorEvents() {
        val done = Habibi.parseEvents("event: generating\ndata: null\n\nevent: complete\ndata: [{\"path\":\"/tmp/o.wav\",\"url\":null},\"r\",5]\n\n")
        assertIs<Habibi.Event.Done>(done)
        assertEquals("https://h/gradio_api/file=/tmp/o.wav", Habibi.audioUrl("https://h", done.data.first()))
        assertTrue((Habibi.parseEvents("event: error\ndata: null\n") as Habibi.Event.Error).message.contains("busy"))
        assertNull(Habibi.parseEvents("event: heartbeat\ndata: null\n"))
    }

    @Test fun generateJoinsPieces() {
        val http = Fake("event: complete\ndata: [{\"path\":\"/o.wav\"}]\n", wav(4))
        val text = "جملة قصيرة هنا. ".repeat(40)
        val r = assertIs<TtsResult.Ok>(Habibi.generate(http, "h.example/", voice, ByteArray(1), text))
        assertTrue(http.posted.size > 1)
        assertEquals(4 * http.posted.size, Wav.decode(r.wav)!!.data.size)
    }

    @Test fun serverErrorIsReported() {
        val r = Habibi.generate(Fake("event: error\ndata: \"quota\"\n", ByteArray(0)), Habibi.PUBLIC_SPACE, voice, ByteArray(1), "x")
        assertEquals("Habibi: quota", assertIs<TtsResult.Failed>(r).message)
    }

    @Test fun lahgtnaCloneAndDesignBodies() {
        val c = Lahgtna.cloneBody("Egyptian Lahgtna", "/tmp/s.wav", "", "مرحبا")
        assertTrue("Egyptian Lahgtna" in c && "gradio.FileData" in c && "null" in c)
        val d = Lahgtna.designBody("Auto", "مرحبا", Lahgtna.GENDERS[0], Lahgtna.AGES[4], Lahgtna.PITCHES[1])
        assertTrue("Elderly / كبير السن" in d && "Male / ذكر" in d && "\"Auto\"" in d)
        assertEquals("Egyptian Lahgtna", Lahgtna.lang(Habibi.DIALECTS[3]))
        assertEquals("Auto", Lahgtna.lang(Habibi.DIALECTS[0]))
    }

    @Test fun lahgtnaCallsUnderscoreEndpoints() {
        val http = object : GradioHttp {
            val urls = mutableListOf<String>()
            override fun upload(base: String, name: String, bytes: ByteArray) = "/p.wav"
            override fun postJson(url: String, body: String): String { urls += url; return """{"event_id":"e"}""" }
            override fun getText(url: String) = "event: complete\ndata: [{\"url\":\"https://h/a.wav\"},\"ok\"]\n"
            override fun getBytes(url: String) = wav(4)
        }
        assertIs<TtsResult.Ok>(Lahgtna.clone(http, "h", voice.copy(refText = ""), ByteArray(1), "x"))
        assertIs<TtsResult.Ok>(Lahgtna.design(http, "h", "Auto", Lahgtna.GENDERS[1], Lahgtna.AGES[4], Lahgtna.PITCHES[2], "x"))
        assertEquals(listOf("https://h/gradio_api/call/_clone_fn", "https://h/gradio_api/call/_design_fn"), http.urls)
    }

    @Test fun habibiNeedsSampleTextButLahgtnaDoesNot() {
        assertIs<TtsResult.Failed>(Habibi.generate(Fake("", ByteArray(0)), "h", voice.copy(refText = ""), ByteArray(1), "x"))
        assertNull(MyVoiceIndex.problem("n", "", true, true, needsText = false))
    }

    @Test fun silmaCallsDoInferenceWithThreeInputs() {
        val http = object : GradioHttp {
            val bodies = mutableListOf<String>(); val urls = mutableListOf<String>()
            override fun upload(base: String, name: String, bytes: ByteArray) = "/p.wav"
            override fun postJson(url: String, body: String): String { urls += url; bodies += body; return """{"event_id":"e"}""" }
            override fun getText(url: String) = "event: complete\ndata: [{\"url\":\"https://h/a.wav\"}]\n"
            override fun getBytes(url: String) = wav(4)
        }
        assertIs<TtsResult.Ok>(Silma.generate(http, "h", voice.copy(refText = ""), ByteArray(1), "مرحبا"))
        assertEquals("https://h/gradio_api/call/do_inference", http.urls.single())
        assertTrue("gradio.FileData" in http.bodies.single() && "مرحبا" in http.bodies.single())
        assertEquals(Silma.PUBLIC_SPACE, MyVoiceBook(engine = MyVoiceIndex.SILMA).activeServer)
    }
}
