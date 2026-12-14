package com.example.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.ui.components.*
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w320dp-h640dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReadingTrendCacheTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun geometryCoversEmptySingleTiedHugeAndInvalidSamples() {
        assertTrue(trendPoints(emptyList(), 300f, 100f, 8f).isEmpty())
        val single = trendPoints(listOf("x" to 123L), 300f, 100f, 8f).single()
        assertEquals(150f, single.x, .001f)
        assertEquals(8f, single.y, .001f)
        val points = trendPoints(listOf("a" to -1L, "b" to Long.MAX_VALUE, "c" to 0L), 80f, 4f, 8f)
        assertTrue(points.all { it.x.isFinite() && it.y in 0f..4f })
        assertEquals(80f, points.last().x, .001f)
        assertArrayEquals(floatArrayOf(.04f, 1f, .5f, 1f), peakRatios(longArrayOf(0, 60, 30, 60)), .0001f)
        assertTrue(peakRatios(longArrayOf()).isEmpty())
    }

    @Test fun newTotalsAndSelectionInvalidateInkWithoutReducedMotionFrames() {
        val totals = mutableStateOf(listOf("a" to 120L, "b" to 30L, "c" to 50L))
        val peak = mutableStateOf(LongArray(24) { if (it == 5) 120L else 0L })
        val selected = mutableIntStateOf(-1)
        val hour = mutableIntStateOf(-1)
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Column(Modifier.fillMaxSize().background(Color.White)) {
                        TrendLineChart(totals.value, selected.intValue, { selected.intValue = it },
                            Modifier.fillMaxWidth().height(150.dp).testTag("line"))
                        PeakHoursBars(peak.value, hour.intValue, { hour.intValue = it },
                            Modifier.fillMaxWidth().height(72.dp).testTag("bars"))
                    }
                }
            }
        }
        compose.waitForIdle()
        val before = render("before")
        compose.runOnIdle {
            totals.value = listOf("a" to 120L, "b" to 180L, "c" to 50L)
            peak.value = LongArray(24) { if (it == 18) 180L else 0L }
        }
        compose.waitForIdle()
        val updated = render("updated")
        assertNotEquals(before, updated)
        compose.onNodeWithTag("line").performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        compose.onNodeWithTag("bars").performSemanticsAction(SemanticsActions.SetProgress) { it(18f) }
        compose.waitForIdle()
        val marked = render("marked")
        assertNotEquals(updated, marked)
        assertEquals(1, selected.intValue)
        assertEquals(18, hour.intValue)
        compose.mainClock.advanceTimeBy(900)
        assertEquals(marked, render("settled"))
    }

    @Test fun swipeAndAccessibleProgressStillUseTheOriginalChartSlots() {
        var index = -1
        var hour = -1
        compose.setContent {
            MyApplicationTheme {
                Column {
                    TrendLineChart(List(14) { "$it" to it.toLong() }, -1, { index = it },
                        Modifier.fillMaxWidth().height(150.dp).testTag("trend"))
                    PeakHoursBars(LongArray(24) { it.toLong() }, -1, { hour = it },
                        Modifier.fillMaxWidth().height(72.dp).testTag("peak"))
                }
            }
        }
        compose.onNodeWithTag("trend").performTouchInput { swipeRight() }
        compose.onNodeWithTag("peak").performTouchInput { swipeLeft() }
        assertEquals(13, index)
        assertEquals(0, hour)
        compose.onNodeWithTag("trend").performSemanticsAction(SemanticsActions.SetProgress) {
            assertFalse(it(Float.NaN))
            assertTrue(it(5f))
        }
        assertEquals(5, index)
    }

    private fun render(name: String): Int = compose.runOnIdle {
        val decor = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        decor.draw(Canvas(bitmap))
        val out = java.io.File("build/outputs/crystal/trend").apply { mkdirs() }
        java.io.File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        bitmap.recycle()
        pixels.contentHashCode()
    }
}
