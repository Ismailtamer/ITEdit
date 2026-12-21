package dev.itedit.feature.editor

import android.content.Intent
import android.net.Uri
import android.os.Build
import dev.itedit.core.ai.LinkPlugins
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What other apps send to ITEdit through the Android share sheet: files (from Canva, Adobe Express, a gallery...)
 * are imported into the open project, or start a new one; a shared web link opens the link downloader.
 */
object IncomingShare {
    data class Item(val link: String?, val uris: List<Uri>)

    private val _pending = MutableStateFlow<Item?>(null)
    val pending: StateFlow<Item?> = _pending

    /** Call with the launch intent (first start) and from `onNewIntent`. Ignores anything that is not a share. */
    fun handle(intent: Intent?) {
        intent ?: return
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(stream(intent))
            Intent.ACTION_SEND_MULTIPLE -> streams(intent)
            else -> return
        }
        val link = LinkPlugins.extractLink(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty())
        if (uris.isNotEmpty() || link != null) _pending.value = Item(link, uris)
    }

    fun consume() { _pending.value = null }

    @Suppress("DEPRECATION")
    private fun stream(i: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableExtra(Intent.EXTRA_STREAM)

    @Suppress("DEPRECATION")
    private fun streams(i: Intent): List<Uri> =
        (if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)).orEmpty()
}
