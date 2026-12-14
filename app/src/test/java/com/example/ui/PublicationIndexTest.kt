package com.example.ui

import com.example.data.*
import com.example.data.favorite.favoriteKey
import com.example.ui.reader.ListeningIdentity
import com.example.ui.reader.visibleListeningTarget
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class PublicationIndexTest {
    private val open = CategoryEntity(1, DEFAULT_CATEGORY)
    private val locked = CategoryEntity(2, "private", true)
    private val origin = ListeningOnlineBook("source", "id::opaque", "author", null)
    private val identity = ListeningIdentity(origin.key, "synthetic", origin)
    private val book = Book(id = 17, title = "synthetic", filePath = "fixture",
        category = locked.name, sourceId = origin.sourceId, comicId = origin.id)
    private val key = favoriteKey(origin.sourceId, origin.id)

    @Test fun unfilteredIndexCoversPendingDeletionAndUndoWithoutGuessingByTitle() {
        val protected = PublicationIndex.build(listOf(book), listOf(open, locked), emptyList())!!
        val ordinary = PublicationIndex.build(listOf(book.copy(category = open.name)), listOf(open), emptyList())
        val empty = PublicationIndex.build(emptyList(), listOf(open), emptyList())
        fun target(rows: List<Book>, index: PublicationIndex?) =
            visibleListeningTarget(identity, rows, index, true, false, false)
        assertNull(target(emptyList(), null))
        assertNull(target(emptyList(), protected)) // pending delete; UI already hid the copy
        assertNull(target(listOf(book), protected)) // undo
        assertFalse(protected.allowsOnline(key))
        assertTrue(protected.allowsOnline(key, setOf(locked.id)))
        assertFalse(protected.allowsOnline(key, emptySet())) // re-lock
        assertNotNull(target(emptyList(), ordinary))
        assertNotNull(target(emptyList(), empty))
        assertNull(visibleListeningTarget(identity, emptyList(), empty, true, true, false))
        assertNull(visibleListeningTarget(identity, emptyList(), empty, true, false, true))
        val duplicateWork = PublicationIndex.build(
            listOf(book, book.copy(id = 18, category = open.name)), listOf(open, locked), emptyList(),
        )
        assertNull(target(listOf(book.copy(id = 18)), duplicateWork))
        assertTrue(protected.allowsOnline(favoriteKey("other", origin.id)))
        assertTrue(protected.allowsOnline(favoriteKey(origin.sourceId, "id")))
    }

    @Test fun noReplayAfterLastSubscriberAndReloadWaitsForEverySource() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val rows = Channel<List<Book>>(Channel.UNLIMITED)
        val groups = Channel<List<CategoryEntity>>(Channel.UNLIMITED)
        val keys = Channel<List<String>>(Channel.UNLIMITED)
        val starts = AtomicInteger()
        val state = publicationIndexFlow(scope,
            flow { starts.incrementAndGet(); emit(rows.receive()); awaitCancellation() },
            flow { emit(groups.receive()); awaitCancellation() },
            flow { emit(keys.receive()); awaitCancellation() },
        )
        try {
            withTimeout(8_000) {
                assertNull(state.value)
                assertEquals(0, starts.get())
                val watch = scope.launch { state.collect() }
                groups.send(listOf(open))
                rows.send(emptyList())
                while (starts.get() == 0) delay(1)
                assertNull(state.value)
                keys.send(emptyList())
                assertTrue(state.filterNotNull().first().allowsOnline(key))
                watch.cancelAndJoin()
                // Never subscribe just to check reset: that would start a new upstream.
                while (state.value != null) delay(1)
                val next = scope.launch { state.collect() }
                while (starts.get() < 2) delay(1)
                assertNull(state.value)
                keys.send(listOf(key))
                groups.send(listOf(open, locked))
                rows.send(listOf(book))
                assertFalse(state.filterNotNull().first().allowsOnline(key))
                next.cancelAndJoin()
                while (state.value != null) delay(1)
                assertEquals(2, starts.get())
            }
        } finally {
            scope.cancel()
        }
    }
}
