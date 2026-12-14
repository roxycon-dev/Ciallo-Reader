package com.example.discover

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.*
import org.junit.Test

class DiscoverW6GeometryTest {
    @Test fun leadRunsAheadThenTheWakeDrainsAndTheClockParks() {
        for (hz in listOf(30, 60, 90, 120, 144)) {
            val dt = 1f / hz
            var travel = RailTravel().step(4f * dt, dt)
            assertTrue(travel.lead > travel.wake && travel.wake > 0f)
            repeat(hz / 3) { travel = travel.step(4f * dt, dt) }
            assertEquals(4f / 5.4f, travel.lead, .001f)
            repeat(hz / 15) { travel = travel.step(0f, dt) }
            assertTrue(travel.wake > travel.lead)
            repeat(hz) { travel = travel.step(0f, dt) }
            assertFalse(travel.moving)
        }
    }

    @Test fun detentReversalAndFrameDiscontinuitiesAreBounded() {
        var t = RailTravel().step(29f, .01f)
        repeat(15) { t = t.step(-.125f, .016f) }
        assertTrue(t.lead in -1f..-.9f)
        assertTrue(t.wake in -1f..-.8f)
        assertEquals(RailTravel(), t.step(Float.NaN, .02f))
        assertEquals(RailTravel(), t.step(.1f, Float.NaN))
        assertEquals(RailTravel(), t.step(.1f, 1f))
    }

    @Test fun measuredCapsuleConservesAreaIncludingBoundariesAndMirroredTravel() {
        val widths = floatArrayOf(48f, 112f, 84f)
        for (i in 0..200) {
            val slot = i / 100f
            val m = discoverMark(3, slot, 6f, 256f, false) { widths[it] }
            val t = RailTravel(.92f, .56f)
            val normal = elasticDiscoverMark(m.center, m.width, 32f, 256f, t, false, false, slot)
            val mirror = elasticDiscoverMark(256f - m.center, m.width, 32f, 256f, t, true, false, slot)
            assertTrue(normal.left >= 0f && normal.left + normal.width <= 256.001f)
            assertTrue(normal.height in 24f..32f)
            assertEquals(m.width * 32f, normal.width * normal.height, .005f)
            assertEquals(normal.width, mirror.width, .001f)
            assertEquals(256f, normal.left + mirror.left + mirror.width, .001f)
        }
    }

    @Test fun filamentStretchesOnlyBetweenDetents() {
        val travel = RailTravel(.9f, .65f)
        fun mark(slot: Float) = elasticDiscoverMark(80f, 24f, 3f, 170f, travel, false, true, slot)
        assertEquals(CrystalMark(68f, 24f, 3f), mark(1f))
        assertTrue(mark(.5f).width > 56f && mark(.5f).height < 3f)
        assertTrue(mark(.99f).width < mark(.75f).width)
        assertEquals(mark(1f), mark(2f))
    }

    @Test fun cropNeverRevealsAnUnpaintedEdgeEvenInANarrowPane() {
        for (height in listOf(72f, 180f, 280f, 640f)) {
            for (top in -640..860 step 7) {
                val y = discoverParallax(top, height, -20, 820, 8f)
                assertTrue(kotlin.math.abs(y) <= minOf(height * .04f + .001f, 8f))
            }
        }
        assertEquals(0f, discoverParallax(250, 300f, -20, 820, 8f), 0f)
        assertEquals(8f, discoverParallax(-200, 300f, -20, 820, 8f), 0f)
        assertEquals(-8f, discoverParallax(800, 300f, -20, 820, 8f), 0f)
        assertEquals(0f, discoverParallax(0, 0f, 0, 0, 8f), 0f)
    }

    @Test fun cornerIsInsideTheExposedCardAndFollowsReadingDirection() {
        val rect = Rect(4f, 21f, 204f, 130f)
        assertEquals(Rect(176f, 102f, 204f, 130f), discoverMenuCorner(rect, 28f, false))
        assertEquals(Rect(4f, 102f, 32f, 130f), discoverMenuCorner(rect, 28f, true))
        assertEquals(Rect(72f, 5f, 80f, 13f), discoverMenuCorner(Rect(0f, 5f, 80f, 13f), 28f, false))
    }

    @Test fun slotBudgetNeverHidesAnEntryOrInventsRankForTheRecommendedFeed() {
        for (n in 0..12) {
            for (d in DiscoverDimension.entries) {
                assertEquals(0, discoverPodiumCount(d, true, n))
                val count = discoverPodiumCount(d, false, n)
                assertEquals(if (d == DiscoverDimension.RANKING && n >= 3) 3 else 0, count)
                assertEquals((0 until n).toList(), (0 until count).toList() + (count until n).toList())
            }
        }
    }
}
