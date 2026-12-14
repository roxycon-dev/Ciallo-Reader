package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.ui.CardTweakSlider
import com.example.ui.feedback.LocalHapticsEnabled
import com.example.ui.feedback.LocalReduceMotion
import java.io.File
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Keep the old test selector while exercising Compose, not a removed View's private fields. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], qualifiers = "w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiquidSliderLifecycleTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun resizingAndChangingDensityRecomputesTouchAndDrawingGeometry() {
        var density by mutableFloatStateOf(1f)
        var width by mutableIntStateOf(360)
        var current by mutableFloatStateOf(.1f)
        var commits = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(
                    LocalDensity provides Density(density), LocalHapticsEnabled provides false
                ) {
                    Box(Modifier.width(width.dp)) {
                        CialloCrystalSlider(
                            current, { current = it }, Modifier.testTag("value"),
                            variant = CrystalSliderVariant.Compact,
                            onValueChangeFinished = { commits++ },
                        )
                    }
                }
            }
        }
        val slider = compose.onNodeWithTag("value")
        for ((index, size) in listOf(360 to 1f, 165 to 2f, 116 to 1.5f).withIndex()) {
            compose.runOnIdle { width = size.first; density = size.second; current = 0f }
            val actual = slider.fetchSemanticsNode().boundsInRoot
            assertEquals(48f * size.second, actual.height, 1f)
            assertEquals(size.first * size.second, actual.width, 1f)
            slider.performTouchInput { click(center) }
            compose.runOnIdle { assertEquals(.5f, current, .01f); assertEquals(index + 1, commits) }
        }
    }

    @Test fun bothThemesShowTheThumbAboveAndBelowTheTrackAtRest() {
        // Use the real Compose subtree on a native Skia canvas. A changed centre pixel
        // alone could simply be the rail, even with a completely missing thumb.
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(320.dp)) {
                    for (dark in listOf(false, true)) {
                        val background = if (dark) Color(0xff171715) else Color(0xfff8f7f3)
                        CompositionLocalProvider(
                            LocalContentColor provides if (dark) Color.White else Color.Black,
                            LocalReduceMotion provides true, LocalHapticsEnabled provides false
                        ) {
                            for (variant in CrystalSliderVariant.entries) {
                                val range = variant == CrystalSliderVariant.Range
                                Box(Modifier.background(background).testTag("$dark-$variant")) {
                                    CialloCrystalSlider(
                                        .5f, {}, Modifier.graphicsLayer {}, variant = variant,
                                        tint = Color(0xff236649), rangeEnd = if (range) .83f else null,
                                        onRangeChange = { _, _ -> },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        val bitmap = compose.runOnIdle {
            val view = compose.activity.window.decorView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
        }
        try {
            val dir = File("build/reports/crystal-slider").apply { mkdirs() }
            File(dir, "light-dark-${Build.VERSION.SDK_INT}.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            for (dark in listOf(false, true)) for (variant in CrystalSliderVariant.entries) {
                val b = compose.onNodeWithTag("$dark-$variant").fetchSemanticsNode().boundsInWindow
                val x = b.center.x.roundToInt()
                val y = b.center.y.roundToInt()
                fun delta(a: Int, b: Int): Int = maxOf(
                    kotlin.math.abs(android.graphics.Color.red(a) - android.graphics.Color.red(b)),
                    kotlin.math.abs(android.graphics.Color.green(a) - android.graphics.Color.green(b)),
                    kotlin.math.abs(android.graphics.Color.blue(a) - android.graphics.Color.blue(b))
                )
                for (sign in listOf(-1, 1)) {
                    // Sample across the curved edge outside the 4–6dp track, not just the centre pin.
                    val contrast = (4..10).maxOf { distance ->
                        val row = y + sign * distance
                        val background = bitmap.getPixel(x - 56, row)
                        (-8..8).maxOf { dx -> delta(background, bitmap.getPixel(x + dx, row)) }
                    }
                    assertTrue("Missing $variant thumb: dark=$dark side=$sign contrast=$contrast", contrast >= 20)
                }
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun disposingAndReattachingCannotLeakCallbacksOrRestartAnIdleLoop() {
        var visible by mutableStateOf(true)
        var value by mutableFloatStateOf(.25f)
        var callbacks = 0
        var records = 0
        compose.setContent {
            MaterialTheme {
                if (visible) CialloCrystalSlider(
                    value, { value = it; callbacks++ },
                    Modifier.testTag("slider").background(Color(0xfff8f7f3))
                        .drawWithContent { records++; drawContent() },
                    tint = Color(0xff236649)
                )
            }
        }
        // Robolectric can complete layout without a platform draw. Submit one actual
        // Skia frame at each lifecycle boundary, *not* during the idle-clock check.
        fun frame(expected: Float?) {
            val bounds = expected?.let { compose.onNodeWithTag("slider").fetchSemanticsNode().boundsInWindow }
            compose.runOnIdle {
                val view = compose.activity.window.decorView
                val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                try {
                    view.draw(Canvas(bitmap))
                    if (expected != null && bounds != null) {
                        val x = (bounds.left + 26f + (bounds.width - 52f) * expected).roundToInt()
                        val y = bounds.center.y.roundToInt()
                        // A rail alone cannot satisfy this: the lens must be outside it.
                        val contrast = (5..10).maxOf { dy ->
                            val reference = bitmap.getPixel(x - 46, y - dy)
                            (-8..8).maxOf { dx ->
                                val point = bitmap.getPixel(x + dx, y - dy)
                                maxOf(
                                    kotlin.math.abs(android.graphics.Color.red(reference) - android.graphics.Color.red(point)),
                                    kotlin.math.abs(android.graphics.Color.green(reference) - android.graphics.Color.green(point)),
                                    kotlin.math.abs(android.graphics.Color.blue(reference) - android.graphics.Color.blue(point)),
                                )
                            }
                        }
                        assertTrue("No rendered thumb at $expected (contrast=$contrast)", contrast >= 20)
                    }
                } finally {
                    bitmap.recycle()
                }
            }
        }
        frame(.25f)
        assertTrue("The initial control must draw", records > 0)
        compose.runOnIdle { visible = false }
        compose.onNodeWithTag("slider").assertDoesNotExist()
        val suspended = records
        compose.runOnIdle { repeat(20) { value = .6f + it * .01f } }
        compose.mainClock.advanceTimeBy(250)
        frame(null)
        compose.runOnIdle { assertEquals(suspended, records); visible = true }
        val slider = compose.onNodeWithTag("slider").assertIsDisplayed()
        val info = slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(.79f, info.current, .001f)
        frame(.79f)
        val atRest = records
        assertTrue("The control must redraw after reattaching", atRest > suspended)
        compose.mainClock.advanceTimeBy(1000)
        compose.runOnIdle { assertEquals(0, callbacks); assertEquals(atRest, records) }
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(.4f) }
        compose.runOnIdle { assertEquals(1, callbacks); assertEquals(.4f, value, .001f) }
    }

    @Test fun cardEndsAreVisibleAndTheSpokenValueUsesTheNonlinearMapping() {
        var fraction by mutableFloatStateOf(.5f)
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(300.dp)) {
                    CardTweakSlider(
                        "立体透视强度", { "${(it * it * 100).roundToInt()}%" }, fraction,
                        "平面", "立体", { fraction = it },
                    )
                }
            }
        }
        compose.onNodeWithText("平面", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("立体", useUnmergedTree = true).assertIsDisplayed()
        val slider = compose.onNodeWithContentDescription("立体透视强度")
        assertEquals("25%", slider.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(.8f) }
        compose.onNodeWithText("64%").assertIsDisplayed()
        assertEquals("64%", slider.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }
}
