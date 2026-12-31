package dev.itedit.core.media

import android.content.Context
import android.net.Uri
import dev.itedit.core.project.FxPreview
import dev.itedit.core.project.ShaderPack
import dev.itedit.core.project.ShaderPackFormat
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Imported community effects, one JSON file each under `files/shader-packs`. Shaders are untrusted: [import] only
 * keeps one that compiles and renders fast enough, and the renderer falls back to the plain picture if a pack is
 * missing or later fails to compile, so a bad pack can never break a project or an export.
 */
class ShaderPackStore private constructor(private val dir: File) {
    private val cache = ConcurrentHashMap<String, ShaderPack>()
    private val json = Json { ignoreUnknownKeys = true }

    sealed interface Imported {
        data class Ok(val pack: ShaderPack) : Imported
        data class Rejected(val reason: String) : Imported
    }

    fun all(): List<ShaderPack> {
        val ids = dir.listFiles { f -> f.extension == "json" }?.map { it.nameWithoutExtension }.orEmpty().toSet()
        cache.keys.retainAll(ids)
        ids.forEach { if (!cache.containsKey(it)) load(it) }
        return cache.values.sortedBy { it.name.lowercase() }
    }

    fun get(id: String): ShaderPack? = if (!SAFE_ID.matches(id)) null else cache[id] ?: load(id)

    private fun load(id: String): ShaderPack? = runCatching {
        val f = File(dir, "$id.json")
        if (!f.isFile) return null
        json.decodeFromString(ShaderPack.serializer(), f.readText()).also { cache[id] = it }
    }.getOrNull()

    fun delete(id: String) {
        if (!SAFE_ID.matches(id)) return
        cache.remove(id)
        File(dir, "$id.json").delete()
    }

    /**
     * Saves the effects shipped in `assets/effects` (same file format as an import) once per [BUNDLED_VERSION]; a
     * pack the user deletes stays deleted. A broken one is skipped, and the renderer falls back to the plain picture.
     */
    private fun installBundled(context: Context) {
        val marker = File(dir, ".bundled-$BUNDLED_VERSION")
        if (marker.exists()) return
        runCatching {
            dir.mkdirs()
            for (name in context.applicationContext.assets.list("effects").orEmpty().filter { it.endsWith(".glsl") }.sorted()) {
                val text = context.applicationContext.assets.open("effects/$name").bufferedReader().use { it.readText() }
                val pack = (ShaderPackFormat.parse(text, name) as? ShaderPackFormat.Result.Ok)?.pack ?: continue
                File(dir, "${pack.id}.json").writeText(json.encodeToString(ShaderPack.serializer(), pack))
            }
            marker.writeText("1")
        }
    }

    /** Reads, checks and (when it passes) saves the shader in [uri]. */
    fun import(context: Context, uri: Uri, fileName: String): Imported {
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull() ?: return Imported.Rejected("Could not read the file.")
        if (bytes.size > ShaderPackFormat.MAX_CHARS * 4) return Imported.Rejected("The file is too big for a shader.")
        val pack = when (val r = ShaderPackFormat.parse(bytes.toString(Charsets.UTF_8), fileName)) {
            is ShaderPackFormat.Result.Ok -> r.pack
            is ShaderPackFormat.Result.Rejected -> return Imported.Rejected(r.reason)
        }
        val w = CHECK_W
        val h = CHECK_H
        try { // a tiny frame first, so a runaway shader is caught before the real test
            val t = ShaderRender.render(
                ShaderPackFormat.fragment(pack), FxPreview.sample(32, 18), 32, 18, 1f, 1.5f, pack.values(emptyList()),
                floatArrayOf(1f, 1f, 1f),
            )
            if (t.msPerFrame > 200f) return Imported.Rejected("Too slow, it would hang the editor.")
        } catch (e: ShaderCompileException) {
            return Imported.Rejected("It does not compile on this phone: " + e.message.orEmpty().lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().take(160))
        } catch (e: RuntimeException) {
            return Imported.Rejected("Could not test the shader on this phone.")
        }
        val out = try {
            ShaderRender.render(
                ShaderPackFormat.fragment(pack), FxPreview.sample(w, h), w, h, 1f, 1.5f, pack.values(emptyList()),
                floatArrayOf(1f, 1f, 1f), frames = CHECK_FRAMES,
            )
        } catch (e: ShaderCompileException) {
            return Imported.Rejected("It does not compile on this phone: " + e.message.orEmpty().lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().take(160))
        } catch (e: RuntimeException) {
            return Imported.Rejected("Could not test the shader on this phone.")
        }
        if (out.msPerFrame > MAX_MS) {
            return Imported.Rejected("Too slow: ${out.msPerFrame.toInt()} ms for a small frame, so video would not play smoothly.")
        }
        try {
            dir.mkdirs()
            File(dir, "${pack.id}.json").writeText(json.encodeToString(ShaderPack.serializer(), pack))
        } catch (e: java.io.IOException) {
            return Imported.Rejected("Could not save the effect (is the phone full?).")
        }
        cache[pack.id] = pack
        return Imported.Ok(pack)
    }

    companion object {
        /** A 640x360 test frame; over this many milliseconds it would be roughly 9x slower at 1080p. */
        const val MAX_MS = 15f
        private val SAFE_ID = Regex("[a-z0-9-]{1,64}")
        private const val BUNDLED_VERSION = 1
        private const val CHECK_W = 640
        private const val CHECK_H = 360
        private const val CHECK_FRAMES = 8

        @Volatile private var instance: ShaderPackStore? = null
        fun of(context: Context): ShaderPackStore = instance ?: synchronized(this) {
            instance ?: ShaderPackStore(File(context.applicationContext.filesDir, "shader-packs")).also { it.installBundled(context); instance = it }
        }
    }
}
