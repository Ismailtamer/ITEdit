package dev.itedit.feature.editor

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.itedit.core.media.FrameGrabber
import dev.itedit.core.media.LutLibrary
import dev.itedit.core.media.ShaderPackStore
import dev.itedit.core.media.ShaderRender
import dev.itedit.core.project.ShaderPackFormat
import dev.itedit.core.project.FxPreview
import dev.itedit.core.project.MediaRef
import dev.itedit.core.timeline.Clip
import dev.itedit.core.timeline.EffectKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Picker thumbnails (CapCut/VN style): each effect and look rendered on a frame from the middle of the selected
 * clip, or on [FxPreview.sample] when the clip has no readable picture. Frames and tiles are cached in memory.
 */
internal class FxThumbnails(private val context: Context, private val luts: LutLibrary) {
    private class Frame(val pixels: IntArray)

    private val frames = LruCache<String, Frame>(4)
    private val tiles = object : LruCache<String, ImageBitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    private val frameLock = Mutex()

    /** The tile for [id] ([NONE], [effect] or [look] ids) on [clip], whose picture is [media] (null: sample). */
    suspend fun tile(media: MediaRef?, clip: Clip, id: String): ImageBitmap? = withContext(Dispatchers.Default) {
        val midUs = (clip.sourceStartUs + clip.sourceEndUs) / 2
        val frameKey = media?.let { "${it.id}@${midUs / 1_000_000}" } ?: SAMPLE
        val key = "$frameKey|$id"
        tiles.get(key)?.let { return@withContext it }
        val src = frame(frameKey, media, midUs).pixels
        val px = runCatching {
            when {
                id.startsWith(FX) -> FxPreview.effect(src, SIZE, SIZE, EffectKind.valueOf(id.removePrefix(FX)))
                id.startsWith(PACK) -> packTile(src, id.removePrefix(PACK))
                id.startsWith(LUT) -> luts.load(id.removePrefix(LUT))?.let { FxPreview.look(src, it) }
                else -> src
            }
        }.getOrNull() ?: return@withContext null
        Bitmap.createBitmap(px, SIZE, SIZE, Bitmap.Config.ARGB_8888).asImageBitmap().also { tiles.put(key, it) }
    }

    /** The community effect [packId] drawn on [src] at strength 0.8, one second in; null when it cannot be drawn. */
    private fun packTile(src: IntArray, packId: String): IntArray? {
        val pack = ShaderPackStore.of(context).get(packId) ?: return null
        return ShaderRender.render(
            ShaderPackFormat.fragment(pack), src, SIZE, SIZE, 0.8f, 1f, pack.values(emptyList()), floatArrayOf(1f, 1f, 1f),
        ).pixels
    }

    /** A SIZE x SIZE center crop of the clip's middle frame, grabbed once for all tiles. */
    private suspend fun frame(key: String, media: MediaRef?, sourceUs: Long): Frame = frameLock.withLock {
        frames.get(key)?.let { return it }
        val grabbed = media?.let {
            withContext(Dispatchers.IO) { FrameGrabber.still(context, it, Uri.parse(it.bundledPath ?: it.originalUri), sourceUs, SIZE * 3) }
        }
        val pixels = grabbed?.let { bmp ->
            val side = minOf(bmp.width, bmp.height)
            val square = Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
            val small = Bitmap.createScaledBitmap(square, SIZE, SIZE, true)
            IntArray(SIZE * SIZE).also { small.getPixels(it, 0, SIZE, 0, 0, SIZE, SIZE) }
        } ?: FxPreview.sample(SIZE, SIZE)
        Frame(pixels).also { frames.put(key, it) }
    }

    companion object {
        const val SIZE = 112
        const val NONE = "none"
        private const val SAMPLE = "sample"
        private const val FX = "fx:"
        private const val LUT = "lut:"
        private const val PACK = "pack:"

        fun effect(kind: EffectKind) = "$FX${kind.name}"
        fun look(lutId: String) = "$LUT$lutId"
        fun pack(packId: String) = "$PACK$packId"
    }
}

/** One picker tile: the rendered sample with its name under it; [selected] draws an accent border. */
@Composable
internal fun FxTile(label: String, selected: Boolean, key: Any, onClick: () -> Unit, render: suspend () -> ImageBitmap?) {
    val image by produceState<ImageBitmap?>(null, key) { value = render() }
    val shape = RoundedCornerShape(8.dp)
    Column(Modifier.width(68.dp).clip(shape).clickable(onClick = onClick).padding(2.dp)) {
        Box(
            Modifier.size(64.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceVariant)
                .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape) else Modifier),
        ) {
            image?.let { Image(it, contentDescription = label, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        }
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(64.dp).padding(top = 2.dp),
        )
    }
}
