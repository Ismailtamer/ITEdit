package dev.itedit.core.whisper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class WhisperHandleLockTest {

    @Test
    fun abortAfterCloseIsNoOp() {
        var aborted = 0
        var freed = 0
        val gate = NativeHandleGate(42L, onAbort = { aborted++ }, onFree = { freed++ })
        gate.close()
        gate.abort()
        assertEquals(0, aborted)
        assertEquals(1, freed)
    }

    @Test
    fun closeIsIdempotent() {
        val freed = mutableListOf<Long>()
        val gate = NativeHandleGate(99L, onAbort = {}, onFree = { freed += it })
        gate.close()
        gate.close()
        gate.close()
        assertEquals(listOf(99L), freed)
    }

    @Test
    fun withHandleThrowsAfterClose() {
        val gate = NativeHandleGate(7L, onAbort = {}, onFree = {})
        assertEquals("ok", gate.withHandle { h ->
            assertEquals(7L, h)
            "ok"
        })
        gate.close()
        try {
            gate.withHandle { "unreachable" }
            fail("Expected IllegalStateException")
        } catch (e: IllegalStateException) {
            assertEquals("Model is closed", e.message)
        }
    }

    @Test
    fun abortRunsConcurrentlyWithHandleAndCloseWaitsForHandle() {
        val inHandle = CountDownLatch(1)
        val abortObserved = CountDownLatch(1)
        val workerSawAbort = AtomicBoolean(false)
        val freed = AtomicBoolean(false)
        val freedWhileInHandle = AtomicBoolean(false)
        val gate = NativeHandleGate(
            initialHandle = 123L,
            onAbort = {
                if (freed.get()) freedWhileInHandle.set(true)
                abortObserved.countDown()
            },
            onFree = { freed.set(true) },
        )

        val worker = Thread {
            gate.withHandle {
                inHandle.countDown()
                workerSawAbort.set(abortObserved.await(5, TimeUnit.SECONDS))
                // Give close() time to block on writeLock before we exit withHandle().
                Thread.sleep(30)
                if (freed.get()) freedWhileInHandle.set(true)
            }
        }
        worker.start()
        assertTrue(inHandle.await(5, TimeUnit.SECONDS))

        // abort() must succeed while worker holds readLock.
        gate.abort()
        assertTrue(abortObserved.await(5, TimeUnit.SECONDS))

        // close() must wait for worker to exit withHandle() before calling onFree().
        val closer = Thread { gate.close() }
        closer.start()
        worker.join(5_000)
        closer.join(5_000)
        assertFalse(worker.isAlive)
        assertFalse(closer.isAlive)
        assertTrue("abort() must run concurrently with withHandle()", workerSawAbort.get())
        assertFalse("onFree ran while withHandle was active", freedWhileInHandle.get())
        assertTrue(freed.get())
    }

    @Test
    fun concurrentAbortRacingCloseNeverSeesFreedHandle() {
        val uafDetected = AtomicBoolean(false)
        val doubleFreeDetected = AtomicBoolean(false)

        repeat(200) {
            val freed = AtomicBoolean(false)
            val freeCount = AtomicInteger(0)
            val gate = NativeHandleGate(
                initialHandle = 1L,
                onAbort = {
                    if (freed.get()) uafDetected.set(true)
                },
                onFree = {
                    if (freeCount.incrementAndGet() > 1) doubleFreeDetected.set(true)
                    freed.set(true)
                },
            )
            val start = CountDownLatch(1)
            val threads = List(4) { i ->
                Thread {
                    start.await()
                    if (i == 0) {
                        gate.close()
                    } else {
                        repeat(50) { gate.abort() }
                    }
                }
            }
            threads.forEach { it.start() }
            start.countDown()
            threads.forEach {
                it.join(5_000)
                assertFalse("Thread hung", it.isAlive)
            }
            assertEquals(1, freeCount.get())
        }
        assertFalse("abort() observed a freed handle", uafDetected.get())
        assertFalse("onFree() was called more than once", doubleFreeDetected.get())
    }
}
