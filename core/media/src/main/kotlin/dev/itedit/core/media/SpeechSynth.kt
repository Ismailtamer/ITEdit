package dev.itedit.core.media

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.MediaRef
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Text-to-speech voiceover (N-04) with the phone's own TTS engine (Google, Samsung, RHVoice...): offline voices
 * work without network. [synthesize] writes a WAV to app storage `files/tts` and returns it as audio media.
 */
class SpeechSynth(context: Context) {
    private val app = context.applicationContext
    private val ready = CompletableDeferred<Boolean>()
    private val tts = TextToSpeech(app) { status -> ready.complete(status == TextToSpeech.SUCCESS) }
    private val pending = HashMap<String, CompletableDeferred<Boolean>>()

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) = Unit
            override fun onDone(utteranceId: String) = finish(utteranceId, true)
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String) = finish(utteranceId, false)
            override fun onError(utteranceId: String, errorCode: Int) = finish(utteranceId, false)
        })
    }

    private fun finish(id: String, ok: Boolean) {
        synchronized(pending) { pending.remove(id) }?.complete(ok)
    }

    /** False when the phone has no working TTS engine. */
    suspend fun awaitReady(): Boolean = ready.await()

    /** Installed voices, offline ones first, then by language and name. */
    fun voices(): List<Voice> = runCatching { tts.voices.orEmpty() }.getOrDefault(emptySet())
        .filter { TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features }
        .sortedWith(compareBy<Voice> { it.isNetworkConnectionRequired }.thenBy { it.locale.displayName }.thenBy { it.name })

    val maxChars: Int get() = TextToSpeech.getMaxSpeechInputLength()

    private fun configure(voice: Voice?, rate: Float, pitch: Float) {
        voice?.let { tts.voice = it }
        tts.setSpeechRate(rate)
        tts.setPitch(pitch)
    }

    fun preview(text: String, voice: Voice?, rate: Float, pitch: Float) {
        configure(voice, rate, pitch)
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "preview")
    }

    fun stopPreview() { tts.stop() }

    /** Renders [text] to a WAV; null when the engine fails. */
    suspend fun synthesize(text: String, voice: Voice?, rate: Float, pitch: Float, name: String): MediaRef? {
        if (!awaitReady()) return null
        val dir = File(app.filesDir, "tts").apply { mkdirs() }
        val id = UUID.randomUUID().toString()
        val out = File(dir, "$id.wav")
        val done = CompletableDeferred<Boolean>()
        synchronized(pending) { pending[id] = done }
        configure(voice, rate, pitch)
        if (tts.synthesizeToFile(text, Bundle(), out, id) != TextToSpeech.SUCCESS) {
            synchronized(pending) { pending.remove(id) }
            return null
        }
        if (!done.await() || !out.isFile || out.length() <= 44) { out.delete(); return null }
        return withContext(Dispatchers.IO) { MediaProber(app).probe(Uri.fromFile(out), id, MediaKind.AUDIO, name, out.length()) }
    }

    fun shutdown() { tts.shutdown() }
}
