package dev.itedit.feature.editor

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.MediaRef
import dev.itedit.core.project.SoundDesign
import java.io.File

/** The bundled CC0 sounds of the Real SFX add-on (assets/sfx), copied to files/sfx once so they can be placed like any audio file. */
internal object SoundDesignPack {
    /** One ready [MediaRef] per sound name. Blocking: call off the main thread. */
    fun refs(context: Context): Map<String, MediaRef> {
        val dir = File(context.filesDir, "sfx").apply { mkdirs() }
        return SoundDesign.SOUNDS.mapNotNull { name ->
            val f = File(dir, "$name.mp3")
            if (!f.isFile || f.length() == 0L) context.assets.open("sfx/$name.mp3").use { i -> f.outputStream().use { i.copyTo(it) } }
            val durationUs = MediaMetadataRetriever().run {
                try {
                    setDataSource(f.absolutePath)
                    extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.times(1_000)
                } finally {
                    release()
                }
            } ?: return@mapNotNull null
            name to MediaRef(
                id = "sfx-$name", kind = MediaKind.AUDIO, displayName = "SFX $name",
                originalUri = Uri.fromFile(f).toString(), sizeBytes = f.length(), durationUs = durationUs,
            )
        }.toMap()
    }
}
