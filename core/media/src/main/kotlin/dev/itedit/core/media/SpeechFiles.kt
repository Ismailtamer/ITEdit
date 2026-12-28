package dev.itedit.core.media

import android.content.Context
import android.net.Uri
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.MediaRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Saves speech rendered online (a WAV from Gemini or Groq) to `files/tts` and returns it as audio media. */
object SpeechFiles {
    fun save(context: Context, wav: ByteArray): File {
        val dir = File(context.applicationContext.filesDir, "tts").apply { mkdirs() }
        return File(dir, "${UUID.randomUUID()}.wav").also { it.writeBytes(wav) }
    }

    suspend fun toMedia(context: Context, file: File, name: String): MediaRef = withContext(Dispatchers.IO) {
        MediaProber(context.applicationContext).probe(Uri.fromFile(file), file.nameWithoutExtension, MediaKind.AUDIO, name, file.length())
    }
}
