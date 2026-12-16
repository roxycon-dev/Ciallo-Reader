package com.example

import com.example.data.Book
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Coordinates delayed soft-deletions for bookshelf books at ViewModel scope so
 * navigating away from the shelf and back never restores deleted items.
 */
internal class PendingBookDeletions(
    private val scope: CoroutineScope,
    private val delayMs: Long = 10_500L,
    private val deleteBook: suspend (Book) -> Unit,
    private val awaitRemoved: suspend (Set<Int>) -> Unit = {},
) {
    private val lock = Any()
    private val pendingBatches = MutableStateFlow<Map<String, List<Book>>>(emptyMap())
    private val committingBatches = MutableStateFlow<Map<String, Set<Int>>>(emptyMap())
    private val scheduledJobs = mutableMapOf<String, Job>()

    private fun hidden(pending: Map<String, List<Book>>, committing: Map<String, Set<Int>>) =
        buildSet {
            pending.values.forEach { list -> list.forEach { add(it.id) } }
            committing.values.forEach { addAll(it) }
        }

    val hiddenBookIds: Flow<Set<Int>> = combine(pendingBatches, committingBatches, ::hidden)
        .distinctUntilChanged()

    /** A write cannot rely on a collected UI projection catching up with this batch. */
    fun hiddenSnapshot(): Set<Int> = synchronized(lock) { hidden(pendingBatches.value, committingBatches.value) }

    fun schedule(books: List<Book>, token: String) {
        if (books.isEmpty()) return
        synchronized(lock) {
            scheduledJobs.remove(token)?.cancel()
            pendingBatches.value = pendingBatches.value + (token to books)
            scheduledJobs[token] = scope.launch {
                delay(delayMs)
                commitInternal(token)
            }
        }
    }

    fun cancel(token: String): Boolean = synchronized(lock) {
        if (token !in pendingBatches.value) return@synchronized false
        pendingBatches.value = pendingBatches.value - token
        scheduledJobs.remove(token)?.cancel()
        true
    }

    fun commitNow(token: String) {
        val shouldLaunch = synchronized(lock) {
            if (token !in pendingBatches.value) return@synchronized false
            scheduledJobs.remove(token)?.cancel()
            true
        }
        if (shouldLaunch) {
            scope.launch { commitInternal(token) }
        }
    }

    fun commitAllNow() {
        val tokens = synchronized(lock) { pendingBatches.value.keys.toList() }
        tokens.forEach { commitNow(it) }
    }

    private suspend fun commitInternal(token: String) {
        val books = synchronized(lock) {
            val claimed = pendingBatches.value[token] ?: return
            val ids = claimed.mapTo(HashSet()) { it.id }
            // Keep IDs hidden in committingBatches before removing from pendingBatches
            // so observers never see a gap while disk/DB deletion is in progress.
            committingBatches.value = committingBatches.value + (token to ids)
            pendingBatches.value = pendingBatches.value - token
            scheduledJobs.remove(token)
            claimed
        }
        val ids = books.mapTo(HashSet()) { it.id }
        try {
            withContext(NonCancellable) {
                books.forEach { runCatching { deleteBook(it) } }
                runCatching { awaitRemoved(ids) }
            }
        } finally {
            synchronized(lock) {
                committingBatches.value = committingBatches.value - token
            }
        }
    }
}
