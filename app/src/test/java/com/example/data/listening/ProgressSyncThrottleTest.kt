package com.example.data.listening

import org.junit.Assert.*
import org.junit.Test

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class ProgressSyncThrottleTest {
    @Test fun checkpointWriterKeepsTheLatestPayloadPerBook() = runTest {
        val writes = mutableListOf<Int>()
        val writer = CheckpointWriter(backgroundScope, StandardTestDispatcher(testScheduler), writes::add)
        writer.submit("one", 1)
        writer.submit("one", 2)
        writer.submit("two", 3)
        runCurrent()
        assertEquals(listOf(2, 3), writes)
        writer.submit("two", 4)
        writer.remove("two") { writes.remove(3) }
        writer.flush()
        assertEquals(listOf(2), writes)
    }


    @Test fun ordinaryUpdatesAreTenSecondsApartAndExplicitEventsAlwaysPass() {
        var now = 1000L
        val throttle = ProgressSyncThrottle { now }
        assertTrue(throttle.allow())
        now = 10_999
        assertFalse(throttle.allow())
        now = 11_000
        assertTrue(throttle.allow())
        repeat(4) { assertTrue(throttle.allow(force = true)) }
        now = 20_999
        assertFalse(throttle.allow())
        now = 21_000
        assertTrue(throttle.allow())
    }
}
