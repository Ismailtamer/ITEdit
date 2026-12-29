package dev.itedit.feature.editor

import android.content.Context
import android.net.Uri
import dev.itedit.core.ai.MyVoice
import dev.itedit.core.ai.MyVoiceBook
import dev.itedit.core.ai.MyVoiceIndex
import dev.itedit.core.ai.VoiceEngine
import dev.itedit.core.ai.VoiceEngines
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
    fun setServer(url: String) = load().let { b -> save(b.copy(servers = b.servers + (b.engine to url.trim()))) }

    /** Saves the server address of engine [id] without switching the active engine. */
    fun setServerFor(id: String, url: String) = load().let { b -> save(b.copy(servers = b.servers + (id to url.trim()))) }

    fun setEngine(id: String) = load().let { save(it.copy(engine = id)) }

    fun addEngine(e: VoiceEngine) = load().let { b -> save(b.copy(custom = b.custom.filter { it.id != e.id } + e, engine = e.id)) }

    fun removeEngine(id: String) = load().let { b ->
        save(b.copy(custom = b.custom.filter { it.id != id }, engine = if (b.engine == id) VoiceEngines.HABIBI else b.engine))
    }

    fun markSeen(id: String, date: String) = load().let { b -> save(b.copy(seen = b.seen + (id to date))) }

    private companion object { const val MAX_SAMPLE_BYTES = 8 * 1024 * 1024 }
}
