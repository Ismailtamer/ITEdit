package dev.itedit.core.media

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.PickerTab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One row of the in-app gallery. [durationUs] is 0 for images. */
data class GalleryItem(
    val uri: Uri,
    val name: String,
    val durationUs: Long,
    val sizeBytes: Long,
    val folder: String,
    /** Audio artist, when MediaStore knows it. */
    val artist: String? = null,
) {
    val key: String get() = uri.toString()
}

/** How much of the phone's media the app may list for a tab. */
enum class GalleryAccess { FULL, PARTIAL, NONE }

/**
 * Lists the phone's photos, videos and music straight from MediaStore, newest first, for the in-app picker.
 * Needs READ_MEDIA_IMAGES / _VIDEO / _AUDIO on Android 13+ (READ_EXTERNAL_STORAGE before). On Android 14+ the
 * user may grant only selected photos and videos ([GalleryAccess.PARTIAL]); MediaStore then returns just those.
 */
class MediaStoreGallery(context: Context) {
    private val context = context.applicationContext
    private val thumbs = object : LruCache<String, Bitmap>(THUMB_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /**
     * True when [uri] is a MediaStore collection item that stays readable after a restart because the app holds
     * full media access for its kind. Partial ("selected photos") access can be changed by the user, and
     * picker URIs are temporary, so those return false and get copied into the project.
     */
    fun keepsAccess(uri: Uri, kind: MediaKind): Boolean {
        if (uri.authority != MediaStore.AUTHORITY) return false
        if (uri.pathSegments.firstOrNull() !in setOf(MediaStore.VOLUME_EXTERNAL, MediaStore.VOLUME_EXTERNAL_PRIMARY)) return false
        val tab = when (kind) {
            MediaKind.VIDEO -> PickerTab.VIDEOS
            MediaKind.IMAGE -> PickerTab.IMAGES
            MediaKind.AUDIO -> PickerTab.AUDIO
        }
        return access(tab) == GalleryAccess.FULL
    }

    fun access(tab: PickerTab): GalleryAccess {
        if (tab == PickerTab.FILES) return GalleryAccess.FULL
        val full = when {
            Build.VERSION.SDK_INT < 33 -> Manifest.permission.READ_EXTERNAL_STORAGE
            tab == PickerTab.AUDIO -> Manifest.permission.READ_MEDIA_AUDIO
            tab == PickerTab.IMAGES -> Manifest.permission.READ_MEDIA_IMAGES
            else -> Manifest.permission.READ_MEDIA_VIDEO
        }
        if (granted(full)) return GalleryAccess.FULL
        if (Build.VERSION.SDK_INT >= 34 && tab != PickerTab.AUDIO &&
            granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        ) return GalleryAccess.PARTIAL
        return GalleryAccess.NONE
    }

    /** Items of [tab] added to the phone's media at or after [sinceSec] (epoch seconds), newest first. */
    suspend fun loadSince(tab: PickerTab, sinceSec: Long): List<GalleryItem> = load(tab, sinceSec)

    suspend fun load(tab: PickerTab, sinceSec: Long? = null): List<GalleryItem> = withContext(Dispatchers.IO) {
        val collection = when (tab) {
            PickerTab.VIDEOS -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            PickerTab.IMAGES -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            PickerTab.AUDIO -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            PickerTab.FILES -> return@withContext emptyList()
        }
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            if (tab == PickerTab.AUDIO) MediaStore.Audio.AudioColumns.ARTIST else MediaStore.MediaColumns.MIME_TYPE,
        )
        val sort = "${if (sinceSec != null) MediaStore.MediaColumns.DATE_ADDED else MediaStore.MediaColumns.DATE_MODIFIED} DESC"
        runCatching {
            val where = sinceSec?.let { "${MediaStore.MediaColumns.DATE_ADDED} >= ?" }
            val args = sinceSec?.let { arrayOf(it.toString()) }
            context.contentResolver.query(collection, projection, where, args, sort)?.use { c ->
                buildList {
                    while (c.moveToNext()) {
                        add(
                            GalleryItem(
                                uri = ContentUris.withAppendedId(collection, c.getLong(0)),
                                name = c.getString(1) ?: "",
                                durationUs = if (c.isNull(2)) 0 else c.getLong(2) * 1_000,
                                sizeBytes = if (c.isNull(3)) -1 else c.getLong(3),
                                folder = c.getString(4) ?: "",
                                artist = if (tab == PickerTab.AUDIO) c.getString(5)?.takeUnless { it == UNKNOWN } else null,
                            ),
                        )
                    }
                }
            }
        }.getOrNull() ?: emptyList()
    }

    /** Cached thumbnail, or null when there is none (e.g. audio without cover art). */
    suspend fun thumbnail(item: GalleryItem, px: Int): Bitmap? {
        thumbs.get(item.key)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.loadThumbnail(item.uri, Size(px, px), null) }.getOrNull()
                ?.also { thumbs.put(item.key, it) }
        }
    }

    private fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    companion object {
        private const val THUMB_CACHE_BYTES = 24 * 1024 * 1024
        private const val UNKNOWN = "<unknown>"

        /** Runtime permissions to request for a tab (Android 14+ adds partial "selected photos" access). */
        fun permissionsFor(tab: PickerTab): Array<String> = when {
            tab == PickerTab.FILES -> emptyArray()
            Build.VERSION.SDK_INT < 33 -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            tab == PickerTab.AUDIO -> arrayOf(Manifest.permission.READ_MEDIA_AUDIO)
            Build.VERSION.SDK_INT >= 34 -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            )
            else -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        }
    }
}
