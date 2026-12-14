package com.example.ui.components

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PaperOverscrollTest {
    private class Frames(private val hz: Int, val snapshot: () -> Unit) : MonotonicFrameClock {
        private var frame = 0L
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            snapshot()
            check(frame < hz * 2)
            return onFrame(frame++ * 1_000_000_000L / hz)
        }
    }

    @Test fun mappingIsOddBoundedAndIndependentOfDeviceDensity() {
        for (px in listOf(1f, 20f, 200f, 2400f)) {
            val expected = .55f * px * 560f / (560f + .55f * px)
            assertEquals(expected, rubberBandDisplacement(px, 560f), .0001f)
            assertEquals(-expected, rubberBandDisplacement(-px, 560f), .0001f)
            assertEquals(expected * 3f, rubberBandDisplacement(3f * px, 1680f), .0002f)
            assertTrue(expected < 560f)
        }
        assertEquals(0f, rubberBandDisplacement(Float.NaN, 560f))
        assertEquals(0f, rubberBandDisplacement(45f, 0f))
    }

    @Test fun remainingFingerDistanceUnwindsBeforeTheListAndTicksOnce() {
        var ticks = 0
        runBlocking(Frames(120) { }) {
            val drag = NestedScrollSource.UserInput
            val effect = RubberBandOverscrollEffect(this, 24f, true, true) { ticks++ }
            effect.resize(1100f)
            fun pull(px: Float) = effect.onPostScroll(Offset.Zero, Offset(0f, px), drag)
            assertEquals(Offset(0f, 20f), pull(20f))
            assertEquals(0, ticks)
            pull(60f)
            assertEquals(1, ticks)
            val back = effect.onPreScroll(Offset(3f, -52f), drag)
            assertEquals(Offset(0f, -52f), back)
            assertEquals(rubberBandDisplacement(28f, 1100f), effect.offset)
            pull(40f)
            assertEquals(1, ticks)
            assertEquals(Offset(0f, -68f), effect.onPreScroll(Offset(0f, -300f), drag))
            assertEquals(0f, effect.offset)
            effect.onPreFling(Velocity.Zero)
            pull(-104f)
            assertEquals(2, ticks)
            effect.releaseIfOrphaned()
            coroutineContext.job.children.toList().joinAll()
            assertEquals(0f, effect.offset)
        }
    }

    @Test fun parentGesturesAndProgrammaticMotionAreNotConsumed() {
        runBlocking(Frames(60) { }) {
            val effect = RubberBandOverscrollEffect(this, 12f, false, true) { error("Unexpected haptic") }
            effect.resize(660f)
            val drag = NestedScrollSource.UserInput
            assertEquals(Offset.Zero, effect.onPostScroll(Offset.Zero, Offset(0f, 50f), drag))
            assertEquals(Offset.Zero, effect.onPostScroll(Offset.Zero, Offset(500f, -10f), drag))
            assertEquals(Offset.Zero, effect.onPostScroll(Offset(490f, 0f), Offset(0f, -10f), drag))
            assertEquals(Velocity.Zero, effect.onPostFling(Velocity(1000f, 0f), Velocity(0f, -12f)))
            assertEquals(Offset.Zero, effect.onPostScroll(Offset.Zero, Offset(0f, -80f), NestedScrollSource.SideEffect))
            assertEquals(Velocity.Zero, effect.onPostFling(Velocity.Zero, Velocity(0f, 900f)))
            assertEquals(Velocity.Zero, effect.onPostFling(Velocity.Zero, Velocity(-1100f, -12f)))
            assertEquals(0f, effect.offset)
        }
    }

    @Test fun aFlingPeaksOnceThenStopsAtTheSamePositionAtSixtyAndOneTwenty() {
        fun trace(hz: Int): List<Float> {
            val positions = mutableListOf<Float>()
            lateinit var effect: RubberBandOverscrollEffect
            var ticks = 0
            runBlocking(Frames(hz) { positions.add(effect.offset) }) {
                effect = RubberBandOverscrollEffect(this, 12f, true, true) { ticks++ }
                effect.resize(630f)
                val impulse = effect.onPostFling(Velocity.Zero, Velocity(110f, -2900f))
                assertEquals(Velocity(0f, -2900f), impulse)
                // Even a second dispatch cannot queue another spring.
                assertEquals(Velocity.Zero, effect.onPostFling(Velocity.Zero, Velocity(0f, -1600f)))
            }
            assertEquals(1, ticks)
            assertEquals(0f, effect.offset)
            val peak = positions.indexOf(positions.min())
            assertTrue(positions.all { it <= 0f })
            assertTrue(positions.take(peak + 1).zipWithNext().all { (a, b) -> a >= b })
            assertTrue(positions.drop(peak).zipWithNext().all { (a, b) -> a <= b })
            return positions
        }
        val sixty = trace(60)
        val fast = trace(120)
        assertTrue(abs(sixty.min() - fast.min()) < .1f)
        for (i in 1 until sixty.size) {
            val index = 2 * i - 1
            if (index < fast.size) assertEquals(sixty[i], fast[index], .001f)
        }
    }

    @Test fun anInwardFlingReturnsItsVelocityToTheChildAndResizingCancelsThePulse() {
        runBlocking(Frames(60) { }) {
            val effect = RubberBandOverscrollEffect(this, 12f, true, true) { }
            effect.resize(620f)
            effect.onPostScroll(Offset.Zero, Offset(0f, 100f), NestedScrollSource.UserInput)
            assertEquals(Velocity.Zero, effect.onPreFling(Velocity(55f, -500f)))
            effect.resize(470f)
            assertEquals(0f, effect.offset)
        }
    }
}
