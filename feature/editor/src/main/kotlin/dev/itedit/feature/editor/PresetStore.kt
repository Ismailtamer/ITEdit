package dev.itedit.feature.editor

import android.content.Context
import android.net.Uri
import dev.itedit.core.project.ClipPreset
import dev.itedit.core.project.PopularLooks
import dev.itedit.core.project.Presets
import dev.itedit.core.project.VideoLooks
import java.io.File

/** Saved clip presets (P2-14) as JSON files in app storage `files/presets`. Call off the main thread. */
internal class PresetStore(private val context: Context) {
    private val dir get() = File(context.filesDir, "presets").apply { mkdirs() }

    fun list(): List<ClipPreset> = dir.listFiles { f -> f.extension == "json" }.orEmpty()
        .mapNotNull { f -> runCatching { Presets.decode(f.readText()) }.getOrNull() }
        .sortedBy { it.name.lowercase() }
        .let { saved -> PopularLooks.all + VideoLooks.all + saved.filterNot { VideoLooks.isBuiltIn(it.name) || PopularLooks.isBuiltIn(it.name) } }

    fun save(preset: ClipPreset) = fileFor(preset.name).writeText(Presets.encode(preset))

    fun delete(name: String) {
        fileFor(name).delete()
    }

    /** Reads a preset file the user picked and saves it; returns it. Throws with a plain reason. */
    fun import(uri: Uri): ClipPreset {
        val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
            ?: throw IllegalArgumentException("Couldn't read the file")
        return Presets.decode(text).also(::save)
    }

    fun export(preset: ClipPreset, uri: Uri) {
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(Presets.encode(preset).encodeToByteArray()) }
            ?: throw IllegalArgumentException("Couldn't write the file")
    }

    private fun fileFor(name: String) = File(dir, name.replace(Regex("[^\\p{L}\\p{N} _-]"), "_").take(60) + ".json")
}
