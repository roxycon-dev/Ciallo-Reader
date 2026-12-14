package com.example.ui.components

import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class CialloSegmentedMathTest {
    private fun state(index: Int = 0, mode: SegmentMotion = SegmentMotion.Elastic) =
        SegmentDynamics(5, index, mode)

    private fun settle(m: SegmentDynamics, hz: Int = 120) {
        val dt = 1f / hz
        var frames = 0
        while (m.advance(dt) && frames++ < hz * 2) {
            assertTrue(m.left.isFinite() && m.right.isFinite())
            assertTrue(m.left < m.right)
        }
        assertTrue("Did not stop after $frames frames at $hz Hz", frames < hz * 2)
        assertFalse("Idle must remain asleep", m.advance(dt))
    }

    @Test fun concentricEdgesMatchTheGlassGapAcrossDensityAndCompactHeights() {
        for (d in listOf(1f, 2f, 2.625f, 3.5f)) for (h in listOf(36f, 48f, 56f)) {
            val g = SegmentGeometry(357f * d, h * d, d, 5)
            g.update(state(0))
            assertEquals(3.5f * d, g.gap, .0001f)
            assertEquals(70f * d, g.slot, .0001f)
            assertEquals(minOf(.42f * h, 20f) * d, g.outerRadius, .0001f)
            assertEquals(g.outerRadius - g.gap, g.innerRadius, .0001f)
            assertEquals(g.outerRadius, g.top + g.innerRadius, .0001f)
            assertEquals(g.outerRadius, g.left + g.innerRadius, .0001f)
            assertEquals((h - 7f) * d, g.h, .0001f)
        }
    }

    @Test fun asymmetricEdgesAreMirrorsAndCompressHeightByTheMeasuredExtension() {
        val go = state(0)
        val back = state(4)
        val g = SegmentGeometry(357f, 48f, 1f, 5)
        go.select(4)
        back.select(0)
        var peak = 0f
        repeat(36) { n ->
            go.advance(1f / 120f)
            back.advance(1f / 120f)
            assertEquals(go.right, 5f - back.left, .0001f)
            assertEquals(go.left, 5f - back.right, .0001f)
            if (n == 0) {
                assertEquals(4f * 270f / (120f * 120f), go.left, .00001f)
                assertEquals(1f + 4f * 580f / (120f * 120f), go.right, .00001f)
            }
            val extension = go.right - go.left - 1f
            peak = maxOf(peak, extension)
            g.update(go)
            assertEquals(41f * (1f - .14f * extension.coerceIn(0f, .5f)), g.h, .0001f)
        }
        assertTrue("The leading edge must visibly outrun the tail", peak > .5f)
        settle(go)
        settle(back)
        assertEquals(4.5f, go.center, 0f)
        assertEquals(.5f, back.center, 0f)
    }

    @Test fun pressSquashesAndBothWallsPinTheOuterEdgeWithQuarterResistance() {
        val g = SegmentGeometry(357f, 48f, 1f, 5)
        val m = state(2)
        m.press(true)
        settle(m)
        g.update(m)
        assertEquals(70f * 1.025f, g.w, .0001f)
        assertEquals(41f * .94f, g.h, .0001f)
        for (left in listOf(true, false)) {
            val start = if (left) 0 else 4
            val wall = state(start)
            wall.drag(if (left) -.8f else 4.8f, 0f, 70f, start.toFloat())
            assertEquals(.8f, wall.right - wall.left, .0001f)
            g.update(wall)
            if (left) assertEquals(g.gap, g.left, .0001f) else assertEquals(357f - g.gap, g.right, .0001f)
            assertTrue(g.h > g.restHeight)
            wall.drag(if (left) -500f else 500f, 0f, 70f, start.toFloat())
            assertEquals(.68f, wall.right - wall.left, .0001f)
            wall.release(start, 0f, 70f)
            settle(wall)
            g.update(wall)
            assertEquals(70f, g.w, .0001f)
            assertEquals(41f, g.h, .0001f)
        }
    }

    @Test fun customHasNoFalseOffSelectionAndAppearsInPlaceAtNewPreset() {
        val m = state(-1)
        val g = SegmentGeometry(357f, 48f, 1f, 5)
        assertEquals(0f, m.presence, 0f)
        m.select(3)
        g.update(m)
        assertEquals(.76f * g.slot, g.w, .0001f)
        assertEquals(3.5f, m.center, .0001f)
        repeat(5) { assertTrue(m.advance(1f / 120f)) }
        g.update(m)
        assertTrue(m.presence > 0f && m.presence < 1f)
        assertEquals((.76f + .24f * m.presence) * g.restHeight, g.h, .0001f)
        settle(m)
        assertEquals(1f, m.presence, 0f)
        m.select(-1)
        assertTrue(m.advance(1f / 60f))
        assertEquals(3.5f, m.center, .0001f)
        settle(m)
        assertEquals(0f, m.presence, 0f)
        m.select(1)
        assertEquals(1.5f, m.center, .0001f)
    }

    @Test fun dividerSmoothlyDisappearsAtEitherEdgeAndRecoversWhenHidden() {
        assertEquals(0f, segmentDivider(-1f, 100f), 0f)
        assertEquals(0f, segmentDivider(0f, 100f), 0f)
        assertEquals(.15625f, segmentDivider(10.5f, 100f), .0001f)
        assertEquals(.5f, segmentDivider(21f, 100f), .0001f)
        assertEquals(1f, segmentDivider(42f, 100f), 0f)
        assertEquals(1f, segmentDivider(500f, 100f), 0f)
        val g = SegmentGeometry(357f, 48f, 1f, 5)
        g.update(state(2))
        for (i in 1..4) {
            assertEquals(if (i in 2..3) 0f else 1f, g.divider(i, 1f), .0001f)
            assertEquals(1f, g.divider(i, 0f), 0f)
        }
        val m = state(2)
        m.drag(2.21f, 0f, 70f, 2f)
        g.update(m)
        assertEquals(.5f, g.divider(2, 1f), .0001f)
        assertEquals(0f, g.divider(3, 1f), .0001f)
    }

    @Test fun rtlIsAnInvolutionEvenForNegativeOptionIdsAndCustomTimers() {
        val ids = listOf(-1, 0, 1, 2, 3)
        for (rtl in listOf(false, true)) for (i in ids.indices) {
            val physical = physicalSlot(i, ids.size, rtl)
            assertEquals(if (rtl) ids.lastIndex - i else i, physical)
            assertEquals(i, physicalSlot(physical, ids.size, rtl))
        }
        assertEquals(4, physicalSlot(ids.indexOf(-1), ids.size, true))
        assertEquals(-1, physicalSlot(ids.indexOf(45), ids.size, true))
        assertEquals(-1, physicalSlot(-1, ids.size, false))
    }

    @Test fun velocityChangesSignImmediatelyAndHandsOffCappedInDpPerSecond() {
        val m = state()
        assertEquals(3, m.drag(3.1f, 1200f, 60f, 0f))
        assertTrue(m.tilt(60f) > 0f && m.right - m.left > 1f)
        assertEquals(0, m.drag(3f, -800f, 60f, 0f))
        assertTrue(m.tilt(60f) < 0f)
        assertEquals(2, m.drag(.7f, -9999f, 60f, 0f))
        m.release(1, -9999f, 60f)
        assertEquals(-30f, m.velocity, 0f)
        settle(m)
        assertEquals(1.5f, m.center, 0f)
        m.drag(4.05f, 5000f, 72f, 1f)
        m.release(4, 5000f, 72f)
        assertEquals(25f, m.velocity, 0f)
        settle(m)
        assertEquals(4.5f, m.center, 0f)
    }

    @Test fun lowHasOnlyCriticalTranslationWhileMinimumAndReducedSnapEverything() {
        val m = state(0, SegmentMotion.Critical)
        m.select(4)
        var previous = m.center
        repeat(20) {
            m.advance(1f / 120f)
            assertEquals(1f, m.right - m.left, .0001f)
            assertTrue(m.center >= previous && m.center <= 4.5f)
            previous = m.center
        }
        settle(m)
        m.drag(2.3f, 9999f, 70f, 4f)
        assertEquals(1f, m.right - m.left, .0001f)
        m.configure(SegmentMotion.Elastic)
        m.drag(1.78f, -9999f, 70f, 4f)
        m.configure(SegmentMotion.Snap)
        assertEquals(1.78f, m.left, .0001f)
        assertEquals(1f, m.right - m.left, .0001f)
        m.release(2, 1800f, 70f)
        assertFalse(m.advance(1f / 60f))
        assertEquals(2.5f, m.center, 0f)
        assertEquals(0f, m.press, 0f)
        m.select(-1)
        assertEquals(0f, m.presence, 0f)
    }

    @Test fun extremeVelocityOnTinySplitScreenCellsCannotInvertTheCrystal() {
        for (slot in listOf(8f, 16f, 24f, 36f, 48f)) for (sign in listOf(-1f, 1f)) {
            val m = state(2)
            m.drag(2f - .1f * sign, 1800f * sign, slot, 2f)
            m.release(2, 1800f * sign, slot)
            assertEquals(1800f * sign / slot, m.velocity, .0001f)
            repeat(90) {
                m.advance(1f / 120f)
                assertTrue("Inverted: $slot", m.right - m.left >= .6799f)
            }
            settle(m)
            assertEquals(2.5f, m.center, 0f)
        }
    }

    @Test fun allRefreshRatesStopEvenAfterAReversalAndAHeldDrag() {
        for (hz in listOf(24, 30, 60, 90, 120, 144, 240)) for (mode in SegmentMotion.entries) {
            val m = state(0, mode)
            m.select(4)
            repeat(3) { m.advance(1f / hz) }
            m.select(1)
            settle(m, hz)
            m.drag(2.5f, 1750f, 52f, 1f)
            settle(m, hz)
            assertTrue(abs(m.tilt(52f)) < .001f)
            m.release(3, 0f, 52f)
            settle(m, hz)
            assertEquals(3.5f, m.center, 0f)
        }
    }
}
