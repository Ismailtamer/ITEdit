package dev.itedit.feature.editor

import android.os.Build
import android.os.ParcelFileDescriptor
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.audio.AudioSource
import com.google.mlkit.genai.speechrecognition.SpeechRecognition
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse
import com.google.mlkit.genai.speechrecognition.speechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.speechRecognizerRequest
import dev.itedit.core.project.Transcripts
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Android's own Google speech model (ML Kit GenAI speech recognition): on the phone, no key, nothing uploaded.
 * Basic mode needs Android 12; Arabic and the best accuracy need a Gemini Nano phone (advanced mode). It can't
 * detect the language, so "auto" means the phone's language.
 */
internal object GoogleSpeech {

    /** BCP-47 tags the models know, by the ISO code the captions sheet uses. */
    private val TAGS = mapOf(
        "en" to "en-US", "ar" to "ar-SA", "fr" to "fr-FR", "es" to "es-ES", "de" to "de-DE", "tr" to "tr-TR",
        "hi" to "hi-IN", "pt" to "pt-BR", "ru" to "ru-RU", "it" to "it-IT", "ja" to "ja-JP", "zh" to "cmn-Hans-CN",
    )

    private fun locale(language: String): Locale {
        val code = if (language == "auto") Locale.getDefault().language else language
        val tag = TAGS[code] ?: throw IllegalStateException(
            "Google speech on the phone can't do ${Locale.forLanguageTag(code).displayName}; pick Whisper instead",
        )
        return Locale.forLanguageTag(tag)
    }

    /** Transcribes 16 kHz mono [pcm]; segments are timed from its start. */
    suspend fun transcribe(language: String, pcm: FloatArray, progress: (String) -> Unit): List<Transcripts.Segment> {
        if (Build.VERSION.SDK_INT < 31) throw IllegalStateException("Google speech on the phone needs Android 12 or newer")
        val options = speechRecognizerOptions {
            locale = locale(language)
            preferredMode = SpeechRecognizerOptions.Mode.MODE_ADVANCED
        }
        val recognizer = SpeechRecognition.getClient(options)
        try {
            when (recognizer.checkStatus()) {
                FeatureStatus.AVAILABLE -> Unit
                FeatureStatus.DOWNLOADABLE, FeatureStatus.DOWNLOADING -> {
                    progress("downloading Google's speech model")
                    recognizer.download().collect { s ->
                        if (s is DownloadStatus.DownloadFailed) throw IllegalStateException("Google's speech model didn't download")
                    }
                }
                else -> throw IllegalStateException("This phone has no Google speech model for ${locale(language).displayName}")
            }
            progress("listening (Google)")
            return recognize(recognizer, pcm)
        } finally {
            recognizer.close()
        }
    }

    private suspend fun recognize(
        recognizer: com.google.mlkit.genai.speechrecognition.SpeechRecognizer,
        pcm: FloatArray,
    ): List<Transcripts.Segment> = coroutineScope {
        // Word timing needs a streaming source: feed raw 16-bit PCM through a pipe.
        val (read, write) = ParcelFileDescriptor.createPipe()
        val source = AudioSource.fromPfd(read, AudioSource.Mode.STREAMING)
        launch(Dispatchers.IO) {
            DataOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(write)).use { out ->
                val buf = ByteBuffer.allocate(32_000).order(ByteOrder.LITTLE_ENDIAN)
                for (s in pcm) {
                    buf.putShort((s.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort())
                    if (!buf.hasRemaining()) { out.write(buf.array(), 0, buf.position()); buf.clear() }
                }
                out.write(buf.array(), 0, buf.position())
            }
        }
        val segments = mutableListOf<Transcripts.Segment>()
        val untimed = mutableListOf<String>()
        try {
            val request = speechRecognizerRequest {
                audioSource = source
                recognitionOptions { enableWordTiming = true }
            }
            recognizer.startRecognition(request).collect { r ->
                when (r) {
                    is SpeechRecognizerResponse.FinalTextResponse -> {
                        val starts = r.wordTimings.map { it.timestampMs to it.text }
                        if (starts.isNotEmpty()) {
                            // Only start times come back: a word ends where the next one starts.
                            val words = starts.mapIndexed { i, (t, w) ->
                                val end = starts.getOrNull(i + 1)?.first ?: (t + 400)
                                Transcripts.Word(t, maxOf(t, end), " $w")
                            }
                            segments += Transcripts.Segment(words.first().startMs, words.last().endMs, r.text.trim(), words)
                        } else if (r.text.isNotBlank()) {
                            untimed += r.text.trim()
                        }
                    }
                    is SpeechRecognizerResponse.ErrorResponse -> throw IllegalStateException("Google speech: $r")
                    else -> Unit
                }
            }
        } finally {
            source.close()
        }
        if (untimed.isNotEmpty()) {
            // No timings came back: keep the text, spanning from the last timed caption to the window's end.
            val from = segments.lastOrNull()?.endMs ?: 0L
            segments += Transcripts.Segment(from, maxOf(from, pcm.size / 16L), untimed.joinToString(" "), emptyList())
        }
        segments
    }
}
