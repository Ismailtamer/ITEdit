package dev.itedit.feature.editor

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Process-wide gate ensuring only one heavy foreground job (export, auto-captions, clip processing,
 * proxy generation, or backup) holds CPU/GPU/MediaCodec/FFmpeg resources at a time.
 */
internal object HeavyJobGate {

    private val mutex = Mutex()
    private val _activeKind = MutableStateFlow<String?>(null)
    val activeKind: StateFlow<String?> = _activeKind.asStateFlow()

    /** Hook invoked before acquiring the lock when [withExclusive] is called with `yieldProxy = true`. */
    @Volatile internal var yieldProxyAction: () -> Unit = { ProxyManager.yieldToExport() }

    suspend fun <T> withExclusive(
        kind: String,
        yieldProxy: Boolean = true,
        block: suspend () -> T,
    ): T {
        if (yieldProxy) yieldProxyAction()
        return mutex.withLock {
            _activeKind.value = kind
            try {
                block()
            } finally {
                _activeKind.value = null
            }
        }
    }
}
