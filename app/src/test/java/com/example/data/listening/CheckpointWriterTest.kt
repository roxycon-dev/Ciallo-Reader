package com.example.data.listening

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test

class CheckpointWriterTest {
    @Test fun removeReturnsDuringWriteAndFlushOrdersDeleteBeforeLatestEdit() {
        val diskExecutor = Executors.newSingleThreadExecutor()
        val callExecutor = Executors.newSingleThreadExecutor()
        val dispatcher = diskExecutor.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val writing = CountDownLatch(1)
        val release = CountDownLatch(1)
        val operations = mutableListOf<String>()
        val writer = CheckpointWriter<String>(scope, dispatcher) { value ->
            if (value == "initial") {
                writing.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
            operations.add(value)
        }
        try {
            writer.submit("book", "initial")
            assertTrue(writing.await(5, TimeUnit.SECONDS))
            writer.submit("book", "discarded before delete")
            callExecutor.submit { writer.remove("book") { operations.add("delete") } }.get(2, TimeUnit.SECONDS)
            writer.submit("book", "superseded")
            writer.submit("book", "latest")
            release.countDown()
            writer.flush()
            assertEquals(listOf("initial", "delete", "latest"), operations)
            writer.flush()
            assertEquals(3, operations.size)
        } finally {
            release.countDown()
            writer.close()
            scope.cancel()
            dispatcher.close()
            callExecutor.shutdownNow()
        }
    }
}
