package com.example.ui.comic

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.example.ui.reader.TouchAction
import com.example.ui.reader.TouchZone
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class ComicOpticsW5Test {
    @Test fun cameraAndApertureShareOneWorldSpaceClockEvenAcrossUnequalPanels() {
        val start = ComicPanelFocus(Rect(20f, 40f, 180f, 240f), 8f, 1f, 0, 6)
        val end = ComicPanelFocus(Rect(240f, 340f, 340f, 480f), 4f, 1f, 1, 6)
        val origin = Offset(180f, 260f)
        val a = ComicPanelCamera(2f, (origin - start.frame.center) * 2f)
        val b = ComicPanelCamera(3.25f, (origin - end.frame.center) * 3.25f)
        for (i in 0..120) {
            val t = i / 120f
            val pose = comicPanelCameraAt(a, b, t, 1f, touring = true)
            val focus = comicPanelFocusAt(start, end, t)!!
            val hole = focus.project(origin, pose)
            assertTrue(hole.isFinite && !hole.isEmpty)
            val lead = (hole.center - origin) / pose.scale
            assertTrue(lead.getDistance() <= 8.501f)
            if (i == 60) {
                assertTrue(lead.x > 0f && lead.y > 0f)
                assertEquals(8.5f, lead.getDistance(), .001f)
            }
            if (i == 0 || i == 120) assertEquals(0f, lead.getDistance(), .001f)
            assertEquals(8f - 4f * t, focus.radius, .0001f)
            assertEquals(20f + 220f * t + lead.x, focus.frame.left, .001f)
            assertEquals(if (i < 60) 0 else 1, focus.index)
        }
        assertEquals(sqrt(2f * 3.25f) * .915f, comicPanelCameraAt(a, b, .5f, 1f, true).scale, .0001f)
        assertEquals(sqrt(2f * 3.25f), comicPanelCameraAt(a, b, .5f, 1f, false).scale, .0001f)
        assertEquals(a, comicPanelCameraAt(a, b, 0f, 1f, true))
        assertEquals(b, comicPanelCameraAt(a, b, 1f, 1f, true))
        assertNull(comicPanelFocusAt(start, null, 1f))
        assertEquals(.75f, comicPanelFocusAt(start, null, .25f)!!.light, .001f)
    }

    @Test fun interruptedSpotlightContinuesFromTheActualDisplayedFrame() {
        val a = ComicPanelFocus(Rect(0f, 0f, 100f, 190f), 10f, 1f, 0, 4)
        val b = ComicPanelFocus(Rect(220f, 140f, 310f, 300f), 7f, 1f, 1, 4)
        val interrupted = comicPanelFocusAt(a, b, .42f)
        assertEquals(interrupted, comicPanelFocusAt(interrupted, a, 0f))
        assertEquals(a, comicPanelFocusAt(interrupted, a, 1f))
        assertEquals(.2f, comicPanelFocusAt(null, b, .2f)!!.light, .001f)
    }

    @Test fun physicalPageBandsAreInstantAndTheCentreAndExplicitCommandsKeepZoom() {
        val size = Size(360f, 560f)
        val config = ComicReaderConfig(direction = ComicDirection.LTR)
        for (direction in listOf(ComicDirection.LTR, ComicDirection.RTL)) {
            val c = config.copy(direction = direction)
            assertTrue(comicImmediateTurn(Offset(20f, 225f), size, c, true))
            assertTrue(comicImmediateTurn(Offset(334f, 225f), size, c, false))
            assertFalse(comicImmediateTurn(Offset(180f, 225f), size, c, false))
            assertFalse(comicImmediateTurn(Offset(90f, 225f), size, c, true))
        }
        assertFalse(comicImmediateTurn(Offset(24f, 225f), size, config.copy(gestureTapLeft = ComicGestureAction.SETTINGS), false))
        val vertical = config.copy(mode = ComicMode.WEBTOON)
        assertTrue(comicImmediateTurn(Offset(180f, 530f), size, vertical, false))
        assertFalse(comicImmediateTurn(Offset(20f, 280f), size, vertical, false))
        val custom = config.withTouchZones(listOf(TouchZone(id = "now", tap = TouchAction.NEXT)))
        assertTrue(comicImmediateTurn(Offset(180f, 280f), size, custom, false))
    }

    @Test fun everyQuarterTurnRoundTripsToThePreSplitPreRotationCropDomain() {
        val crop = floatArrayOf(.12f, .23f, .91f, .68f)
        assertArrayEquals(floatArrayOf(.32f, .12f, .77f, .91f), comicCropRotate(crop, 90), .00001f)
        for (book in listOf(0, 90, 180, 270)) for (page in listOf(-90, 0, 90, 180, 270)) {
            val angle = book + page
            assertArrayEquals(crop, comicCropRotate(comicCropRotate(crop, angle), -angle), .00001f)
        }
        assertArrayEquals(floatArrayOf(0f, 0f, 1f, 1f), comicCropRotate(floatArrayOf(Float.NaN), 90), 0f)
    }

    @Test fun liveCanvasStaysRegisteredAndOffscreenHandlesRemainReachable() {
        val safe = Rect(10f, 60f, 350f, 600f)
        val image = Size(300f, 420f)
        val fit = Rect(24f, 65f, 324f, 485f)
        assertEquals(fit, comicCropFrame(image, safe, fit))
        for (rect in listOf(null, Rect(-100f, -700f, 300f, 1900f), Rect(155f, 30f, 355f, 405f))) {
            val frame = comicCropFrame(image, safe, rect)!!
            assertTrue(frame.left >= safe.left && frame.top >= safe.top)
            assertTrue(frame.right <= safe.right + .001f && frame.bottom <= safe.bottom + .001f)
            val source = rect?.size ?: image
            assertEquals(source.width / source.height, frame.width / frame.height, .001f)
        }
        assertNull(comicCropFrame(image, Rect.Zero, null))
    }

    @Test fun correctionRetainsTheSharedLeafForEveryFrameInBothDirections() {
        val left = Rect(20f, 60f, 180f, 460f)
        val right = Rect(180f, 60f, 340f, 460f)
        for (sign in listOf(-1f, 1f)) {
            val a = if (sign > 0) left else right
            val b = if (sign > 0) right else left
            for (i in 0..120) {
                val t = i / 120f
                val bridge = comicLeafPose(a, b, sign, t, 360f)!!
                val loose = comicLeafPose(b, null, sign, t, 360f)!!
                val entering = comicLeafPose(null, a, sign, t, 360f)!!
                assertEquals(1f, bridge.alpha, .001f)
                assertEquals(1f, loose.alpha + entering.alpha, .001f)
                assertEquals(a.center.x + sign * 160f * t, bridge.frame.center.x, .001f)
                assertTrue(abs(bridge.frame.width - 160f) < .001f)
                if (i == 60) assertEquals(180f, bridge.frame.center.x, .001f)
            }
            assertEquals(b, comicLeafPose(a, b, sign, 1f, 360f)!!.frame)
        }
        assertEquals(220, ComicPairDurationMs)
    }

    @Test fun perforationsScrollInBothDirectionsIndependentOfPageStops() {
        for (px in -200..200) {
            val phase = comicFilmPhase(px * .35f, 9f)
            assertTrue(phase in 0f..9f)
            assertEquals(phase, comicFilmPhase(px * .35f + 18f, 9f), .0001f)
        }
        assertEquals(8.75f, comicFilmPhase(-.25f, 9f), .001f)
        assertEquals(1f, comicFilmLift(0f), .001f)
        assertEquals(.75f, comicFilmLift(-.5f), .001f)
        assertEquals(0f, comicFilmLift(1f), .001f)
        assertEquals(0f, comicFilmPhase(Float.NaN, 9f), .001f)
    }

    @Test fun chapterRubberBandIsBoundedSymmetricAndHasNoPhantomNeighbor() {
        for (i in 1..200) {
            val value = i * 4f
            val stretch = comicChapterStretch(value)
            assertEquals(stretch, -comicChapterStretch(-value), .0001f)
            assertTrue(stretch < value && stretch < 96f)
            assertEquals(0f, comicChapterOutward(value, false, true), 0f)
            assertEquals(0f, comicChapterOutward(-value, true, false), 0f)
            assertEquals(-value, comicChapterOutward(-value, false, true), 0f)
        }
        assertEquals(32f, comicChapterStretch(48f), .001f)
        assertEquals(0, comicChapterEdgeTarget(-47f, false, true, 48f))
        assertEquals(1, comicChapterEdgeTarget(-48f, false, true, 48f))
    }
}
