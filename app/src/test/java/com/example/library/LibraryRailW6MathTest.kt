package com.example.library

import com.example.discover.discoverMark
import com.example.source.SearchBook
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryRailW6MathTest {
    private fun group(id: String, n: Int, loading: Boolean = false) =
        LibraryUiState.AggregateGroup(id, id, List(n) { SearchBook("$it", id, "Title $it", "") }, null, loading)

    @Test fun everyHeaderAndLastItemResolveToTheSameGroupAsTheJump() {
        val groups = listOf(group("a", 10), group("b", 0, true), group("c", 0),
            group("d", 3, true), group("e", 6), group("f", 7))
        for (leading in 0..1) for (expandedA in listOf(true, false)) for (expandedF in listOf(true, false)) {
            val expanded = mapOf("a" to expandedA, "f" to expandedF)
            val headers = aggregateHeaderOffsets(groups, expanded, leading)
            var index = leading
            // Header + content; partial results count as cards, never as loading placeholders.
            val sizes = listOf(if (expandedA) 11 else 8, 5, 2, 4, 7, 8)
            for ((group, size) in sizes.withIndex()) {
                assertEquals(index, headers[group])
                assertEquals(index, groupHeaderIndex(groups, group, expanded, leading))
                for (item in index until index + size) assertEquals(group, aggregateViewportGroup(headers, item))
                index += size
            }
            assertEquals(0, aggregateViewportGroup(headers, 0))
            assertEquals(groups.lastIndex, aggregateViewportGroup(headers, index + 1))
        }
        assertEquals(-1, aggregateViewportGroup(intArrayOf(), 0))
        assertEquals(0, groupHeaderIndex(emptyList(), 55))
    }

    @Test fun measuredPillsInterpolateAcrossDifferentWidthsAndMirrorInRtl() {
        val widths = listOf(83f, 144f, 96f)
        val gap = 6f
        val total = widths.sum() + 2 * gap
        for (frame in 0..80) {
            val phase = frame / 40f
            val ltr = discoverMark(3, phase, gap, total, false) { widths[it] }
            val rtl = discoverMark(3, phase, gap, total, true) { widths[it] }
            assertEquals(total, ltr.center + rtl.center, .001f)
            assertEquals(ltr.width, rtl.width, .001f)
            if (frame % 40 == 0) {
                val index = frame / 40
                assertEquals(widths[index], ltr.width, .001f)
                assertEquals(widths.take(index).sum() + index * gap, ltr.center - ltr.width / 2, .001f)
            }
        }
    }

    @Test fun railOnlyScrollsTheDistanceNeededAndClampsOversizedTargets() {
        assertEquals(30, sourceRevealOffset(50, 30, 30, 100, 140))
        assertEquals(10, sourceRevealOffset(10, 40, 30, 100, 140))
        assertEquals(65, sourceRevealOffset(110, 55, 30, 100, 140))
        assertEquals(140, sourceRevealOffset(230, 50, 30, 100, 140))
        assertEquals(0, sourceRevealOffset(0, 55, 0, 0, 0))
        assertEquals(20, sourceRevealOffset(20, 155, 0, 100, 140))
    }
}
