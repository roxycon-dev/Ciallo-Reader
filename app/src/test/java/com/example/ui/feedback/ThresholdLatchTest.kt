package com.example.ui.feedback

import com.example.ui.comic.ComicEdgePull
import org.junit.Assert.*
import org.junit.Test

class ThresholdLatchTest {
    @Test fun dpThresholdAndRetreatAreIndependentOfDensityAndPulseAtMostOnce() {
        for (density in floatArrayOf(1f, 2f, 2.625f, 3.5f)) {
            for (thresholdDp in floatArrayOf(40f, 64f, 80f)) {
                val distance = density * thresholdDp
                val latch = ThresholdLatch(distance)
                assertFalse(latch.update(distance - .1f))
                assertFalse(latch.armed)
                assertTrue(latch.update(distance))
                assertTrue(latch.armed)
                assertFalse(latch.update(distance * .81f))
                assertTrue(latch.armed)
                assertFalse(latch.update(distance * .8f))
                assertFalse(latch.armed)
                assertFalse(latch.update(distance * 2))
                assertTrue(latch.armed)
                assertFalse(latch.update(Float.NaN))
                assertFalse(latch.armed)
                assertTrue(ThresholdLatch(distance).update(distance))
            }
        }
    }

    @Test fun eachPhysicalEdgeHasAnInwardAxisAndClampedProgress() {
        for (density in floatArrayOf(1f, 2.625f, 3.5f)) {
            val width = density * 411f
            fun edge(x: Float) = ComicEdgePull.begin(x, width, density, 8f * density)
            assertNull(edge(24.1f * density))
            assertNull(edge(width - 24.1f * density))
            for (sign in floatArrayOf(1f, -1f)) {
                val pull = edge(if (sign > 0) 24f * density else width - 24f * density)!!
                assertEquals(sign, pull.direction, 0f)
                assertFalse(pull.update(sign * 8f * density, 0f))
                assertFalse(pull.active)
                assertFalse(pull.update(sign * 32f * density, density))
                assertTrue(pull.active)
                assertEquals(.5f, pull.progress, .001f)
                assertTrue(pull.update(sign * 64f * density, density))
                assertFalse(pull.update(sign * 55f * density, density))
                assertTrue(pull.armed)
                assertFalse(pull.update(sign * 50f * density, density))
                assertFalse(pull.armed)
                assertFalse(pull.update(sign * 100f * density, density))
                assertEquals(1f, pull.progress, 0f)
                assertTrue(pull.armed)
                assertFalse(pull.update(-sign * density, density))
                assertEquals(0f, pull.progress, 0f)
                assertFalse(pull.armed)
            }
        }
    }

    @Test fun aWrongFirstAxisCannotBecomeBackAfterScrolling() {
        for ((x, y) in listOf(1f to 20f, 15f to 14f, -20f to 0f, Float.NaN to 0f)) {
            val pull = ComicEdgePull.begin(3f, 411f, 1f, 8f)!!
            assertFalse(pull.update(x, y))
            assertTrue(pull.rejected)
            assertFalse(pull.update(98f, 0f))
            assertFalse(pull.armed)
        }
        assertNull(ComicEdgePull.begin(Float.NaN, 411f, 1f, 8f))
        assertTrue(runCatching { ThresholdLatch(0f) }.isFailure)
        assertTrue(runCatching { ThresholdLatch(10f, 10f) }.isFailure)
    }
}
