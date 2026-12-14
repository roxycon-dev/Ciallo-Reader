package com.example.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingScrollClockTest {
    @Test fun distanceTracksTimeAndDensityInsteadOfFrameCount() {
        for (hz in listOf(60, 90, 120, 144)) {
            for (density in listOf(1f, 2.5f, 3.5f)) {
                for (multiplier in listOf(.5f, 1f, 2f)) {
                    val clock = ReadingScrollClock(30f * density * multiplier)
                    var distance = 0f
                    for (frame in 0..hz) {
                        distance += clock.delta(frame * 1_000_000_000L / hz, paused = false)
                    }
                    assertEquals("Hz=$hz, density=$density", 30f * multiplier, distance / density, .001f)
                }
            }
        }
    }

    @Test fun dragSuspensionAndLongFramesDoNotCreateCatchUpJumps() {
        val clock = ReadingScrollClock(100f)
        assertEquals(0f, clock.delta(0L, false), 0f)
        assertEquals(1f, clock.delta(10_000_000L, false), .0001f)
        assertEquals(0f, clock.delta(20_000_000L, true), 0f)
        assertEquals(0f, clock.delta(400_000_000L, false), 0f)
        assertEquals(1f, clock.delta(410_000_000L, false), .0001f)
        assertEquals(5f, clock.delta(510_000_000L, false), .0001f)
        assertEquals(0f, clock.delta(4_000_000_000L, false), 0f)
        assertEquals(0f, clock.delta(4_000_000_000L, false), 0f)
    }

    @Test fun endDwellAndRetryCooldownAreTheSameAtEveryRefreshRate() {
        for (hz in listOf(60, 90, 120, 144)) {
            val end = ScrollEndDwell()
            val triggers = (0..4 * hz).filter { frame ->
                end.shouldAdvance(frame * 1_000_000_000L / hz, true)
            }
            assertEquals("Hz=$hz", listOf(hz / 2, 7 * hz / 2), triggers)
        }
    }

    @Test fun touchingZoomingOrResumingResetsOnlyTheDwell() {
        val gate = ScrollEndDwell()
        assertFalse(gate.shouldAdvance(0L, true))
        assertFalse(gate.shouldAdvance(490_000_000L, false))
        assertFalse(gate.shouldAdvance(500_000_000L, true))
        assertFalse(gate.shouldAdvance(999_999_999L, true))
        assertTrue(gate.shouldAdvance(1_000_000_000L, true))
        assertFalse(gate.shouldAdvance(1_200_000_000L, false))
        assertFalse(gate.shouldAdvance(1_300_000_000L, true))
        assertFalse(gate.shouldAdvance(1_900_000_000L, true))
        assertTrue(gate.shouldAdvance(4_000_000_000L, true))
    }
}
