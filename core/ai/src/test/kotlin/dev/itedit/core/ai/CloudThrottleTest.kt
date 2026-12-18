package dev.itedit.core.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CloudThrottleTest {

    @Test
    fun retriesHttp429UpToMaxRetriesAndSucceeds() = runTest {
        val throttle = CloudThrottle(maxConcurrent = 2, maxRetries = 3, baseBackoffMs = 10L)
        var attempts = 0
        val out = throttle.run {
            if (++attempts < 4) throw IllegalStateException("HTTP 429 rate limit")
            "ok"
        }
        assertEquals("ok", out)
        assertEquals(4, attempts)

        // Exceeding maxRetries rethrows the rate-limit error after 1 + maxRetries attempts.
        var failAttempts = 0
        assertFailsWith<IllegalStateException> {
            throttle.run {
                failAttempts++
                throw IllegalStateException("Too Many Requests")
            }
        }
        assertEquals(4, failAttempts)

        assertTrue(CloudThrottle.isHttp429(IllegalStateException("HTTP 429")))
        assertTrue(CloudThrottle.isHttp429(IllegalStateException("Rate Limit exceeded")))
        assertTrue(CloudThrottle.isHttp429(IllegalStateException("too many requests")))
        assertTrue(CloudThrottle.isHttp429(IllegalStateException("Groq: free limit reached, try again later")))
        assertTrue(CloudThrottle.isHttp429(RuntimeException("outer", IllegalStateException("status 429"))))
        assertFalse(CloudThrottle.isHttp429(IllegalStateException("HTTP 500 service error")))
        assertFalse(CloudThrottle.isHttp429(IllegalStateException("key rejected")))
    }

    @Test
    fun doesNotRetryNonRateLimitErrors() = runTest {
        val throttle = CloudThrottle(maxConcurrent = 2, maxRetries = 3, baseBackoffMs = 10L)
        var attempts = 0
        val err = assertFailsWith<IllegalStateException> {
            throttle.run {
                attempts++
                throw IllegalStateException("key rejected")
            }
        }
        assertEquals("key rejected", err.message)
        assertEquals(1, attempts)
    }

    @Test
    fun respectsMaxConcurrentLimit() = runTest {
        val throttle = CloudThrottle(maxConcurrent = 2, maxRetries = 1, baseBackoffMs = 10L)
        val active = AtomicInteger(0)
        val peak = AtomicInteger(0)
        val results = (1..6).map { index ->
            async {
                throttle.run {
                    val now = active.incrementAndGet()
                    peak.updateAndGet { prev -> maxOf(prev, now) }
                    try {
                        delay(50L)
                        index
                    } finally {
                        active.decrementAndGet()
                    }
                }
            }
        }.awaitAll()
        assertEquals(listOf(1, 2, 3, 4, 5, 6), results)
        assertEquals(2, peak.get())
        assertEquals(0, active.get())
    }

    @Test
    fun rethrowsCancellationExceptionImmediately() = runTest {
        val throttle = CloudThrottle(maxConcurrent = 2, maxRetries = 3, baseBackoffMs = 10L)
        var attempts = 0
        assertFailsWith<CancellationException> {
            throttle.run(isRateLimited = { true }) {
                attempts++
                throw CancellationException("cancelled")
            }
        }
        assertEquals(1, attempts)
    }
}
