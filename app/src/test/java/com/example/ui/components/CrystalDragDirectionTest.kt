package com.example.ui.components

import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class CrystalDragDirectionTest {
    @Test fun pulseDirectionFlipsImmediatelyButTheHandCanHoldABendWithoutFrames() {
        for (hz in listOf(30, 60, 90, 120, 144)) {
            val lens = CrystalLens(.5f)
            lens.touch(true, 2200f, dyDp = -30f)
            assertEquals(1f, lens.pull.direction, 0f)
            assertTrue(lens.pull.vertical < -.9f)
            lens.advance(1f / hz)
            lens.touch(true, -360f, dyDp = 18f)
            assertTrue(lens.pull.direction < 0f)
            val held = lens.pull.vertical
            assertTrue(held > .8f)
            repeat(hz) { lens.advance(1f / hz) }
            assertFalse(lens.advance(1f / hz))
            assertEquals(held, lens.pull.vertical, 0f)
            assertEquals(0f, lens.pull.direction, 0f)
            lens.touch(false)
            assertTrue(lens.advance(1f / hz))
            repeat(hz) { lens.advance(1f / hz) }
            assertFalse(lens.advance(1f / hz))
            assertEquals(0f, lens.pull.vertical, 0f)
        }
    }

    @Test fun interStopTravelNeverLeaksIntoCommitsAndGapIsRespectedInBothDirections() {
        for (reverse in listOf(false, true)) for (reduced in listOf(false, true)) {
            val track = CrystalTrack(720f, 2f, reverse)
            val state = CialloSliderState(CrystalScale(0f..1f, 3, true, .25f, null), reverse, true, .25f, .75f)
            state.bind(.25f, .75f, reduced)
            var commits = 0
            val values = mutableListOf<Pair<Float, Float>>()
            state.onRangeChange = { a, b -> values += a to b }
            state.onFinished = { commits++ }
            state.begin(0)
            state.drag(.31f, track, 2f, if (reverse) -520f else 520f, 200L, -30f)
            assertTrue(values.isEmpty())
            assertEquals(.31f, state.startLens.position, .0001f)
            if (reduced) assertEquals(0f, state.startLens.pull.vertical, 0f)
            else assertEquals(reverse, state.startLens.pull.direction < 0f)
            state.release()
            repeat(100) { state.startLens.advance(1f / 60f) }
            assertEquals(0, commits)
            assertEquals(.25f, state.startLens.position, 0f)
            state.begin(0)
            state.drag(.92f, track, 2f, 200f, 300L, 19f)
            assertEquals(.5f, state.startLens.position, 0f)
            assertEquals(.75f, state.lens(1).position, 0f)
            state.release()
            assertEquals(listOf(.5f to .75f), values)
            assertEquals(1, commits)
        }
    }

    @Test fun physicalDragAndReductionDoNotDisplaceTheChosenCellOrFreezeStretch() {
        val p = LiquidSegmentPhysics().apply { resize(308f, 48f, 5, 0); beginDrag(1f) }
        p.dragBy(97f, 1600f, false, 18f)
        assertEquals(3, p.index)
        assertTrue(p.right.x - p.left.x > p.slotWidth)
        assertTrue(p.pull.vertical > 0f)
        assertEquals(161f, p.left.x, .001f)
        p.dragBy(-4f, -450f, false, -18f)
        assertTrue(p.pull.direction < 0f)
        assertTrue(p.pull.vertical < 0f)
        assertEquals(217f, p.right.x, .001f)
        repeat(300) { p.step(1f / 120) }
        assertFalse(p.step(1f / 120))
        assertTrue(p.pull.vertical < 0f)
        assertEquals(157f, p.left.x, .001f)
        p.silence()
        assertEquals(157f, p.left.x, .001f)
        assertEquals(0f, p.pull.vertical, 0f)
        p.dragBy(40_000f, 10000f, true, -20f)
        assertEquals(4, p.index)
        assertEquals(304f, p.right.x, .001f)
        p.dragBy(-100_000f, -6000f, false, -1000f)
        assertEquals(0, p.index)
        assertTrue(p.left.x >= 0f && p.right.x > p.left.x)
        assertTrue(abs(p.pull.vertical) <= 1f)
        p.endDrag(2)
        repeat(300) { p.step(1f / 60f) }
        assertFalse(p.step(1f / 60f))
        assertEquals(154f, p.center, .001f)
        assertEquals(0f, p.pull.vertical, 0f)
    }
}
