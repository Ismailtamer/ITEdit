package dev.itedit.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.MediaRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap

/** Process-wide weak registry so [android.app.Application.onTrimMemory] can trim live thumbnail caches safely. */
object ThumbnailCacheRegistry {
    private val caches = ConcurrentHashMap.newKeySet<WeakReference<ThumbnailCache>>()

    internal fun register(cache: ThumbnailCache) {
        caches.removeIf { it.get() == null }
        caches.add(WeakReference(cache))
    }

    internal fun unregister(cache: ThumbnailCache) {
        caches.removeIf { it.get() == null || it.get() === cache }
    }

    fun trim(aggressive: Boolean) {
        caches.removeIf { ref ->
            val c = ref.get()
            if (c == null) true else { c.trim(aggressive); false }
        }
    }
}

/**
 * Small timeline thumbnails, keyed by media and a 1-second bucket of source time. [get] never blocks:
 * it returns null and loads in the background, then calls [onLoaded] on the main thread so the timeline redraws.
 */
class ThumbnailCache(context: Context, private val heightPx: Int, private val onLoaded: () -> Unit) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val failed = ConcurrentHashMap.newKeySet<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val permits = Semaphore(2)
    private val retrieverLocks = ConcurrentHashMap<String, Any>()
    private val retrievers = object : LruCache<String, MediaMetadataRetriever>(MAX_RETRIEVERS) {
        override fun entryRemoved(evicted: Boolean, key: String, oldValue: MediaMetadataRetriever, newValue: MediaMetadataRetriever?) {
            runCatching { oldValue.release() }
        }
    }

    init {
        ThumbnailCacheRegistry.register(this)
    }

    fun get(media: MediaRef, sourceTimeUs: Long): Bitmap? {
        val bucket = if (media.kind == MediaKind.IMAGE) 0 else sourceTimeUs / 1_000_000
        val key = "${media.id}@$bucket"
        cache.get(key)?.let { return it }
        if (key !in failed && inFlight.add(key)) {
            scope.launch {
                val bitmap = try {
                    permits.withPermit { runCatching { load(media, bucket * 1_000_000) }.getOrNull() }
                } finally {
                    inFlight.remove(key)
                }
                if (bitmap != null) {
                    if (scope.isActive) {
                        cache.put(key, bitmap)
                        mainHandler.post { if (scope.isActive) onLoaded() }
                    } else {
                        bitmap.recycle()
                    }
                } else if (scope.isActive) {
                    // Redraw only on success, otherwise a broken file would trigger an endless reload loop.
                    failed.add(key)
                }
            }
        }
        return null
    }

    fun release() {
        ThumbnailCacheRegistry.unregister(this)
        scope.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        cache.evictAll()
        synchronized(retrievers) { retrievers.evictAll() }
        retrieverLocks.clear()
    }

    /** Releases cached thumbnails under OS memory pressure without tearing down the cache. */
    fun trim(aggressive: Boolean) {
        if (aggressive) {
            cache.evictAll()
            synchronized(retrievers) { retrievers.evictAll() }
        } else {
            cache.trimToSize(cache.maxSize() / 2)
        }
    }

    /**
     * The closest already-loaded frame of [media] within a few seconds of [sourceTimeUs], without loading anything.
     * The timeline draws it while the exact frame loads, so fast scrolling shows pictures instead of gaps.
     */
    fun nearest(media: MediaRef, sourceTimeUs: Long): Bitmap? {
        val bucket = if (media.kind == MediaKind.IMAGE) 0 else sourceTimeUs / 1_000_000
        for (d in 1..NEAREST_RANGE) {
            cache.get("${media.id}@${bucket - d}")?.let { return it }
            cache.get("${media.id}@${bucket + d}")?.let { return it }
        }
        return null
    }

    private fun load(media: MediaRef, timeUs: Long): Bitmap? {
        val uri = Uri.parse(media.bundledPath ?: media.originalUri)
        if (media.kind == MediaKind.IMAGE) {
            val opts = BitmapFactory.Options().apply {
                inSampleSize = ((media.height.takeIf { it > 0 } ?: heightPx) / heightPx).coerceAtLeast(1)
            }
            return appContext.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }
        val key = uri.toString()
        val lock = retrieverLocks.getOrPut(key) { Any() }
        return synchronized(lock) {
            val retriever = synchronized(retrievers) { retrievers.get(key) } ?: MediaMetadataRetriever().also { r ->
                try {
                    r.setDataSource(appContext, uri)
                    synchronized(retrievers) { retrievers.put(key, r) }
                } catch (e: Exception) {
                    runCatching { r.release() }
                    throw e
                }
            }
            try {
                // The frame keeps its own shape (rotation applied) inside a square box sized so its short side is
                // about [heightPx]; the timeline center-crops it into square tiles.
                val long = maxOf(media.width, media.height)
                val short = minOf(media.width, media.height)
                val box = if (short > 0) (heightPx.toLong() * long / short).toInt() else heightPx
                retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, box, box)
            } catch (e: Exception) {
                synchronized(retrievers) {
                    if (retrievers.get(key) === retriever) retrievers.remove(key)
                }
                null
            }
        }
    }

    private companion object {
        const val NEAREST_RANGE = 4
        const val MAX_RETRIEVERS = 4
    }
}
