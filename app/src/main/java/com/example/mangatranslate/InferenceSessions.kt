package com.example.mangatranslate

import java.util.concurrent.atomic.AtomicLong

/**
 * Several readers can share the same native sessions. Retiring a reader is
 * nonblocking; retaining, draining and closing are done only by workers. A
 * stale close cannot invalidate a newer generation or another reader.
 */
internal class InferenceSessions(private val closeIdle: () -> Unit) {
    private val owners = mutableSetOf<Reader>()

    inner class Reader(private val releaseLocal: () -> Unit) {
        private val generation = AtomicLong()
        private var activeGeneration = -1L
        private var borrowers = 0
        private var retiring = false

        fun ticket(): Long = generation.get()
        fun retire(): Long = generation.incrementAndGet()

        fun borrow(ticket: Long): Boolean = synchronized(owners) {
            if (ticket != generation.get()) return false
            activeGeneration = ticket
            retiring = false
            owners.add(this)
            borrowers++
            true
        }

        fun giveBack() = synchronized(owners) {
            check(borrowers > 0)
            borrowers--
            drain()
        }

        fun finishRetirement(ticket: Long) = synchronized(owners) {
            if (ticket == generation.get() && activeGeneration != ticket) {
                retiring = true
                drain()
            }
        }

        private fun drain() {
            if (!retiring || borrowers != 0 || !owners.remove(this)) return
            releaseLocal()
            if (owners.isEmpty()) closeIdle()
        }
    }
}
