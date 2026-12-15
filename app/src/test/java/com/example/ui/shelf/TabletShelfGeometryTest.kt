package com.example.ui.shelf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabletShelfGeometryTest {
    @Test fun portraitAndLandscapeUseNetWidth() {
        assertEquals(4, adaptiveShelfColumns(800f - 32f, false, false))
        assertEquals(7, adaptiveShelfColumns(1280f - 84f - 32f, true, false))
        assertEquals(8, adaptiveShelfColumns(1440f - 84f - 32f, true, false))
    }

    @Test fun landscapeArchiveTightensThePreviouslySupportedSplitWidths() {
        for (w in listOf(760f, 920f, 1120f, 1280f, 1600f)) {
            val width = (w - 24f) * .62f
            val previousBays = if (width >= 684f) 9 else if (width >= 568f) 8 else 7
            val previousPitch = width / previousBays
            val pitch = shelfDisplayPitch(width)
            assertTrue(pitch in 50f..58f)
            assertTrue(pitch <= previousPitch * .8f)
        }
    }

    @Test fun landscapePitchResizesContinuouslyAndStaysBounded() {
        assertEquals(50f, shelfDisplayPitch(456f), .001f)
        assertEquals(778f / 14f, shelfDisplayPitch(778f), .001f)
        assertEquals(58f, shelfDisplayPitch(1400f), .001f)
        for (width in 456..1400) {
            val increase = shelfDisplayPitch(width + 1f) - shelfDisplayPitch(width.toFloat())
            assertTrue(increase in 0f..0.072f)
        }
    }

    @Test fun hingeCentersGutterAfterRailAndKeepsPairs() {
        // Hinge is centered on the physical display but NOT on the grid's available viewport.
        val grid = checkNotNull(hingeShelfGrid(1196f, 546f, 566f, 16f))
        val gridWidth = 1196f - grid.left - grid.right
        val center = grid.left + gridWidth / 2f
        assertEquals(556f, center, .001f)
        assertTrue(center - grid.gap / 2f < 546f)
        assertTrue(center + grid.gap / 2f > 566f)
        assertEquals(0, adaptiveShelfColumns(gridWidth, true, true, grid.gap) % 2)
        assertNull(hingeShelfGrid(700f, 0f, 2f, 16f))
    }

    @Test fun searchPreservesPhoneDensityAndUsesAvailableDesktopWidth() {
        assertEquals(1, shelfSearchColumns(914f, false, true))
        assertEquals(2, shelfSearchColumns(760f, true, false))
        assertEquals(2, shelfSearchColumns(900f, true, true))
        assertEquals(3, shelfSearchColumns(1156f, true, true))
    }

    @Test fun ghostRemainsUnderCapEvenAtPeakLift() {
        val scale = shelfGhostScale(428f, 594f, 2f)
        assertTrue(428f * scale * 1.08f <= 220.001f)
        assertTrue(594f * scale * 1.08f <= 304.001f)
        assertEquals(1f, shelfGhostScale(90f, 120f, 1f), .001f)
    }
}
