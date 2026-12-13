package com.example.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderProgressBufferTest {
    private val book = Book(id = 3, title = "A", filePath = "a.txt", addedTime = 100, lastReadTime = 200)

    @Test fun reopeningBeforeRoomEmitsTheWriteUsesOnlyTheMostRecentPosition() = runTest {
        val saved = mutableListOf<ReaderProgressBuffer.Position>()
        val buffer = ReaderProgressBuffer(this, clock = { 300 }) { saved += it }
        buffer.submit(book, 1, 14, false, false)
        advanceTimeBy(240)
        buffer.submit(book, 2, 71, false, false)
        advanceTimeBy(399)
        assertTrue(saved.isEmpty())
        assertEquals(book.copy(currentChapterIndex = 2, scrollOffset = 71), buffer.restore(book))
        advanceTimeBy(2)
        assertEquals(listOf(71), saved.map { it.offset })
        assertEquals(71, buffer.restore(book).scrollOffset)
        val fresh = book.copy(lastReadTime = 301, scrollOffset = 98)
        assertSame(fresh, buffer.restore(fresh))
    }

    @Test fun pauseFlushesWithoutDebounceAndAnotherBookCannotCancelIt() = runTest {
        val saved = mutableListOf<ReaderProgressBuffer.Position>()
        val buffer = ReaderProgressBuffer(this) { saved += it }
        buffer.submit(book, 1, 20, false, false)
        buffer.submit(book, 1, 44, false, true)
        buffer.submit(book, 1, 44, false, false)
        val other = book.copy(id = 8, filePath = "b.txt")
        buffer.submit(other, 1, 30, false, false)
        runCurrent()
        assertEquals(listOf(44), saved.map { it.offset })
        advanceTimeBy(401)
        assertEquals(listOf(3, 8), saved.map { it.bookId })
        assertEquals(30, buffer.restore(other).scrollOffset)
    }

    @Test fun restoreOrReplacingAFileInvalidatesInFlightPositions() = runTest {
        var generation = 2L
        val saved = mutableListOf<ReaderProgressBuffer.Position>()
        val buffer = ReaderProgressBuffer(this, epoch = { generation }) { saved += it }
        buffer.submit(book, 4, 55, false, false)
        val otherFile = book.copy(filePath = "new.txt")
        assertSame(otherFile, buffer.restore(otherFile))
        val replacement = book.copy(addedTime = 9999)
        assertSame(replacement, buffer.restore(replacement))
        generation++
        assertSame(book, buffer.restore(book))
        advanceTimeBy(500)
        assertTrue(saved.isEmpty())
    }

    @Test fun backwardChapterSentinelCannotOverwriteValidProgressAndFinishedIsSticky() = runTest {
        val saved = mutableListOf<ReaderProgressBuffer.Position>()
        val buffer = ReaderProgressBuffer(this) { saved += it }
        buffer.submit(book, 5, 180, true, false)
        buffer.submit(book, 4, Int.MAX_VALUE, false, true)
        buffer.submit(book, -1, 10, false, true)
        buffer.submit(book, 0, -1, false, true)
        runCurrent()
        assertEquals(180, saved.single().offset)
        buffer.submit(book, 2, 91, false, true)
        runCurrent()
        assertTrue(saved.last().finished)
        assertEquals(91, saved.last().offset)
    }
}
