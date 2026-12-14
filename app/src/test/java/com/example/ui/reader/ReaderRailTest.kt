package com.example.ui.reader

import org.junit.Assert.*
import org.junit.Test

class ReaderRailTest {
    @Test fun precachedReferencesSurvivePendingFailedAndSupersededRequests() {
        val gate = ReaderHandoff<Any>()
        assertNull(gate.returnPoint())
        val first = Any()
        assertTrue(gate.present(4, 4, first, 731))
        // 5 is loading. Before it returns, a request for 6 supersedes it.
        assertFalse(gate.present(6, 5, Any(), 0))
        gate.recordScroll(5, 900)
        assertSame(first, gate.page)
        assertEquals(4 to 731, gate.returnPoint())
        // Failed request: return to 4, then take a cached backward turn to 3.
        assertTrue(gate.present(4, 4, first, 731))
        val third = Any()
        assertFalse(gate.present(3, 3, third, Int.MAX_VALUE))
        assertSame(first, gate.page)
        assertTrue(gate.present(3, 3, third, 689))
        assertSame(third, gate.page)
        gate.recordScroll(4, 0)
        assertEquals(3 to 689, gate.returnPoint())
        gate.recordScroll(3, 44)
        assertEquals(3 to 44, gate.returnPoint())
        assertEquals(180L, READER_HANDOFF_DELAY_MILLIS)
    }

    @Test fun stableKeysRoundTripWhenNeighboursEnterAndLeaveTheWindow() {
        val a = ReaderSection(8, intArrayOf(18, 120, 400, 63))
        val b = ReaderSection(9, intArrayOf(25, 900, 530, 2, 404, 83))
        val c = ReaderSection(10, intArrayOf(29, 561, 72))
        val d = ReaderSection(11, intArrayOf(39, 166, 52))
        val first = ReaderRail(listOf(a, b, c), 9)
        val reverse = ReaderRail(listOf(b, c, d), 10)
        for (section in listOf(a, b, c, d)) {
            val rail = ReaderRail(listOf(section), section.chapter)
            for (pixel in 0 until section.height) {
                val anchor = rail.anchor(pixel)
                assertEquals(pixel, rail.localPixel(section.key(anchor.index), anchor.offset))
            }
        }
        val key = b.key(2)
        assertSame(b, first.sectionFor(key))
        assertSame(b, reverse.sectionFor(key))
        assertEquals(1_003, first.localPixel(key, 78))
        assertNull(reverse.localPixel(key, 78))
        assertNull(reverse.sectionFor(a.key(2)))
        assertNull(first.sectionFor(b.key(200)))
        assertEquals(ReaderRailAnchor(a.rows + 2, 78), first.anchor(1_003))
        assertEquals(ReaderRailAnchor(b.rows, 0), reverse.anchor(0))
    }

    @Test fun beyondNearestKeyMapAnchorUsesTheSameMeasuredRowAndOffsetInBothDirections() {
        val previous = ReaderSection(20, IntArray(201) { 23 })
        val active = ReaderSection(21, IntArray(15) { 77 })
        val next = ReaderSection(22, IntArray(10) { 61 })
        val all = ReaderRail(listOf(previous, active, next), 21)
        val after = ReaderRail(listOf(active, next), 22)
        // A natural crossing can already have the next chapter at the top.
        assertEquals(ReaderRailAnchor(201 + 15 + 2, 89), all.movedAnchor(next.key(2), 17, 89))
        assertEquals(ReaderRailAnchor(17, 89), after.movedAnchor(next.key(2), 218, 89))
        assertNull(after.movedAnchor(previous.key(0), 0, 89))
        assertNull(after.movedAnchor(next.key(2), 117, 20))
        assertNull(after.movedAnchor(next.key(2), 17, 20))
    }

    @Test fun chapterPullKeepsFingerSpaceSeparateFromRubberBandAndReducedMotion() {
        val pull = ReaderBoundaryPull()
        pull.drag(-242f, 1600f, reduced = false)
        assertEquals(1, pull.direction)
        assertEquals(-242f, pull.raw, 0f)
        assertEquals(com.example.ui.components.rubberBandDisplacement(-242f, 1600f), pull.offset, .01f)
        assertTrue(pull.offset > -242f && pull.offset < 0f)
        pull.drag(242f, 1600f, reduced = true)
        assertEquals(-1, pull.direction)
        assertEquals(242f, pull.raw, 0f)
        assertEquals(0f, pull.offset, 0f)
        pull.reset()
        assertEquals(0, pull.direction)
        assertEquals(0f, pull.raw, 0f)
    }

    @Test fun hugeChaptersAndExtremeDimensionsNeverWrapOffsets() {
        val long = ReaderSection(333, IntArray(20_000) { 1_569 })
        val rail = ReaderRail(listOf(long), 333)
        assertEquals(ReaderRailAnchor(19_999, 1_568), rail.anchor(Int.MAX_VALUE))
        assertEquals(ReaderRailAnchor(0, 0), rail.anchor(-100))
        val bad = ReaderSection(42, intArrayOf(120, Int.MAX_VALUE, 41))
        assertEquals(Int.MAX_VALUE - 1, bad.height)
        assertTrue(bad.rowAt(Int.MAX_VALUE) in 0 until bad.rows)
    }
}
