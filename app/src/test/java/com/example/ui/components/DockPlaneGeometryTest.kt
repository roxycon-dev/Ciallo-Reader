package com.example.ui.components

import androidx.compose.ui.unit.LayoutDirection
import com.example.discover.discoverMark
import com.example.ui.wenku.planeSwipeDestination
import com.example.ui.wenku.wenkuDirectSlant
import org.junit.Assert.*
import org.junit.Test

class DockPlaneGeometryTest {
    @Test fun bothEdgesLeadInTheRequestedDirectionAndSettleAfterRetargeting() {
        for (fps in listOf(30, 60, 90, 120, 144)) {
            val d = DockLensDynamics(0f)
            d.aim(4f)
            assertTrue(d.step(1f / fps))
            assertTrue("lead on right", d.right.x > d.left.x && d.left.x > 0f)
            repeat(fps / 8) { d.step(1f / fps) }
            d.aim(1f, -4.5f)
            assertEquals(-4.5f, d.right.v, 0f)
            assertEquals(-4.5f, d.left.v, 0f)
            var awake = true
            repeat(fps * 2) { if (awake) awake = d.step(1f / fps) }
            assertFalse("Ticker did not stop at $fps Hz", awake)
            assertEquals(1f, d.center, 0f)
            assertEquals(0f, d.extension, 0f)
            d.aim(0f)
            d.step(1f / fps)
            assertTrue("lead on left", d.left.x < d.right.x)
            d.aim(3f, snap = true)
            assertEquals(3f, d.center, 0f)
            assertFalse(d.step(.016f))
        }
    }

    @Test fun quarticLensConservesAreaAndNeverEscapesEitherEnd() {
        for (density in listOf(1f, 2.625f, 3.5f)) for (dp in listOf(296, 336, 536)) {
            val width = dp * density
            for (i in 0..160) for (strain in listOf(-1f, 0f, .25f, .68f, 4f)) {
                val center = i / 40f
                val collapse = i / 160f
                val target = (center + .5f).toInt().toFloat()
                fun sample(rtl: Boolean) = dockLensBounds(width, 56f * density, density, 5, rtl, collapse,
                    center, strain, target)
                val a = sample(false)
                val b = sample(true)
                val area = (width / 5 - 8 * density) * ((48f - 4f * collapse) * density)
                assertEquals(area, a.width * a.height, area * .00001f)
                assertTrue(a.centerX - a.width / 2 >= 0f && a.centerX + a.width / 2 <= width)
                assertTrue(a.height in 1f..56f * density)
                assertEquals(width, a.centerX + b.centerX, .001f)
                assertEquals(center, dockFingerSlot(a.centerX, width / 5, 5, LayoutDirection.Ltr), .0001f)
                assertEquals(center, dockFingerSlot(b.centerX, width / 5, 5, LayoutDirection.Rtl), .0001f)
                assertTrue(a.bridge in 0f..1f)
                if (center == target) assertEquals(0f, a.bridge, 0f)
            }
        }
    }

    @Test fun directCutAreaMatchesEveryFingerPositionWithNoOutOfBoundsVertex() {
        for (density in listOf(1f, 2.625f, 3f)) for (widthDp in listOf(128f, 320f, 540f, 960f)) {
            val width = widthDp * density
            for (i in 0..1000) {
                val p = i / 1000f
                val slant = wenkuDirectSlant(width, 180f * density, p)
                val top = width * p + slant / 2
                val bottom = top - slant
                assertTrue(top <= width + .001f && bottom >= -.001f)
                assertEquals(p, (top + bottom) / (2 * width), .00001f)
                if (i == 500) assertEquals(minOf(width, 180f * density), slant, .001f)
            }
        }
    }

    @Test fun swipeProjectionAndRtlStayInsideAdjacentDetents() {
        assertEquals(1, planeSwipeDestination(1, 2, .07f, 99f))
        assertEquals(2, planeSwipeDestination(1, 2, .15f, 2f))
        assertEquals(0, planeSwipeDestination(1, 2, -.45f, 0f))
        assertEquals(1, planeSwipeDestination(1, 2, -.45f, 4f))
        assertEquals(0, planeSwipeDestination(0, 2, -1f, -5f))
        assertEquals(2, planeSwipeDestination(2, 2, 1f, 5f))
        assertEquals(360f, dockReleaseSpeed(-20f, 360f, 16), 0f)
        assertEquals(-165f, dockReleaseSpeed(-330f, -400f, 70), 0f)
        assertEquals(0f, dockReleaseSpeed(700f, 480f, 100), 0f)
        assertEquals(0f, dockSlotVelocity(3f, Float.NaN, LayoutDirection.Ltr), 0f)
        assertEquals(-5f, dockSlotVelocity(4000f, 80f, LayoutDirection.Rtl), 0f)
        assertEquals(2.5f, dockSlotVelocity(-200f, 80f, LayoutDirection.Rtl), 0f)
    }

    @Test fun asymmetricLocalizedRailTracksBothCenterAndWidthInRtl() {
        val widths = floatArrayOf(48f, 112f, 84f)
        fun mark(f: Float, rtl: Boolean = false) = discoverMark(3, f, 6f, 256f, rtl) { widths[it] }
        assertEquals(24f, mark(0f).center, 0f)
        assertEquals(110f, mark(1f).center, 0f)
        assertEquals(214f, mark(2f).center, 0f)
        assertEquals(67f, mark(.5f).center, 0f)
        assertEquals(80f, mark(.5f).width, 0f)
        for (i in 0..200) {
            val f = i / 100f
            assertEquals(256f, mark(f).center + mark(f, true).center, .001f)
            assertTrue(mark(f).width in 48f..112f)
        }
    }
}
