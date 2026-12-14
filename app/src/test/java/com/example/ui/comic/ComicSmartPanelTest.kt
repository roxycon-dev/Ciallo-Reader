package com.example.ui.comic

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.*
import org.junit.Test

class ComicSmartPanelTest {
    private val white = 0xfff8f7f3.toInt()
    private val ink = 0xff243542.toInt()
    private val pixels = IntArray(120 * 160) { white }

    private fun panel(x0: Int, y0: Int, x1: Int, y1: Int, frame: Boolean = false) {
        for (y in y0 until y1) for (x in x0 until x1) {
            if (!frame || x == x0 || x == x1 - 1 || y == y0 || y == y1 - 1) pixels[y * 120 + x] = ink
        }
    }

    private fun detect(rtl: Boolean = false) = projectComicPanels(120, 160, pixels, rtl)

    @Test fun thinFramesAndSolidPanelsAreReadByRowThenByDirection() {
        panel(5, 6, 57, 76, frame = true)
        panel(62, 6, 115, 76)
        panel(5, 80, 57, 153)
        panel(62, 80, 115, 153, frame = true)
        val panels = detect()
        assertEquals(4, panels.size)
        assertEquals(Rect(5 / 120f, 6 / 160f, 57 / 120f, 76 / 160f), panels[0])
        assertEquals(listOf(panels[1], panels[0], panels[3], panels[2]), detect(true))
    }

    @Test fun wideFirstPanelOverTwoUnequalPanelsAndTransparentGutters() {
        pixels.fill(0)
        panel(0, 0, 120, 70)
        panel(0, 74, 40, 160)
        panel(46, 74, 120, 160)
        val panels = detect(true)
        assertEquals(3, panels.size)
        assertEquals(1f, panels[0].width, .001f)
        assertTrue(panels[1].width > panels[2].width)
        val cruise = ComicPanelCruise().apply { frames = panels }
        assertEquals(1, cruise.nearest(Offset(.7f, .8f)))
        assertEquals(2, cruise.nearest(Offset(.1f, .8f)))
    }

    @Test fun noFalseTourForSplashLetteringTinyDetailsOrBadSamples() {
        assertTrue(detect().isEmpty())
        panel(0, 0, 120, 160)
        assertTrue(detect().isEmpty())
        pixels.fill(white)
        for (y in 4..140 step 12) for (x in 3..112 step 7) panel(x, y, x + 2, y + 7)
        assertTrue(detect().isEmpty())
        pixels.fill(white)
        panel(1, 1, 8, 8)
        panel(20, 20, 100, 120)
        assertTrue(detect().isEmpty())
        assertTrue(projectComicPanels(256, 256, pixels, false).isEmpty())
        assertTrue(projectComicPanels(Int.MAX_VALUE, 2, pixels, false).isEmpty())
    }
}
