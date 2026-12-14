package com.example.ui.shelf

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfEdgeAutoscrollTest {
    private class Clock(val hz: Int, val frame: (Long) -> Unit = {}) : MonotonicFrameClock {
        var count = 0L
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            check(count < 600)
            frame(count)
            return onFrame(count++ * 1_000_000_000L / hz)
        }
    }

    @Test fun actualShelfDragUsesOneDensityConversionAndResetsOnReleaseAndCancel() {
        val state = ShelfSelectionState()
        state.beginDrag("book", Offset(0f, 40f))
        state.moveDrag(Offset(10f, 100f), 100f, 2010f, density = 3f)
        assertEquals(-360f * 3f, state.edgeScroll)
        state.moveDrag(Offset(10f, 260f), 100f, 2010f, density = 3f)
        assertTrue(state.edgeScroll in -1079f..-1f)
        state.moveDrag(Offset(10f, 880f), 100f, 2010f, density = 3f)
        assertEquals(0f, state.edgeScroll)
        state.moveDrag(Offset(10f, 1990f), 100f, 2010f, density = 3f)
        assertTrue(state.edgeScroll > 0f)
        state.endDrag()
        assertEquals(0f, state.edgeScroll)
        state.beginDrag("book", Offset.Zero)
        state.moveDrag(Offset(10f, 2200f), 100f, 2010f)
        state.cancelDrag()
        assertEquals(0f, state.edgeScroll)
    }

    @Test fun dwellThenAccelerateWithEqualOneSecondDistanceAtDifferentRefreshRates() {
        fun distance(hz: Int): Float {
            var speed = 360f
            val clock = Clock(hz) { if (it > hz) speed = 0f }
            val steps = mutableListOf<Float>()
            runBlocking(clock) {
                scrollShelfEdge(1, { speed }) {
                    assertTrue(clock.count > hz / 5)
                    steps += it
                    it
                }
            }
            assertTrue(steps.size >= hz * .77f)
            assertTrue(steps.first() < steps[steps.size / 2] && steps[steps.size / 2] < steps.last())
            return steps.sum()
        }
        val d = distance(60)
        assertEquals(205.92f, d, .02f)
        assertEquals(d, distance(120), .02f)
        assertEquals(d, distance(90), .02f)
    }

    @Test fun noFramesRequestedAtBoundaryOrAfterDirectionChange() {
        var calls = 0
        val clock = Clock(120)
        runBlocking(clock) {
            scrollShelfEdge(-1, { -280f }) { calls++; 0f }
        }
        assertEquals(1, calls)
        assertTrue(clock.count in 25L..27L)
        var speed = 290f
        val reverse = Clock(120) { if (it == 10L) speed = -speed }
        runBlocking(reverse) {
            scrollShelfEdge(1, { speed }) { error("Moved before edge dwell") }
        }
        assertEquals(11L, reverse.count)
    }
}
