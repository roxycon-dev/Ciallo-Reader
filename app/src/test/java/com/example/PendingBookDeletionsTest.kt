package com.example

import com.example.data.Book
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PendingBookDeletionsTest {

    private fun book(id: Int, title: String = "Book $id") = Book(
        id = id,
        title = title,
        filePath = "/tmp/book_$id.epub",
    )

    @Test
    fun deletedBookStaysHiddenAcrossReSubscriptionsAndCommitsAfterDelay() = runTest {
        val deletedIds = mutableListOf<Int>()
        val coordinator = PendingBookDeletions(
            scope = backgroundScope,
            delayMs = 10_500L,
            deleteBook = { deletedIds.add(it.id) },
        )

        coordinator.schedule(listOf(book(1)), "batch-1")
        assertEquals(setOf(1), coordinator.hiddenBookIds.first())

        // Simulate leaving shelf for reader and returning before timeout.
        advanceTimeBy(4_000L)
        runCurrent()
        assertEquals(emptyList<Int>(), deletedIds)
        assertEquals(setOf(1), coordinator.hiddenBookIds.first())

        // Advance past delay -> committed and unhidden.
        advanceTimeBy(6_500L)
        runCurrent()
        assertEquals(listOf(1), deletedIds)
        assertEquals(emptySet<Int>(), coordinator.hiddenBookIds.first())
    }

    @Test
    fun cancelBeforeTimeoutRestoresBookAndPreventsDelete() = runTest {
        val deletedIds = mutableListOf<Int>()
        val coordinator = PendingBookDeletions(
            scope = backgroundScope,
            delayMs = 10_500L,
            deleteBook = { deletedIds.add(it.id) },
        )

        coordinator.schedule(listOf(book(2)), "batch-2")
        assertEquals(setOf(2), coordinator.hiddenBookIds.first())

        assertTrue(coordinator.cancel("batch-2"))
        assertEquals(emptySet<Int>(), coordinator.hiddenBookIds.first())

        advanceTimeBy(15_000L)
        runCurrent()
        assertEquals(emptyList<Int>(), deletedIds)
        assertFalse(coordinator.cancel("batch-2"))
    }

    @Test
    fun commitAllNowKeepsIdsHiddenWhileInFlightAndDoesNotDoubleDelete() = runTest {
        val deletedIds = mutableListOf<Int>()
        val deleteStarted = CompletableDeferred<Unit>()
        val releaseDelete = CompletableDeferred<Unit>()
        val releaseAwaitRemoved = CompletableDeferred<Unit>()
        val coordinator = PendingBookDeletions(
            scope = backgroundScope,
            delayMs = 10_500L,
            deleteBook = {
                deletedIds.add(it.id)
                deleteStarted.complete(Unit)
                releaseDelete.await()
            },
            awaitRemoved = { releaseAwaitRemoved.await() },
        )

        coordinator.schedule(listOf(book(3)), "batch-3")
        assertEquals(setOf(3), coordinator.hiddenBookIds.first())

        coordinator.commitAllNow()
        runCurrent()
        deleteStarted.await()
        assertEquals(listOf(3), deletedIds)
        assertEquals(setOf(3), coordinator.hiddenBookIds.first())

        // Even after deleteBook finishes, ID remains hidden until awaitRemoved completes.
        releaseDelete.complete(Unit)
        runCurrent()
        assertEquals(setOf(3), coordinator.hiddenBookIds.first())

        releaseAwaitRemoved.complete(Unit)
        runCurrent()
        assertEquals(emptySet<Int>(), coordinator.hiddenBookIds.first())

        // Original timer expiration must not trigger a second delete.
        advanceTimeBy(15_000L)
        runCurrent()
        assertEquals(listOf(3), deletedIds)
    }

    @Test
    fun overlappingBatchesCancelAndCommitIndependently() = runTest {
        val deletedIds = mutableListOf<Int>()
        val coordinator = PendingBookDeletions(
            scope = backgroundScope,
            delayMs = 10_500L,
            deleteBook = { deletedIds.add(it.id) },
        )

        coordinator.schedule(listOf(book(10)), "t1")
        advanceTimeBy(2_000L)
        coordinator.schedule(listOf(book(20)), "t2")
        assertEquals(setOf(10, 20), coordinator.hiddenBookIds.first())

        assertTrue(coordinator.cancel("t2"))
        assertEquals(setOf(10), coordinator.hiddenBookIds.first())

        advanceTimeBy(8_500L)
        runCurrent()
        assertEquals(listOf(10), deletedIds)
        assertEquals(emptySet<Int>(), coordinator.hiddenBookIds.first())
    }
}
