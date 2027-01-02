package com.example.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * UI requests are in physical chapter coordinates by the time they reach this buffer.
 * Room can still be publishing the previous row when the user immediately reopens it.
 * Keep only the most recent small position records, never chapter contents or a private unlock.
 */
internal class ReaderProgressBuffer(
    private val scope: CoroutineScope,
    private val epoch: () -> Long = { ContentMutationGate.epoch },
    private val clock: () -> Long = System::currentTimeMillis,
    private val persist: suspend (Position) -> Unit,
) {
    data class Position(
        val bookId: Int, val path: String, val added: Long, val epoch: Long,
        val chapter: Int, val offset: Int, val finished: Boolean, val requestedAt: Long,
    ) {
        fun belongsTo(book: Book, currentEpoch: Long) =
            bookId == book.id && path == book.filePath && added == book.addedTime && epoch == currentEpoch
    }

    private val jobs = HashMap<Int, Job>()
    private val recent = LinkedHashMap<Int, Position>()

    suspend fun awaitPending(bookId: Int) {
        synchronized(this) { jobs[bookId] }?.join()
    }

    @Synchronized
    fun restore(book: Book): Book {
        val last = recent[book.id] ?: return book
        if (!last.belongsTo(book, epoch())) return book
        if (book.id !in jobs && book.lastReadTime > last.requestedAt) return book
        return book.copy(currentChapterIndex = last.chapter, scrollOffset = last.offset,
            isFinished = book.isFinished || last.finished)
    }

    @Synchronized
    fun submit(book: Book, chapter: Int, offset: Int, finished: Boolean, checkpoint: Boolean) {
        if (chapter < 0 || offset < 0 || offset == Int.MAX_VALUE) return
        val id = book.id
        val generation = epoch()
        val previous = recent[id]?.takeIf { it.belongsTo(book, generation) }
        val complete = finished || book.isFinished || previous?.finished == true
        if (!checkpoint && previous != null && id in jobs && previous.chapter == chapter &&
            previous.offset == offset && previous.finished == complete) return
        val next = Position(id, book.filePath, book.addedTime, generation, chapter, offset,
            complete, clock())
        val job = scope.launch(start = CoroutineStart.LAZY) {
            if (!checkpoint && !complete) delay(400)
            if (epoch() == next.epoch) persist(next)
        }
        val prior = jobs.put(id, job)
        recent.remove(id)
        recent[id] = next
        while (recent.size > 32) recent.remove(recent.keys.first())
        prior?.cancel()
        job.invokeOnCompletion { cause ->
            synchronized(this) {
                if (jobs[id] === job) {
                    jobs.remove(id)
                    if (cause != null && recent[id] === next) recent.remove(id)
                }
            }
        }
        job.start()
    }
}
