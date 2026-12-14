package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.data.PreferencesManager
import com.example.ui.SettingsTabScreen
import com.example.ui.feedback.LocalHapticsEnabled
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.WenkuReaderProgressSlider
import java.io.File
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Real gesture dispatch and native Skia pixels. The ruler's numerical value is X-only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 35], qualifiers = "zh-rCN-w390dp-h760dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CrystalDirectManipulationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val control get() = compose.onNodeWithTag("control")
    private val tint = Color(0xFF055347)

    private fun frame(name: String, check: (Bitmap) -> Unit) {
        val bounds = control.fetchSemanticsNode().boundsInWindow
        compose.runOnIdle {
            val decor = compose.activity.window.decorView
            val window = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
            try {
                decor.draw(Canvas(window))
                val image = Bitmap.createBitmap(window, bounds.left.roundToInt(), bounds.top.roundToInt(),
                    bounds.width.roundToInt(), bounds.height.roundToInt())
                try {
                    val dir = File("build/reports/crystal-slider").apply { mkdirs() }
                    File(dir, name + "-" + Build.VERSION.SDK_INT + ".png").outputStream().use {
                        image.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    check(image)
                } finally { if (image !== window) image.recycle() }
            } finally { window.recycle() }
        }
    }

    // The dark central pin is visible through the light ceramic, outside the painted rail.
    private fun pinY(image: Bitmap, x: Int): Double {
        val rows = (0 until image.height).filter { y ->
            val color = image.getPixel(x, y)
            android.graphics.Color.red(color) < 80 && android.graphics.Color.green(color) < 125
        }
        assertTrue("No central pin at x=$x: $rows", rows.size >= 4)
        return rows.average() + .5
    }

    @Test fun horizontalGrabPullsThePinAndRailInYWithoutChangingTheValue() {
        var value by mutableFloatStateOf(.5f)
        var reduced by mutableStateOf(false)
        var finishes = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalHapticsEnabled provides false, LocalReduceMotion provides reduced,
                    LocalRenderQuality provides RenderQuality.HIGH) {
                    Box(Modifier.width(360.dp).background(Color.White).testTag("control")) {
                        CialloCrystalSlider(value, { value = it }, tint = tint, showThumbCallout = false,
                            onValueChangeFinished = { finishes++ })
                    }
                }
            }
        }
        control.performTouchInput { down(center); moveBy(Offset(60f, -20f)) }
        val held = compose.runOnIdle { value }
        assertEquals(.5f + 60f / 308f, held, .001f)
        frame("pull-up") {
            assertTrue("pin must follow upward", pinY(it, 240) < 20)
            assertTrue("the active rail should follow, too", pinY(it, 215) < 22)
        }
        control.performTouchInput { moveBy(Offset(0f, 40f)) }
        frame("pull-down") {
            assertTrue("pin must follow downward", pinY(it, 240) > 28)
            assertTrue("the active rail should follow, too", pinY(it, 215) > 26)
        }
        compose.runOnIdle { assertEquals(held, value, 0f); assertEquals(0, finishes) }
        control.performTouchInput { up() }
        frame("pull-released") {
            assertEquals(24.0, pinY(it, 215), 1.0)
            // Read just past the bright top glint of the curved droplet.
            assertEquals(24.0, pinY(it, 242), 1.0)
        }
        compose.runOnIdle { reduced = true; assertEquals(1, finishes) }
        control.performTouchInput { down(Offset(240f, 24f)); moveBy(Offset(-60f, 20f)) }
        frame("pull-reduced") { assertEquals(24.0, pinY(it, 180), 1.0) }
        control.performTouchInput { up() }
        compose.runOnIdle { assertEquals(.5f, value, .001f); assertEquals(2, finishes) }
    }

    @Test fun theCeramicLeadingEdgeFlipsAsSoonAsTheFingerReverses() {
        var value by mutableFloatStateOf(.5f)
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalHapticsEnabled provides false, LocalRenderQuality provides RenderQuality.MID) {
                    Box(Modifier.width(360.dp).background(Color.White).testTag("control")) {
                        CialloCrystalSlider(value, { value = it }, tint = tint, showThumbCallout = false)
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        try {
            control.performTouchInput { down(center); moveBy(Offset(60f, 0f)) }
            compose.mainClock.advanceTimeByFrame()
            fun imbalance(image: Bitmap): Int {
                // Read the two curved rims outside the rail at the same X for both directions.
                fun rim(sign: Int) = (8..26).last { dx ->
                    (6..9).any { dy -> android.graphics.Color.red(image.getPixel(240 + dx * sign, 24 - dy)) < 203 }
                }
                return rim(1) - rim(-1)
            }
            frame("rightward") { assertTrue("right rim", imbalance(it) >= 2) }
            control.performTouchInput { moveBy(Offset(40f, 0f)); moveBy(Offset(-40f, 0f)) }
            compose.mainClock.advanceTimeByFrame()
            frame("leftward") { assertTrue("left rim", imbalance(it) <= -2) }
            control.performTouchInput { up() }
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test @Config(sdk = [35])
    fun settingsCareCardPersistsTheReleasedPresetAndUpdatesTheFilterLive() {
        val prefs = PreferencesManager(compose.activity)
        prefs.restReminderMinutes = 0
        prefs.blueLightFilter = true
        prefs.blueLightAlpha = .5f
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) { SettingsTabScreen(prefs, emptyList()) }
            }
        }
        compose.onNodeWithTag("settings_content").performScrollToKey("settings-护眼与提醒")
        val start = compose.onNodeWithText("15分").performScrollTo()
        val target = compose.onNodeWithText("45分").assertIsDisplayed()
        val delta = target.fetchSemanticsNode().boundsInRoot.center.x - start.fetchSemanticsNode().boundsInRoot.center.x
        start.performTouchInput { down(center); moveBy(Offset(delta, -10f)) }
        compose.runOnIdle { assertEquals(0, prefs.restReminderMinutes) }
        start.performTouchInput { up() }
        target.assertIsSelected()
        val filter = compose.onNodeWithContentDescription("护眼滤镜").performScrollTo()
        filter.performTouchInput { down(center); moveBy(Offset(38f, 12f)) }
        val live = compose.runOnIdle { prefs.blueLightAlpha }
        assertTrue("Filter didn't update during the drag", live > .55f)
        filter.performTouchInput { moveBy(Offset(0f, -24f)); up() }
        compose.runOnIdle {
            val reread = PreferencesManager(compose.activity)
            assertEquals(45, reread.restReminderMinutes)
            assertEquals(live, reread.blueLightAlpha, .0001f)
        }
    }

    @Test fun clippedNetworkStyleRailLeavesHorizontalScrollingToTheParent() {
        lateinit var scroll: androidx.compose.foundation.ScrollState
        var calls = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.LOW) {
                    scroll = rememberScrollState()
                    Box(Modifier.width(220.dp).testTag("control").horizontalScroll(scroll)) {
                        SegmentedPillSelector(listOf(1 to "A", 2 to "B", 3 to "C"), 1, { calls++ },
                            Modifier.width(500.dp))
                    }
                }
            }
        }
        control.performTouchInput { swipeLeft(durationMillis = 200) }
        compose.runOnIdle { assertTrue(scroll.value > 0); assertEquals(0, calls) }
    }

    @Test fun readerReverseScrubberMovesInsideOneStopThenSnapsAndCommitsOnce() {
        var page by mutableFloatStateOf(2f)
        var commits = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl,
                    LocalRenderQuality provides RenderQuality.HIGH, LocalHapticsEnabled provides false) {
                    Box(Modifier.width(360.dp).background(Color.White).testTag("control")) {
                        WenkuReaderProgressSlider(page, "阅读进度", { it.toString() }, tint,
                            { page = it }, { commits++ }, valueRange = 0f..4f, reverse = true,
                            steps = 3, showThumbCallout = false)
                    }
                }
            }
        }
        control.performTouchInput { down(center); moveBy(Offset(28f, -18f)) }
        compose.runOnIdle { assertEquals(2f, page, 0f); assertEquals(0, commits) }
        frame("scrubber-intermediate") { assertTrue(pinY(it, 216) < 20) }
        control.performTouchInput { moveBy(Offset(30f, 18f)) }
        compose.runOnIdle { assertEquals(1f, page, 0f); assertEquals(0, commits) }
        control.performTouchInput { up() }
        frame("scrubber-snapped") { assertEquals(24.0, pinY(it, 265), 1.0) }
        compose.runOnIdle { assertEquals(1f, page, 0f); assertEquals(1, commits) }
    }

    @Test fun draggingAnUnselectedSlotUsesTheContactNotTheOldSelectionAcrossQualityAndRtl() {
        val presets = listOf(0 to "关", 15 to "15分", 30 to "30分", 45 to "45分", 60 to "60分")
        var selected by mutableIntStateOf(0)
        var calls = 0
        var rtl by mutableStateOf(false)
        var quality by mutableStateOf(RenderQuality.HIGH)
        var reduced by mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    LocalRenderQuality provides quality, LocalReduceMotion provides reduced) {
                    SegmentedPillSelector(presets, selected, { selected = it; calls++ },
                        Modifier.width(360.dp).testTag("control"))
                }
            }
        }
        for (tier in RenderQuality.entries.reversed()) for (reverse in listOf(false, true)) {
            compose.runOnIdle { quality = tier; rtl = reverse; selected = 0; reduced = reverse; calls = 0 }
            compose.onNodeWithText("关").assertIsSelected()
            val from = if (reverse) .7f else .3f
            val to = if (reverse) .3f else .7f
            control.performTouchInput { down(percentOffset(from, .5f)); moveTo(percentOffset(to, .3f)) }
            compose.runOnIdle { assertEquals(0, selected); assertEquals(0, calls) }
            frame("timer-$tier-$reverse") {
                assertEquals(48, it.height)
                val center = if (reverse) 110 else 250
                // Above the labels, only the capsule can change the selected cell.
                assertNotEquals(it.getPixel(40, 10), it.getPixel(center, 10))
                assertEquals(it.getPixel(40, 10), it.getPixel(180, 10))
            }
            control.performTouchInput { up() }
            compose.runOnIdle { assertEquals("$tier, rtl=$reverse", 45, selected); assertEquals(1, calls) }
            compose.onNodeWithText("45分").assertIsSelected()
            control.performTouchInput { down(percentOffset(to, .5f)); moveTo(percentOffset(from, .5f)); cancel() }
            compose.runOnIdle { assertEquals(45, selected); assertEquals(1, calls) }
        }
    }
}
