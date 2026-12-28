package dev.itedit.feature.editor

import android.content.Context
import android.net.Uri
import dev.itedit.core.ai.MyVoice
import dev.itedit.core.ai.MyVoiceBook
import dev.itedit.core.ai.MyVoiceIndex
import java.io.File

/** Saved voice samples (My voices): `files/myvoices/voices.json` plus one sample file per voice. Private to the app. */
internal class MyVoiceStore(context: Context) {
    private val app = context.applicationContext
    private val dir = File(app.filesDir, "myvoices").apply { mkdirs() }
    private val index = File(dir, "voices.json")

    fun load(): MyVoiceBook = MyVoiceIndex.decode(index.takeIf { it.isFile }?.readText())

    private fun save(book: MyVoiceBook) = index.writeText(MyVoiceIndex.encode(book))

    fun sample(v: MyVoice): ByteArray? = File(dir, v.file).takeIf { it.isFile }?.readBytes()

    /** Copies the picked sample into app storage and saves the voice. Null when the sample can't be read or is too big. */
    fun add(name: String, dialect: String, refText: String, source: Uri): MyVoice? {
        val bytes = runCatching { app.contentResolver.openInputStream(source)?.use { it.readBytes() } }.getOrNull()
            ?.takeIf { it.isNotEmpty() && it.size <= MAX_SAMPLE_BYTES } ?: return null
        val id = MyVoiceIndex.newId()
        File(dir, "$id.sample").writeBytes(bytes)
        val voice = MyVoice(id, name.trim(), dialect, refText.trim(), "$id.sample", consent = true)
        load().let { save(it.copy(voices = it.voices + voice)) }
        return voice
    }

    fun remove(v: MyVoice) {
        File(dir, v.file).delete()
        load().let { save(it.copy(voices = it.voices.filter { x -> x.id != v.id })) }
    }

    /** Saves the server address of the active engine. */
    fun setServer(url: String) = load().let { b ->
        val u = url.trim()
        save(when (b.engine) { MyVoiceIndex.LAHGTNA -> b.copy(lahgtnaServer = u); MyVoiceIndex.SILMA -> b.copy(silmaServer = u); else -> b.copy(server = u) })
    }

    fun setEngine(engine: String) = load().let { save(it.copy(engine = engine)) }

    private companion object { const val MAX_SAMPLE_BYTES = 8 * 1024 * 1024 }
}
