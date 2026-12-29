package dev.itedit.core.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MyVoicesTest {
    private val voice = MyVoice("1", "جدي", Gradio.DIALECTS[3], "نص العينة", "a.wav", true)
    private val habibi = VoiceEngines.BUILT_IN[0]
    private val lahgtna = VoiceEngines.BUILT_IN[1]
    private val silma = VoiceEngines.BUILT_IN[2]
    private fun wav(n: Int) = Wav.encode(Pcm(24000, 1, ByteArray(n)))

    private open class Fake(val stream: String = "event: complete\ndata: [{\"path\":\"/o.wav\"}]\n", val audio: ByteArray = ByteArray(0)) : GradioHttp {
        val posted = mutableListOf<String>(); val urls = mutableListOf<String>()
        override fun upload(base: String, name: String, bytes: ByteArray) = "/tmp/gradio/x/sample.wav"
        override fun postJson(url: String, body: String): String { urls += url; posted += body; return """{"event_id":"abc"}""" }
        override fun getText(url: String) = stream
        override fun getBytes(url: String) = audio
    }

    @Test fun indexRoundTripAndBadInput() {
        val book = MyVoiceBook(listOf(voice), VoiceEngines.SILMA, mapOf("silma" to "https://x.example"))
        assertEquals(book, MyVoiceIndex.decode(MyVoiceIndex.encode(book)))
        assertEquals(MyVoiceBook(), MyVoiceIndex.decode("not json"))
        assertEquals("https://x.example", book.activeServer)
        assertEquals(VoiceEngines.BUILT_IN[0], MyVoiceBook(engine = "gone").active)
    }

    @Test fun savingNeedsSampleTextAndConsent() {
        assertNull(MyVoiceIndex.problem("n", "t", true, true))
        assertTrue(MyVoiceIndex.problem("n", "t", false, true)!!.contains("agreed"))
        assertTrue(MyVoiceIndex.problem("", "t", true, true)!!.contains("name"))
        assertTrue(MyVoiceIndex.problem("n", " ", true, true)!!.contains("exactly"))
        assertTrue(MyVoiceIndex.problem("n", "t", true, false)!!.contains("sample"))
        assertNull(MyVoiceIndex.problem("n", "", true, true, needsText = false))
    }

    @Test fun parsesCompleteAndErrorEvents() {
        val done = Gradio.parseEvents("event: generating\ndata: null\n\nevent: complete\ndata: [{\"path\":\"/tmp/o.wav\",\"url\":null},\"r\",5]\n\n")
        assertIs<Gradio.Event.Done>(done)
        assertEquals("https://h/gradio_api/file=/tmp/o.wav", Gradio.audioUrl("https://h", done.data.first()))
        assertTrue((Gradio.parseEvents("event: error\ndata: null\n") as Gradio.Event.Error).message.contains("busy"))
        assertNull(Gradio.parseEvents("event: heartbeat\ndata: null\n"))
    }

    @Test fun habibiBodyCarriesDialectSampleAndTexts() {
        val b = VoiceEngines.body(habibi.inputs, VoiceEngines.Fill("hello", "/tmp/s.wav", "ref", VoiceEngines.lang(habibi, voice.dialect)))
        assertTrue("\"Unified\"" in b && "gradio.FileData" in b && "\"/tmp/s.wav\"" in b && "\"hello\"" in b && "EGY (Egyptian" in b && "true,0" in b, b)
    }

    @Test fun lahgtnaBodiesAndDialectMapping() {
        assertEquals("Egyptian Lahgtna", VoiceEngines.lang(lahgtna, voice.dialect))
        assertEquals("Auto", VoiceEngines.lang(lahgtna, Gradio.DIALECTS[0]))
        val c = VoiceEngines.body(lahgtna.inputs, VoiceEngines.Fill("مرحبا", "/p", "", "Auto"))
        assertTrue("gradio.FileData" in c && "null" in c && "32,2.0,true,1.0,null,true,true" in c, c)
        val d = VoiceEngines.body(lahgtna.designInputs, VoiceEngines.Fill("مرحبا", lang = "Auto", gender = VoiceEngines.GENDERS[0], age = VoiceEngines.AGES[4], pitch = VoiceEngines.PITCHES[1]))
        assertTrue("Elderly / كبير السن" in d && "Male / ذكر" in d && "\"Auto\",\"Auto\",\"Auto\"" in d, d)
    }

    @Test fun generateJoinsPiecesAndUsesApiNames() {
        val http = Fake(audio = wav(4))
        val text = "جملة قصيرة هنا. ".repeat(40)
        val r = assertIs<TtsResult.Ok>(VoiceEngines.generate(http, silma, "h.example/", voice.copy(refText = ""), ByteArray(1), text))
        assertTrue(http.posted.size > 1 && http.urls.all { it == "https://h.example/gradio_api/call/do_inference" })
        assertEquals(4 * http.posted.size, Wav.decode(r.wav)!!.data.size)
        val http2 = Fake(audio = wav(4))
        assertIs<TtsResult.Ok>(VoiceEngines.design(http2, lahgtna, "h", "Auto", VoiceEngines.GENDERS[1], VoiceEngines.AGES[4], VoiceEngines.PITCHES[2], "x"))
        assertEquals("https://h/gradio_api/call/_design_fn", http2.urls.single())
    }

    @Test fun habibiNeedsSampleTextButOthersDoNot() {
        assertIs<TtsResult.Failed>(VoiceEngines.generate(Fake(), habibi, "h", voice.copy(refText = ""), ByteArray(1), "x"))
        assertIs<TtsResult.Ok>(VoiceEngines.generate(Fake(audio = wav(4)), lahgtna, "h", voice.copy(refText = ""), ByteArray(1), "x"))
        assertIs<TtsResult.Failed>(VoiceEngines.design(Fake(), silma, "h", "", "", "", "", "x"))
    }

    @Test fun serverErrorIsReported() {
        val r = VoiceEngines.generate(Fake("event: error\ndata: \"quota\"\n"), habibi, habibi.server, voice, ByteArray(1), "x")
        assertEquals("Habibi: quota", assertIs<TtsResult.Failed>(r).message)
    }

    private val custom = """{"id":"mine-1","name":"Mine","repo":"https://github.com/a/b","server":"https://x.hf.space","api":"tts","inputs":["text","ref_audio"]}"""

    @Test fun customEnginesFromJson() {
        val e = VoiceEngines.decode("[$custom]").single()
        assertNull(VoiceEngines.problem(e, VoiceEngines.BUILT_IN.map { it.id }.toSet()))
        assertEquals(1, VoiceEngines.decode(custom).size)
        assertEquals(emptyList(), VoiceEngines.decode("nope"))
        assertEquals("https://raw.githubusercontent.com/a/b/HEAD/itedit-voice.json", VoiceEngines.descriptorUrl("https://github.com/a/b/"))
        assertNull(VoiceEngines.descriptorUrl("https://example.com/a/b"))
    }

    @Test fun badCustomEnginesAreRefused() {
        val e = VoiceEngines.decode(custom).single()
        val taken = setOf("habibi")
        assertTrue(VoiceEngines.problem(e.copy(id = "habibi"), taken)!!.contains("exists"))
        assertTrue(VoiceEngines.problem(e.copy(server = "http://example.com"), taken)!!.contains("https"))
        assertNull(VoiceEngines.problem(e.copy(server = "http://192.168.1.5:7860"), taken))
        assertTrue(VoiceEngines.problem(e.copy(inputs = listOf("ref_audio")), taken)!!.contains("text"))
        assertTrue(VoiceEngines.problem(e.copy(repo = "https://evil.example/a/b"), taken)!!.contains("repo"))
        assertTrue(VoiceEngines.problem(e.copy(itedit = 2), taken)!!.contains("newer"))
    }

    @Test fun updateCheckReadsGithubAndHuggingFace() {
        assertEquals("https://api.github.com/repos/SWivid/Habibi-TTS/commits?per_page=1", VoiceEngines.updateUrl(habibi.repo))
        assertEquals("https://huggingface.co/api/spaces/silma-ai/demo", VoiceEngines.updateUrl("https://huggingface.co/spaces/silma-ai/demo"))
        assertEquals("https://huggingface.co/api/models/o/r", VoiceEngines.updateUrl("https://huggingface.co/o/r"))
        assertEquals("2026-12-20", VoiceEngines.parseUpdated("""[{"commit":{"committer":{"date":"2026-12-20T10:00:00Z"}}}]"""))
        assertEquals("2026-11-02", VoiceEngines.parseUpdated("""{"lastModified":"2026-11-02T08:00:00.000Z"}"""))
        assertNull(VoiceEngines.parseUpdated("{}"))
    }

    @Test fun arabVoicesSpeakFromDescriptionWithoutSample() {
        val e = VoiceEngines.BUILT_IN.first { it.id == VoiceEngines.ARAB3 }
        assertTrue(e.noSample && e.styles.size >= 8 && !habibi.noSample)
        assertEquals(21, e.inputs.size)
        val http = Fake(audio = wav(4))
        val r = assertIs<TtsResult.Ok>(VoiceEngines.speakStyled(http, e, e.server, e.styles[0].caption, "مرحبا"))
        assertTrue(r.via.endsWith("News anchor"))
        assertEquals("https://sherif1313-3arab-tts-voicedesign-v2.hf.space/gradio_api/call/gradio_inference", http.urls.single())
        assertTrue(e.styles[0].caption in http.posted.single() && "\"linear\"" in http.posted.single())
        assertIs<TtsResult.Failed>(VoiceEngines.speakStyled(http, habibi, "h", "x", "y"))
    }

    @Test fun geminiHasAllThirtyVoicesBothGenders() {
        val v = CloudTts.GEMINI_VOICES
        assertEquals(30, v.size)
        assertEquals(30, v.map { it.id }.toSet().size)
        assertEquals(14, v.count { it.female == true })
    }
}
