package com.example.ui.reader.listening

import org.junit.Assert.*
import org.junit.Test

class HighlightGeometryTest {
    @Test fun adjacentWrappedBandsShareASeamWithoutOverlapping() {
        val first = highlightGeometry(8f, 0f, 95f, 20f, 100f, 2f, nextTop = 19f)
        val second = highlightGeometry(8f, 19f, 50f, 40f, 100f, 2f, previousBottom = 20f, nextTop = 41f)
        val third = highlightGeometry(8f, 41f, 90f, 62f, 100f, 2f, previousBottom = 40f)
        assertEquals(19.5f, first.bottom, .001f)
        assertEquals(first.bottom, second.top, .001f)
        assertEquals(second.bottom, third.top, .001f)
    }

    @Test fun inflatesAndClampsAtTheEdgesWithARoundedCorner() {
        val inner = highlightGeometry(12f, 10f, 20f, 30f, 100f, 2f)
        assertEquals(6f, inner.left, .001f)
        assertEquals(7f, inner.top, .001f)
        assertEquals(26f, inner.right, .001f)
        assertEquals(33f, inner.bottom, .001f)
        assertEquals(10f, inner.radius, .001f)
        val edges = highlightGeometry(0f, 0f, 100f, 100f, 100f, 1f)
        assertEquals(-2f, edges.left, .001f)
        assertEquals(102f, edges.right, .001f)
        assertEquals(6f, edges.radius, .001f)
    }
}
