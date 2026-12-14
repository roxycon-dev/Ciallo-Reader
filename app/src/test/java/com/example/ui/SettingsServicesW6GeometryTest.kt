package com.example.ui

import org.junit.Assert.*
import org.junit.Test

class SettingsServicesW6GeometryTest {
    @Test fun rescanDoesNotResetTheReadoutOrLeaveGapsBetweenSegments() {
        val before = StorageFrame(StorageBreakdown(8000, 4000, 2000, 1000))
        val after = StorageFrame(StorageBreakdown(0, 4000, 2000, 0))
        var previous = before.amounts
        for (index in 0..120) {
            val frame = before.toward(after, index / 120f)
            val data = frame.amounts
            assertEquals(1f, frame.extent, 0f)
            assertTrue(data.total in after.amounts.total..previous.total)
            assertTrue(data.cache in 0..previous.cache && data.other in 0..previous.other)
            assertEquals(4000L, data.user)
            assertEquals(2000L, data.core)
            val edges = listOf(data.cache, data.user, data.core, data.other)
                .runningFold(0L) { sum, bytes -> sum + bytes }.map(data::fraction)
            assertTrue(edges.zipWithNext().all { (x, y) -> x <= y })
            assertEquals(1f, edges.last(), 0f)
            previous = data
        }
        assertEquals(after.amounts, previous)
    }

    @Test fun interruptedCleanupStartsFromVisibleBytesAndSupportsEmptyStorage() {
        val start = StorageFrame(StorageBreakdown(9_000_000_001, 100, 63, 1))
        val zero = StorageFrame(StorageBreakdown(0, 0, 0, 0))
        val inFlight = start.toward(zero, .47f)
        assertTrue(inFlight.amounts.total in 1 until start.amounts.total)
        assertTrue(inFlight.extent in .52f.. .54f)
        val next = StorageFrame(StorageBreakdown(0, 100, 63, 0))
        assertSame(inFlight, inFlight.toward(next, 0f))
        assertSame(inFlight, inFlight.toward(next, Float.NaN))
        assertEquals(next, inFlight.toward(next, 1f))
        assertEquals(0f, zero.amounts.fraction(99), 0f)
        assertEquals(start, zero.toward(start, 1f))
        assertEquals(zero, next.toward(zero, 1f))
    }

    @Test fun unexpectedHttpResponseOrFailureIsNeverShownAsAValid204() {
        assertTrue(LinkReadback(65, 204).passed)
        for (status in listOf(200, 302, 403, 407, 500)) assertFalse(LinkReadback(65, status).passed)
        assertFalse(LinkReadback(65, failure = "Offline").passed)
        assertFalse(LinkReadback(65, 204, "Interrupted").passed)
    }
}
