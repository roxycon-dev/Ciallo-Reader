package com.example.data.listening

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

internal class CheckpointWriter<T>(
    scope: CoroutineScope,
    dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
    private val store: (T) -> Unit,
) {
    private val signal = Channel<Unit>(Channel.CONFLATED)
    private val writes = LinkedHashMap<String, () -> Unit>()
    private val deletes = LinkedHashMap<String, () -> Unit>()
    private val pendingLock = Any()
    private val storeLock = Any()

    init {
        scope.launch(dispatcher) {
            for (ignored in signal) flush()
        }
    }

    fun close() { signal.close() }

    fun submit(key: String, payload: T) {
        synchronized(pendingLock) { writes[key] = { store(payload) } }
        signal.trySend(Unit)
    }

    fun flush() = synchronized(storeLock) {
        val commands = synchronized(pendingLock) {
            (deletes.values + writes.values).also {
                deletes.clear()
                writes.clear()
            }
        }
        commands.forEach { it() }
    }

    fun remove(key: String, delete: () -> Unit) {
        synchronized(pendingLock) {
            writes.remove(key)
            deletes[key] = delete
        }
        signal.trySend(Unit)
    }
}

internal class ProgressSyncThrottle(private val clock: () -> Long) {
    private var last: Long? = null

    fun allow(force: Boolean = false): Boolean {
        val now = clock()
        if (!force && last?.let { now - it < 10_000 } == true) return false
        last = now
        return true
    }
}
