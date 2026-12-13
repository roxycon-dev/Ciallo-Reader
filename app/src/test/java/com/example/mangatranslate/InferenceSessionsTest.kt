package com.example.mangatranslate

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class InferenceSessionsTest {
    @Test fun releasingThePreviousReaderNeverClosesANewerReadersModel() {
        val events = mutableListOf<String>()
        val sessions = InferenceSessions { events += "global" }
        val first = sessions.Reader { events += "old" }
        val second = sessions.Reader { events += "new" }
        assertTrue(first.borrow(first.ticket()))
        first.giveBack()
        val old = first.retire()
        assertTrue(second.borrow(second.ticket()))
        first.finishRetirement(old)
        assertEquals(listOf("old"), events)
        second.giveBack()
        second.finishRetirement(second.retire())
        first.finishRetirement(old)
        assertEquals(listOf("old", "new", "global"), events)
    }

    @Test fun rapidToggleInvalidatesOldJobsAndDoesNotDoubleRelease() {
        val releases = AtomicInteger()
        val reader = InferenceSessions { releases.incrementAndGet() }.Reader {}
        val previous = reader.ticket()
        assertTrue(reader.borrow(previous))
        val pending = reader.retire()
        assertFalse(reader.borrow(previous))
        assertTrue(reader.borrow(reader.ticket()))
        reader.finishRetirement(pending)
        reader.giveBack()
        reader.giveBack()
        assertEquals(0, releases.get())
        val last = reader.retire()
        reader.finishRetirement(pending)
        reader.finishRetirement(last)
        reader.finishRetirement(last)
        assertEquals(1, releases.get())
    }

    @Test fun cleanupWaitsForTheActualLastBorrowerIncludingExceptions() {
        val active = AtomicInteger()
        val local = AtomicInteger()
        val closed = AtomicInteger()
        val sessions = InferenceSessions { assertEquals(0, active.get()); closed.incrementAndGet() }
        val reader = sessions.Reader { local.incrementAndGet() }
        val pool = Executors.newFixedThreadPool(3)
        val borrowed = CountDownLatch(3)
        val finish = CountDownLatch(1)
        val ticket = reader.ticket()
        try {
            val workers = (1..3).map { index ->
                pool.submit {
                    assertTrue(reader.borrow(ticket))
                    active.incrementAndGet()
                    try {
                        borrowed.countDown()
                        assertTrue(finish.await(5, TimeUnit.SECONDS))
                        if (index == 2) throw java.io.IOException("synthetic")
                    } catch (_: java.io.IOException) {
                        assertEquals(2, index)
                    } finally {
                        active.decrementAndGet()
                        reader.giveBack()
                    }
                }
            }
            assertTrue(borrowed.await(5, TimeUnit.SECONDS))
            reader.finishRetirement(reader.retire())
            assertEquals(0, closed.get())
            finish.countDown()
            workers.forEach { it.get(5, TimeUnit.SECONDS) }
            assertEquals(1, closed.get())
            assertEquals(1, local.get())
        } finally {
            finish.countDown()
            pool.shutdownNow()
        }
    }
}
