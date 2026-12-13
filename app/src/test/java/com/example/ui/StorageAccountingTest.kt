package com.example.ui

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StorageAccountingTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun totalLegendAndSegmentsAgreeWithoutInflatingTinyOrMissingCategories() {
        fun row(key: String, bytes: Long, zone: Int) = StorageRow(key, key, "", bytes, zone, false)
        val rows = listOf(row("empty", 0L, 0), row("cache", 1L, 0), row("second", 10L, 0),
            row("comic", 9_000_000_000L, 1), row("other", 8192L, 2), row("db", 5L, 2),
            row("install", 7_000_000_000L, 2))
        val result = storageBreakdown(rows)
        assertEquals(rows.sumOf { it.size }, result.total)
        assertEquals(11L, result.cache)
        assertEquals(7_000_000_005L, result.core)
        assertEquals(8192L, result.other)
        assertEquals(0f, result.fraction(0L), 0f)
        assertTrue(result.fraction(result.cache) < 0.000001f)
        val bars = listOf(result.cache, result.user, result.core, result.other)
        assertEquals(1.0, bars.sumOf { result.fraction(it).toDouble() }, 0.000001)
        assertEquals(0f, storageBreakdown(emptyList()).fraction(0L), 0f)
    }

    @Test fun nestedScansAreCancellableAndDoNotReuseSizesAfterEviction() = runBlocking {
        val root = tmp.newFolder("scan")
        val first = File(root, "first").apply { writeBytes(ByteArray(99)) }
        File(File(root, "sub").apply { mkdirs() }, "second").writeBytes(ByteArray(220))
        assertEquals(319L, measuredStorageBytes(root))
        assertTrue(first.delete())
        assertEquals(220L, measuredStorageBytes(root))
        assertEquals(0L, measuredStorageBytes(first))
        var completed = false
        val task = launch {
            cancel()
            measuredStorageBytes(root)
            completed = true
        }
        task.join()
        assertTrue(task.isCancelled)
        assertFalse(completed)
    }
}
