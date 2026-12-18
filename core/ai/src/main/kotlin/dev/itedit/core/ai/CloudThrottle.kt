package dev.itedit.core.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Concurrency limiter and adaptive HTTP 429 exponential-backoff retry gate for cloud ASR calls.
 * Permits up to [maxConcurrent] in-flight requests and releases permits before sleeping on backoff.
 */
class CloudThrottle(
    maxConcurrent: Int = 2,
    private val maxRetries: Int = 3,
    private val baseBackoffMs: Long = 1_500L,
) {
    init {
        require(maxConcurrent > 0) { "maxConcurrent must be positive" }
        require(maxRetries >= 0) { "maxRetries must be non-negative" }
        require(baseBackoffMs >= 0L) { "baseBackoffMs must be non-negative" }
    }

    private val semaphore = Semaphore(maxConcurrent)

    suspend fun <T> run(
        isRateLimited: (Throwable) -> Boolean = Companion::isHttp429,
        block: suspend () -> T,
    ): T {
        var attempt = 0
        while (true) {
            try {
                return semaphore.withPermit { block() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (!isRateLimited(e) || attempt >= maxRetries) throw e
            }
            // Semaphore permit has already been released before waiting.
            val waitMs = baseBackoffMs * (1L shl attempt.coerceAtMost(20))
            attempt++
            if (waitMs > 0L) delay(waitMs)
        }
    }

    companion object {
        private val HTTP_429_CODE = Regex("""\b429\b""")

        /** True when [t] (or a cause in its chain) indicates an HTTP 429 / rate-limit response. */
        fun isHttp429(t: Throwable): Boolean {
            var cur: Throwable? = t
            var depth = 0
            while (cur != null && depth++ < 16) {
                val msg = cur.message?.lowercase().orEmpty()
                if (
                    HTTP_429_CODE.containsMatchIn(msg) ||
                    "rate limit" in msg ||
                    "too many requests" in msg ||
                    "free limit" in msg
                ) {
                    return true
                }
                cur = cur.cause
            }
            return false
        }
    }
}
