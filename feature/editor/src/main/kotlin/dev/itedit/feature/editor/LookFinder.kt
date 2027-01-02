package dev.itedit.feature.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import dev.itedit.core.ai.LookSpecAi
import dev.itedit.core.ai.UrlConnectionTransport
import dev.itedit.core.project.ClipPreset
import dev.itedit.core.project.PopularLooks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * The Update button of Popular templates: turns a video (downloaded from a link or picked) into a look. Frames are
 * measured on the phone ([PopularLooks.fromStats], no key needed); with a Gemini key the frames are also described
 * and checked against ITEdit's effects ([PopularLooks.fromSpec]), and anything ITEdit cannot do comes back in [Result.missing].
 */
internal object LookFinder {
    /** Timing of the reference video: scene lengths (cuts) and, when its music has a steady beat, the beats. */
    class Timing(val sceneLengthsUs: List<Long>, val beatsUs: List<Long>, val bpm: Float?)

    class Result(val preset: ClipPreset, val missing: List<String>, val usedAi: Boolean, val timing: Timing? = null)

    /** Cuts and beats of the first minute of [uri], measured on the phone (no network). Null if it can't be read. */
    suspend fun timing(context: Context, uri: Uri): Timing? = withContext(Dispatchers.Default) {
        runCatching {
            val r = MediaMetadataRetriever()
            val ms = try { r.setDataSource(context, uri); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L } finally { r.release() }
            if (ms <= 0) return@runCatching null
            val toUs = minOf(ms, 60_000L) * 1000L
            val sigs = dev.itedit.core.media.SceneScanner.scan(context, uri, 0L, toUs)
            val scenes = dev.itedit.core.project.SceneChanges.analyze(sigs).scenes.map { it.endUs - it.startUs }
            val ref = dev.itedit.core.project.MediaRef(
                "reference", dev.itedit.core.project.MediaKind.VIDEO, "reference", originalUri = uri.toString(), bundledPath = null,
                sizeBytes = ms, durationUs = ms * 1000L, width = 0, height = 0,
            )
            val cache = dev.itedit.core.media.WaveformCache(context) {}
            var wf: dev.itedit.core.project.Waveform? = null
            try {
                for (i in 0 until 40) {
                    wf = cache.get(ref)
                    if (wf != null) break
                    kotlinx.coroutines.delay(500)
                }
            } finally { cache.release() }
            val beats = wf?.let { dev.itedit.core.project.Beats.detect(it, 0L, toUs) }
            Timing(scenes, beats?.beatsUs.orEmpty(), beats?.bpm)
        }.getOrNull()
    }

    suspend fun analyse(context: Context, uri: Uri, name: String): Result = withContext(Dispatchers.IO) {
        val r = MediaMetadataRetriever()
        val frames = try {
            r.setDataSource(context, uri)
            val ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (ms <= 0) error("Couldn't read that video")
            (0 until FRAMES).mapNotNull { i ->
                r.getFrameAtTime((ms * 1000L) * (2 * i + 1) / (2 * FRAMES), MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?.let { Bitmap.createScaledBitmap(it, SIDE, SIDE * it.height / it.width.coerceAtLeast(1), true) }
            } to ms
        } finally {
            r.release()
        }
        val (bitmaps, ms) = frames
        if (bitmaps.isEmpty()) error("Couldn't read frames from that video")
        // Rough cuts per minute: sample frames that differ a lot from the previous one (a lower bound).
        val means = bitmaps.map { mean(it) }
        val jumps = means.zipWithNext().count { (a, b) -> kotlin.math.abs(a - b) > 0.25f }
        val stats = measure(bitmaps, cutsPerMinute = jumps * 60_000f / ms.coerceAtLeast(1_000L))
        val local = PopularLooks.fromStats(name, stats)
        val configs = AiSettingsStore(context).configs()
        if (configs.none { it.apiKey.isNotBlank() && it.provider == dev.itedit.core.ai.AiProvider.GEMINI }) return@withContext Result(local, emptyList(), false)
        val jpegs = bitmaps.map { b -> ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 70, it) }.toByteArray() }
        val text = runCatching { LookSpecAi.describe(UrlConnectionTransport(), configs, jpegs) }.getOrNull()
        val ai = text?.let(PopularLooks::fromSpec)
        if (ai == null) Result(local, emptyList(), false)
        else Result(ai.copy(name = if (name.isBlank()) ai.name else PopularLooks.PREFIX + name.trim().removePrefix(PopularLooks.PREFIX).take(40)), PopularLooks.missing(text), true)
    }

    private fun mean(b: Bitmap): Float {
        var sum = 0f
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        px.forEach { sum += (Color.red(it) + Color.green(it) + Color.blue(it)) / 765f }
        return sum / px.size
    }

    private fun measure(bitmaps: List<Bitmap>, cutsPerMinute: Float): PopularLooks.FrameStats {
        var sat = 0f; var lum = 0f; var warm = 0f; var centre = 0f; var edge = 0f
        var n = 0; var nc = 0; var ne = 0
        val lums = ArrayList<Float>()
        for (b in bitmaps) {
            val w = b.width; val h = b.height
            val px = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
            for (y in 0 until h) for (x in 0 until w) {
                val c = px[y * w + x]
                val r = Color.red(c) / 255f; val g = Color.green(c) / 255f; val bl = Color.blue(c) / 255f
                val mx = maxOf(r, g, bl); val mn = minOf(r, g, bl)
                val l = (r + g + bl) / 3f
                sat += if (mx == 0f) 0f else (mx - mn) / mx
                lum += l; warm += r - bl; n++; lums += l
                val inner = x in w / 4 until 3 * w / 4 && y in h / 4 until 3 * h / 4
                if (inner) { centre += l; nc++ } else { edge += l; ne++ }
            }
        }
        val meanL = lum / n
        val sd = kotlin.math.sqrt(lums.sumOf { ((it - meanL) * (it - meanL)).toDouble() } / n).toFloat()
        return PopularLooks.FrameStats(sat / n, sd, meanL, warm / n, centre / nc.coerceAtLeast(1) - edge / ne.coerceAtLeast(1), cutsPerMinute)
    }

    private const val FRAMES = 8
    private const val SIDE = 96
}
