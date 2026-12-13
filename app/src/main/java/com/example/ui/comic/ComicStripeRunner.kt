package com.example.ui.comic

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/** Synchronous image kernels. Worker threads are independent of Dispatchers.Default.
 * Cancellation is cooperative between small tiles. Never let a caller recycle
 * a buffer while a previously submitted stripe is still using it. */
internal object ComicStripeRunner {
    private val cores = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
    private val workers = Executors.newFixedThreadPool(cores) { task ->
        Thread(task, "ComicStripe").apply { isDaemon = true }
    }

    fun run(rows: Int, minParallelRows: Int, body: (Int, Int) -> Unit) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException("Image processing cancelled")
        if (rows <= 0) return
        val count = if (rows < minParallelRows) 1 else minOf(cores, maxOf(2, rows / 96))
        if (count == 1) {
            for (start in 0 until rows step 32) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                body(start, minOf(rows, start + 32))
            }
            return
        }

        val failure = AtomicReference<Throwable?>()
        val finished = CountDownLatch(count)
        val per = (rows + count - 1) / count
        for (index in 0 until count) {
            try {
                workers.execute {
                    try {
                        val end = minOf((index + 1) * per, rows)
                        for (start in index * per until end step 32) {
                            if (failure.get() != null) break
                            if (Thread.currentThread().isInterrupted) throw InterruptedException()
                            body(start, minOf(start + 32, end))
                        }
                    } catch (error: Throwable) {
                        failure.compareAndSet(null, error)
                    } finally {
                        finished.countDown()
                    }
                }
            } catch (error: Throwable) {
                failure.compareAndSet(null, error)
                finished.countDown()
            }
        }
        // invokeAll cancels futures on interruption but does not join running
        // bodies; cancelled workers may otherwise outlive their input arrays.
        var interrupted: InterruptedException? = null
        while (true) {
            try {
                finished.await()
                break
            } catch (cancelled: InterruptedException) {
                interrupted = cancelled
                failure.compareAndSet(null, cancelled)
            }
        }
        if (interrupted != null) throw interrupted
        failure.get()?.let { throw it }
    }
}
