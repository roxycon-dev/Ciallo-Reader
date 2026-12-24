package com.example.sync.webdav

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * FIFO serial execution queue for WebDAV operations (ported from Kazumi's AsyncSerialQueue).
 * Prevents concurrent WebDAV reads/writes or initialization calls from racing.
 */
class AsyncSerialQueue {
    private val mutex = Mutex()

    suspend fun <T> run(action: suspend () -> T): T = mutex.withLock { action() }
}

/**
 * Coalesces overlapping calls to the same async operation (ported from Kazumi's AsyncSingleFlight).
 * Concurrent callers await the same in-flight run instead of launching duplicate sync passes.
 */
class AsyncSingleFlight<T> {
    private val lock = Any()
    private var active: CompletableDeferred<T>? = null

    val isRunning: Boolean
        get() = synchronized(lock) { active != null }

    suspend fun run(action: suspend () -> T): T {
        val existing: CompletableDeferred<T>?
        val owned: CompletableDeferred<T>?
        synchronized(lock) {
            val current = active
            if (current != null) {
                existing = current
                owned = null
            } else {
                val created = CompletableDeferred<T>()
                active = created
                existing = null
                owned = created
            }
        }
        if (existing != null) return existing.await()
        val deferred = checkNotNull(owned)
        return try {
            val result = action()
            deferred.complete(result)
            result
        } catch (t: Throwable) {
            deferred.completeExceptionally(t)
            throw t
        } finally {
            synchronized(lock) {
                if (active === deferred) {
                    active = null
                }
            }
        }
    }
}
