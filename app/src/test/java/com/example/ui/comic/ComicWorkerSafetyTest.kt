package com.example.ui.comic

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class ComicWorkerSafetyTest {
    @Test fun stripesCoverEachOddSizedRowExactlyOnceAndKeepOriginalFailures() {
        for (rows in listOf(1, 32, 175, 767, 768, 1641)) {
            val counts = AtomicIntegerArray(rows)
            ComicImagePipeline.parallelStripes(rows) { start, end ->
                for (y in start until end) counts.incrementAndGet(y)
            }
            for (y in 0 until rows) assertEquals(1, counts.get(y))
        }
        val failure = IllegalStateException("synthetic stripe failure")
        val caught = runCatching {
            ComicImagePipeline.parallelStripes(920) { y, _ -> if (y == 0) throw failure }
        }.exceptionOrNull()
        assertSame(failure, caught)
        val next = AtomicInteger()
        ComicImagePipeline.parallelStripes(3200) { start, end -> next.addAndGet(end - start) }
        assertEquals(3200, next.get())
    }

    @Test fun interruptedCallerCannotRecycleBuffersWhileAWorkerStillUsesThem() {
        val working = CountDownLatch(1)
        val release = CountDownLatch(1)
        val returned = CountDownLatch(1)
        val active = AtomicInteger()
        val afterReturn = AtomicInteger(-1)
        val result = AtomicReference<Throwable?>()
        val caller = thread(name = "test-image-owner", isDaemon = true) {
            try {
                ComicImagePipeline.parallelStripes(1024) { _, _ ->
                    active.incrementAndGet()
                    try {
                        working.countDown()
                        // A running native body may not respond to thread interruption.
                        while (release.count != 0L) {
                            try {
                                if (!release.await(5, TimeUnit.SECONDS)) error("fixture timed out")
                            } catch (_: InterruptedException) {
                                Thread.currentThread().interrupt()
                                if (Runtime.getRuntime().availableProcessors() == 1) throw InterruptedException()
                                Thread.interrupted()
                            }
                        }
                    } finally { active.decrementAndGet() }
                }
            } catch (error: Throwable) {
                result.set(error)
            } finally {
                afterReturn.set(active.get())
                returned.countDown()
            }
        }
        try {
            assertTrue(working.await(5, TimeUnit.SECONDS))
            caller.interrupt()
            if (Runtime.getRuntime().availableProcessors() > 1) {
                assertFalse("Returned while a worker was active", returned.await(100, TimeUnit.MILLISECONDS))
            }
        } finally { release.countDown() }
        assertTrue(returned.await(5, TimeUnit.SECONDS))
        assertTrue("Cancellation propagated: ${result.get()}", result.get() is InterruptedException)
        assertEquals(0, afterReturn.get())
        assertEquals(0, active.get())
    }
}
