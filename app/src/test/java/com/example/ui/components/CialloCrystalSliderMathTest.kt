package com.example.ui.components

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class CialloCrystalSliderMathTest {
    @Test fun denseStopsAreNotCappedByMarkersOrRoundedBelowTheInteger() {
        val scale = CrystalScale(5f..400f, 394, false, 0f, null)
        assertEquals(5, scale.markerCount)
        for (i in 0..395) {
            assertEquals(i + 5, scale.at(i / 395f).toInt())
            assertEquals(i + 5f, scale.snap(i + 5f), 0f)
        }
        assertEquals(394, scale.intermediateStops(5f..400f))
        assertEquals(18, CrystalScale(0f..1f, 16, false, 0f, null).markerCount)
        assertEquals(0, CrystalScale(-100f..100f, 199, false, 0f, 0f).markerCount)
    }

    @Test fun gapAndBothThumbLimitsStayOnTheSameGrid() {
        val scale = CrystalScale(0f..1f, 9, true, .15f, null)
        assertEquals(.5f, scale.upperStart(.7f), 0f)
        assertEquals(.4f, scale.lowerEnd(.2f), 0f)
        assertEquals(4, scale.intermediateStops(scale.allowed(0, .7f)))
        for (i in 0..10) {
            val first = scale.snap(i * .1f).coerceAtMost(scale.upperStart(1f))
            val last = scale.snap(1f - first).coerceAtLeast(scale.lowerEnd(first))
            assertTrue(last - first >= .14999f)
            assertEquals(first, scale.snap(first), 0f)
            assertEquals(last, scale.snap(last), 0f)
            assertTrue(first in scale.allowed(0, last))
        }
        val exact = CrystalScale(0f..1f, 9, true, .3f, null)
        assertEquals(.4f, exact.upperStart(.7f), 0f)
        assertEquals(.9f, exact.lowerEnd(.6f), 0f)
        val large = CrystalScale(-20f..30f, 0, true, 200f, null)
        assertEquals(-20f, large.upperStart(30f), 0f)
        assertEquals(30f, large.lowerEnd(-20f), 0f)
    }

    @Test fun coordinateMappingIsMirroredAndThumbGrabDoesNotJump() {
        for (reverse in listOf(false, true)) {
            val track = CrystalTrack(411f, 1f, reverse)
            val at = track.x(.25f)
            assertEquals(if (reverse) 295.25f else 115.75f, at, .001f)
            assertTrue(track.onThumb(at + 15f, .25f))
            assertEquals(.25f, track.raw(at), .001f)
            assertEquals(if (reverse) -.1f else .1f, track.delta(35.9f), .001f)
            assertEquals(1, track.nearest(track.x(.8f), .5f, .5f))
            assertEquals(0, track.nearest(track.x(.2f), .5f, .5f))
        }
        assertEquals(26f * 2, CrystalTrack(822f, 2f, false).inset, 0f)
        assertEquals(47f / 3f, CrystalTrack(47f, 2f, false).inset, 0f)
        assertTrue(CrystalTrack(0f, 1f, false).raw(0f).isFinite())
    }

    @Test fun asymmetricAnchorIsPreciseAndDoesNotLoseNearbyStops() {
        val gamma = CrystalScale(.5f..2.2f, 0, false, 0f, 1f)
        val track = CrystalTrack(411f, 1f, false)
        val anchor = gamma.anchorFraction!!
        assertEquals(1f, gamma.at(track.magnet(anchor + 6f / track.length, anchor)), .000001f)
        assertTrue(track.magnet(anchor + 8f / track.length, anchor) > anchor)
        assertTrue(track.magnet(anchor - 8f / track.length, anchor) < anchor)
        assertEquals(0f, track.magnet(0f, anchor), 0f)
        assertEquals(1f, track.magnet(1f, anchor), 0f)
        assertEquals(.25f, track.magnet(.25f, null), 0f)
        val scale = CrystalScale(-100f..100f, 199, false, 0f, 0f)
        val reachable = (0..4000).map { scale.at(track.magnet(it / 4000f, scale.anchorFraction)) }.toSet()
        assertEquals(201, reachable.size)
    }

    @Test fun malformedInputCannotProduceANaNOrUnboundedTickIteration() {
        val empty = CrystalScale(2f..1f, -1, false, -1f, 0f)
        assertFalse(empty.usable)
        assertEquals(2f, empty.at(.5f), 0f)
        assertEquals(0f, empty.fraction(Float.NaN), 0f)
        val huge = CrystalScale(0f..1f, Int.MAX_VALUE, false, 0f, null)
        assertEquals(.5f, huge.at(.5f), 0f)
        assertEquals(5, huge.markerCount)
        assertEquals(0f, huge.snap(Float.NaN), 0f)
    }

    @Test fun analyticalLensSleepsAtRestDuringAHoldAndAfterRelease() {
        for (hz in listOf(30, 60, 90, 120, 144)) {
            val lens = CrystalLens(.25f)
            assertFalse(lens.advance(1f / hz))
            lens.moveTo(.8f, false)
            lens.touch(true, 4800f, 32f)
            lens.tick()
            assertTrue(lens.advance(1f / hz))
            assertTrue(lens.stretch in 0f..1f)
            repeat(hz) { lens.advance(1f / hz) }
            assertFalse(lens.advance(1f / hz))
            assertEquals(.8f, lens.position, 0f)
            assertEquals(1f, lens.press, 0f)
            assertEquals(1f, lens.edge, 0f)
            lens.touch(false)
            repeat(hz) { lens.advance(1f / hz) }
            assertFalse(lens.advance(1f / hz))
            assertEquals(0f, lens.press, 0f)
            assertEquals(0f, lens.edge, 0f)
        }
        val a = CrystalLens(.1f)
        val b = CrystalLens(.1f)
        a.moveTo(.9f, false)
        b.moveTo(.9f, false)
        repeat(6) { a.advance(1f / 60); repeat(2) { b.advance(1f / 120) } }
        assertTrue(abs(a.position - b.position) < .00001f)
    }
}
