package com.example.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class ReadingInkMorphTest {
    @Test fun commonCubicMeshIncludesEveryKnotAndDoesNotInventPeaks() {
        val random = kotlin.random.Random(884)
        val mesh = ReadingInkMorph
        assertEquals(115, mesh.knots.size)
        assertTrue(mesh.resample(emptyList()).all { it == 1f })
        assertTrue(mesh.resample(listOf("a" to Long.MAX_VALUE)).all { it == 0f })
        for (n in listOf(14, 30, 12)) repeat(15) {
            val series = List(n) { i -> "$i" to if (i % 3 == 0) 0L else random.nextLong(500000L) }
            val samples = mesh.resample(series)
            assertEquals(mesh.size, samples.size)
            val points = trendPoints(series, 1f, 1f, 0f)
            val slopes = trendTangents(points)
            for (i in 0 until points.lastIndex) {
                val a = points[i]
                val b = points[i + 1]
                assertEquals(a.y, mesh.ordinate(samples, a.x), .000001f)
                for (j in 0..48) {
                    val t = j / 48f
                    val u = 1f - t
                    val y = mesh.ordinate(samples, a.x + t * (b.x - a.x))
                    val expected = a.y * u * u * (1f + 2f * t) + b.y * t * t * (1f + 2f * u) +
                        (b.x - a.x) * (slopes[i] * t * u * u - slopes[i + 1] * t * t * u)
                    assertTrue(y in minOf(a.y, b.y) - .000004f..maxOf(a.y, b.y) + .000004f)
                    assertEquals(expected, y, .000005f)
                }
            }
        }
    }

    @Test fun interruptingMidMorphPreservesBothCurvesAndTicketClampsAtEitherEdge() {
        val mesh = ReadingInkMorph
        fun data(n: Int) = mesh.resample(List(n) { "$it" to (it % 4).toLong() })
        val w = data(14)
        val m = data(30)
        val y = data(12)
        val current = FloatArray(mesh.size)
        val next = FloatArray(mesh.size)
        for (i in 0..60) {
            mesh.interpolate(w, m, i / 60f, current)
            mesh.interpolate(current, y, 0f, next)
            assertArrayEquals(current, next, 0f)
            for (step in 0..100) {
                val t = i / 60f
                val x = step / 100f
                val expected = (1f - t) * mesh.ordinate(w, x) + t * mesh.ordinate(m, x)
                assertEquals(expected, mesh.ordinate(next, x), .000001f)
            }
        }
        assertEquals(0, chartTicketLeft(0f, 300, 42, 110))
        assertEquals(116, chartTicketLeft(.5f, 300, 42, 110))
        assertEquals(190, chartTicketLeft(1f, 300, 42, 110))
        assertEquals(0, chartTicketLeft(Float.NaN, 0, 100, 120))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h840dp-320dpi")
class TrendPeriodEntryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun interruptedClockRestartsOnActualFrame() {
        fun data(n: Int) = ReadingInkMorph.resample(List(n) { "$it" to (it % 3).toLong() })
        val w = data(14)
        val m = data(30)
        val y = data(12)
        val ink = TrendInk(w)
        var target by mutableStateOf(w)
        compose.mainClock.autoAdvance = false
        compose.setContent { LaunchedEffect(target) { ink.moveTo(target) } }
        compose.mainClock.advanceTimeByFrame()
        fun retarget(next: FloatArray) {
            compose.runOnIdle {
                target = next
                // With autoAdvance off, publish the state change before advancing
                // the animation clock; otherwise the first frame just flushes it.
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            }
        }
        retarget(m)
        compose.mainClock.advanceTimeBy(176)
        val during = compose.runOnIdle {
            assertTrue("Expected a running morph after 176 ms, got ${ink.progress}",
                ink.progress > 0f && ink.progress < 1f)
            FloatArray(w.size).also(ink::frame)
        }
        retarget(y)
        compose.mainClock.advanceTimeByFrame()
        val interrupted = compose.runOnIdle { FloatArray(w.size).also(ink::frame) }
        // One clock frame can elapse before LaunchedEffect receives the new target.
        assertTrue(interrupted.indices.maxOf { kotlin.math.abs(interrupted[it] - during[it]) } < .13f)
        compose.mainClock.advanceTimeBy(640)
        compose.runOnIdle { assertArrayEquals(y, FloatArray(w.size).also(ink::frame), 0f) }
        compose.mainClock.autoAdvance = true
    }

    @Test fun actualPeriodSwitchKeepsScrubPositionAndReducedModeShowsExactSeconds() {
        val today = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(2024, Calendar.FEBRUARY, 29)
        }
        var reduce by mutableStateOf(false)
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MID,
                    LocalReadingDay provides today, LocalReduceMotion provides reduce) {
                    ReadingTrendCard(mapOf("2024-02-29" to 125L, "2024-02-01" to 65L), emptyList())
                }
            }
        }
        val plot = compose.onNodeWithTag("reading_trend_scrub")
        fun select(v: Float) = plot.performSemanticsAction(SemanticsActions.SetProgress) { it(v) }
        select(0f)
        val left = compose.onNodeWithTag("trend_ticket").fetchSemanticsNode().boundsInRoot.left
        select(13f)
        val right = compose.onNodeWithTag("trend_ticket").fetchSemanticsNode().boundsInRoot.left
        assertTrue("Ticket must follow the cursor", right > left)
        compose.onNodeWithText("2024-02-29 · 00:02:05").assertExists()
        compose.onNodeWithText("月").performClick()
        compose.onNodeWithText("2024-02-29 · 00:02:05").assertExists()
        compose.onNodeWithText("年").performClick()
        compose.onNodeWithText("2024-02 · 00:03:10").assertExists()
        val year = compose.onNodeWithTag("trend_ticket").fetchSemanticsNode().boundsInRoot.left
        assertEquals("Retargeting at the same cursor must not shift the ticket", right, year, 1f)
        compose.runOnIdle { reduce = true }
        compose.onNodeWithText("周").performClick()
        compose.onNodeWithText("2024-02-29 · 00:02:05").assertExists()
        select(0f)
        compose.onNodeWithText("2024-02-16 · 00:00:00").assertExists()
    }
}
