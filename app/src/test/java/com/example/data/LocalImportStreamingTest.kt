package com.example.data

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.InputStream
import java.io.OutputStream

class LocalImportStreamingTest {
    private class GeneratedSource(private var remaining: Long) : InputStream() {
        override fun read(): Int = error("Copy must use bounded chunk reads")
        override fun read(target: ByteArray, offset: Int, len: Int): Int {
            if (remaining == 0L) return -1
            check(len <= 64 * 1024)
            return minOf(remaining, len.toLong()).toInt().also { remaining -= it }
        }
    }

    private class CountedDestination : OutputStream() {
        var written = 0L
        override fun write(value: Int) = error("Copy must use bounded chunk writes")
        override fun write(source: ByteArray, offset: Int, len: Int) { written += len }
    }

    @Test fun rawDocumentCrossesFormerStagingLimitWithoutBufferingIt() {
        val size = 256L * 1024 * 1024 + 1
        val out = CountedDestination()
        copyLocalImportBytes(GeneratedSource(size), out, { Long.MAX_VALUE }) {}
        assertEquals(size, out.written)
        assertThrows(IllegalArgumentException::class.java) {
            ArchiveBudget(size - 1, size - 1, 1).copyEntry(GeneratedSource(size))
        }
    }

    @Test fun stopsBeforeWritingAChunkThatWouldConsumeTheStorageReserve() {
        val out = CountedDestination()
        val reserve = 16L * 1024 * 1024
        assertThrows(IllegalArgumentException::class.java) {
            copyLocalImportBytes(GeneratedSource(128L * 1024), out, { reserve + 64 * 1024 - out.written }) {}
        }
        assertEquals(64L * 1024, out.written)
    }

    @Test fun cancellationBeforeWritingAReadChunkPropagates() {
        var checks = 0
        val out = CountedDestination()
        assertThrows(CancellationException::class.java) {
            copyLocalImportBytes(GeneratedSource(128L * 1024), out, { Long.MAX_VALUE }) {
                if (++checks == 2) throw CancellationException()
            }
        }
        assertEquals(0L, out.written)
    }
}
