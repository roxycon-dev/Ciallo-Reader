package com.example.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import com.example.ui.components.ChartTicks
import com.example.ui.components.trendPoints
import com.example.ui.components.trendTangents
import com.example.ui.wenku.WenkuTokens
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class ReadingInkTest {
    @Test fun inkNeverOvershootsOrInventsPeaksAtZeroAndPlateaus() {
        assertTrue(trendTangents(emptyList()).isEmpty())
        assertEquals(0f, trendTangents(listOf(Offset(24f, 38f))).single(), 0f)
        val random = kotlin.random.Random(71)
        val samples = listOf(
            listOf(0L, 0L), listOf(1L, 2L), listOf(1L, 100L, 100L, 0L),
            listOf(1L, 1L, 2L, 1100L, 1101L, 1101L, 10L, 0L),
            listOf(0L, Long.MAX_VALUE, 7L, 0L, Long.MAX_VALUE),
        ) + List(80) { List(30) { if (random.nextInt(4) == 0) 0L else random.nextLong(50000L) } }
        for (sample in samples) {
            val points = trendPoints(sample.map { "" to it }, 560f, 218f, 8f)
            val m = trendTangents(points)
            assertTrue(m.all { it.isFinite() })
            for (i in 0 until points.lastIndex) {
                val a = points[i].y
                val b = points[i + 1].y
                val dx = points[i + 1].x - points[i].x
                var previous = a
                for (j in 1..50) {
                    val t = j / 50f
                    val s = 1f - t
                    val y = a * s * s * (1 + 2*t) + b * t * t * (1 + 2*s) +
                        dx * (m[i] * t * s * s - m[i + 1] * t * t * s)
                    assertTrue(y in (minOf(a,b) - .001f)..(maxOf(a,b) + .001f))
                    if (a == b) assertTrue(abs(y - a) < .001f)
                    if (a < b) assertTrue(y + .001f >= previous)
                    if (a > b) assertTrue(y - .001f <= previous)
                    previous = y
                }
            }
        }
    }

    @Test fun dragTicksOncePerNewSlotAndLimitsRapidMotion() {
        val gate = ChartTicks(-1)
        assertTrue(gate.accept(1, 0))
        assertFalse(gate.accept(1, 64))
        assertTrue(gate.accept(2, 65))
        assertFalse(gate.accept(3, 80))
        assertFalse(gate.accept(3, 110))
        assertTrue(gate.accept(2, 120))
        gate.sync(-1)
        assertTrue(gate.accept(2, 220))
    }

    @Test fun storageInksPreserveDataAndStayDistinctAgainstBothPanels() {
        for (dark in listOf(false, true)) {
            val items = storageInks(StorageBreakdown(8, 20, 12, 60), dark)
            assertEquals(listOf(8L,20L,12L,60L), items.map { it.bytes })
            assertEquals(4, items.map { it.color }.distinct().size)
            val panel = (if (dark) WenkuTokens.PanelDark else WenkuTokens.PanelLight).luminance()
            for (item in items) {
                val ink = item.color.luminance()
                assertTrue((maxOf(panel, ink) + .05f) / (minOf(panel, ink) + .05f) >= 3f)
            }
            assertEquals(3, storageInks(StorageBreakdown(0, 2, 0, 0), dark).size)
        }
    }
}
