package com.example.data.listening

import org.junit.Assert.*
import org.junit.Test

import com.example.data.ListeningChapter
import com.example.data.spokenParagraphs

class StopUndoTest {
    @Test fun recoversTheLatestStopWithinTenSeconds() {
        val chapter = ListeningChapter("book", "one", "Book", "One", spokenParagraphs("First.\nSecond. Third."))
        var now = 200L
        val undo = StopUndo { now }
        val first = StoppedSnapshot(chapter, 0, 0, null, SleepTimerState(), now)
        undo.record(first)
        now = 10_100
        assertEquals(first, undo.consume())
        assertNull(undo.consume())
        assertTrue(first.validAt(10_100))
        assertFalse(first.validAt(10_300))
        undo.record(first)
        val second = first.copy(paragraph = 1, chunkStart = 7, savedAt = 10_200)
        undo.record(second)
        now = 20_100
        assertEquals(second, undo.consume())
        undo.record(second)
        now = 20_300
        assertNull(undo.consume())
        assertTrue(second.validAt(20_100))
        assertFalse(second.validAt(20_300))
        assertSame(chapter, second.chapter)
        assertEquals(1, second.paragraph)
        assertEquals(7, second.chunkStart)
    }
}
