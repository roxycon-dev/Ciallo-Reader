package com.example.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class BookImportBatchTest {
    @Test fun continuesAfterFailureAndDeduplicatesSelections() = runBlocking {
        val processed = mutableListOf<Int>()
        val progress = mutableListOf<BookImportProgress>()
        val report = importBookBatch(listOf(1, 2, 1, 3), progress::add) { item, name ->
            name("book$item.txt")
            processed += item
            if (item == 2) error("文件损坏")
        }
        assertEquals(listOf(1, 2, 3), processed)
        assertEquals(2, report.succeeded)
        assertEquals(1, report.failed)
        assertTrue(report.message().contains("book2.txt：文件损坏"))
        assertEquals(BookImportProgress(3, 3, "book3.txt"), progress.last())
    }
    @Test fun retryListIncludesEvenFailuresBeyondTheFiveDisplayed() = runBlocking {
        val failed = mutableListOf<Int>()
        val first = importBookBatch((1..20).toList() + 2, {}, onFailure = { failed += it }) { item, _ ->
            if (item % 2 == 0) throw java.io.IOException()
        }
        assertEquals(5, first.failures.size)
        assertEquals((2..20 step 2).toList(), failed)
        val retry = importBookBatch(failed, {}) { _, _ -> }
        assertEquals(10, retry.succeeded)
        assertEquals(0, retry.failed)
    }

    @Test fun cancellationStopsRemainingImports() = runBlocking {
        val processed = mutableListOf<Int>()
        try {
            importBookBatch(listOf(1, 2, 3), {}) { item, _ ->
                processed += item
                if (item == 2) throw CancellationException("取消")
            }
            fail("Cancellation must propagate")
        } catch (_: CancellationException) { }
        assertEquals(listOf(1, 2), processed)
    }
    @Test fun emptySelectionDoesNothing() = runBlocking {
        val result = importBookBatch(emptyList<Int>(), { error("No progress expected") }) { _, _ -> error("No import expected") }
        assertEquals(BookImportReport(0, 0, emptyList()), result)
    }
    @Test fun allFailuresAreCountedButDetailsAreBounded() = runBlocking {
        val result = importBookBatch((1..20).toList(), {}) { _, _ -> error("拒绝读取") }
        assertEquals(20, result.failed)
        assertEquals(5, result.failures.size)
        assertTrue(result.message().contains("另有 15 本失败"))
    }

    @Test fun fastProgressIsBoundedAndAlwaysPublishesCompletion() {
        val updates = mutableListOf<BookImportProgress>()
        val post = importProgressPublisher({ 0L }) { updates.add(it) }
        for (i in 0..50) post(BookImportProgress(i, 50, "file$i"))
        org.junit.Assert.assertEquals(listOf(0, 50), updates.map { it.completed })
    }

    @Test fun preparedBatchBoundsConcurrencyAndIsolatesFailures() = runBlocking {
        val active = java.util.concurrent.atomic.AtomicInteger(0)
        val maxActive = java.util.concurrent.atomic.AtomicInteger(0)
        val closed = java.util.concurrent.atomic.AtomicInteger(0)
        val committed = mutableListOf<Int>()
        val items = (1..6).toList()
        val start = System.nanoTime()
        val report = importPreparedBatch(
            items = items,
            onProgress = {},
            prepare = { item, name ->
                name("b$item.txt")
                val now = active.incrementAndGet()
                maxActive.accumulateAndGet(now, ::maxOf)
                try {
                    kotlinx.coroutines.delay(80L)
                    if (item == 3) error("损坏文件")
                    item to java.io.Closeable { closed.incrementAndGet() }
                } finally {
                    active.decrementAndGet()
                }
                .let { (id, res) ->
                    object : java.io.Closeable {
                        val value = id
                        override fun close() = res.close()
                    }
                }
            },
            commit = { prepared -> committed += prepared.value },
        )
        val elapsedMs = (System.nanoTime() - start) / 1_000_000L
        assertTrue("Expected parallel overlap, maxActive=${maxActive.get()}", maxActive.get() in 2..importWorkerLimit)
        assertTrue("Expected faster than serial sum (480ms), got ${elapsedMs}ms", elapsedMs < 430L)
        assertEquals(listOf(1, 2, 4, 5, 6), committed)
        assertEquals(5, report.succeeded)
        assertEquals(1, report.failed)
        assertEquals(5, closed.get())
    }

    @Test fun preparedBatchClosesAllUnconsumedItemsOnCancellation() = runBlocking {
        val closed = java.util.concurrent.atomic.AtomicInteger(0)
        val created = java.util.concurrent.atomic.AtomicInteger(0)
        try {
            importPreparedBatch(
                items = (1..6).toList(),
                onProgress = {},
                prepare = { item, _ ->
                    created.incrementAndGet()
                    kotlinx.coroutines.delay(15L)
                    object : java.io.Closeable {
                        val value = item
                        override fun close() { closed.incrementAndGet() }
                    }
                },
                commit = { prepared ->
                    if (prepared.value == 1) throw CancellationException("取消批量导入")
                },
            )
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
        }
        assertEquals(created.get(), closed.get())
    }
}
