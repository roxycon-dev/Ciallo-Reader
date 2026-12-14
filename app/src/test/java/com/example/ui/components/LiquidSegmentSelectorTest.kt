package com.example.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToInt
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RenderNode
import android.graphics.HardwareRenderer
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-420dpi")
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class LiquidSegmentSelectorTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val options = listOf(0 to "关", 15 to "15分", 30 to "30分", 45 to "45分", 60 to "60分")

    private fun record(width: Int, height: Int, render: (Canvas) -> Unit): Bitmap {
        val node = RenderNode("crystal-segments-test").apply { setPosition(0, 0, width, height) }
        val canvas = node.beginRecording(width, height)
        try {
            assertTrue(canvas.isHardwareAccelerated)
            render(canvas)
        } finally {
            node.endRecording()
        }
        val image = HardwareRenderer::class.java.getDeclaredMethod("createHardwareBitmap",
            RenderNode::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .invoke(null, node, width, height) as Bitmap
        return requireNotNull(image.copy(Bitmap.Config.ARGB_8888, false))
    }

    /** Capture actual Compose text and paths, not a separately reconstructed lens. */
    private fun captureRail(name: String, hardware: Boolean = true): Bitmap {
        val bounds = compose.onNodeWithTag("timer").fetchSemanticsNode().boundsInWindow
        val w = bounds.width.roundToInt()
        val h = bounds.height.roundToInt()
        return compose.runOnIdle {
            val draw: (Canvas) -> Unit = { canvas ->
                canvas.translate(-bounds.left, -bounds.top)
                compose.activity.window.decorView.draw(canvas)
            }
            val image = if (hardware) record(w, h, draw)
                else Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }
            val file = java.io.File("build/outputs/roborazzi/segments-$name.png").apply { requireNotNull(parentFile).mkdirs() }
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image
        }
    }

    @Test fun nativeOpticalShaderCompilesAndRefractsOnlyTheOuterQuarter() {
        // Compile directly to catch errors that the production fallback deliberately handles.
        val effect = SegmentedRimApi33.create()
        val shape = SegmentGeometry(107f, 47f, 1f, 1)
        shape.update(SegmentDynamics(1, 0, SegmentMotion.Elastic))
        fun rendered(tilt: Float) = record(107, 47) { native ->
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr,
                androidx.compose.ui.graphics.Canvas(native), Size(107f, 47f)) {
                effect.draw(this, shape, tilt, 1f)
            }
        }
        val a = rendered(-1f)
        val b = rendered(1f)
        var visible = 0
        var dynamic = 0
        for (y in 0 until a.height) for (x in 0 until a.width) {
            val pixel = a.getPixel(x, y)
            if (pixel != 0) visible++
            if (pixel != b.getPixel(x, y)) dynamic++
            if (x in 22..84 && y in 9..37) {
                assertEquals("No shader over type at $x,$y", 0, pixel)
                assertEquals(0, b.getPixel(x, y))
            }
        }
        assertTrue("No rendered AGSL rim", visible > 300)
        assertTrue("Both tilt directions were identical", dynamic > 25)
    }

    @Test @Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-mdpi")
    fun hardwareRecordsLiveComposeRestDragAndUnselectedPresetAndFallsBackOnSoftware() {
        var selected by mutableIntStateOf(60)
        var quality by mutableStateOf(RenderQuality.MAX)
        var changes = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalRenderQuality provides quality, LocalReduceMotion provides true) {
                    CialloSegmentedSelector(options.map { LiquidSegmentOption(it.first, it.second) },
                        selected, { selected = it; changes++ }, Modifier.width(357.dp).testTag("timer"))
                }
            }
        }
        val software = captureRail("max-software", hardware = false)
        val rest = captureRail("max-rest")
        assertEquals(357, rest.width)
        assertEquals(48, rest.height)
        val empty = rest.getPixel(38, 12)
        assertNotEquals(empty, rest.getPixel(318, 12))
        val timer = compose.onNodeWithTag("timer")
        timer.performTouchInput { down(percentOffset(.9f, .5f)); moveBy(Offset(-140f, 0f)) }
        val dragging = captureRail("max-drag")
        assertEquals(empty, dragging.getPixel(318, 12))
        assertNotEquals(empty, dragging.getPixel(178, 12))
        // Skia dithers the gradient by a single level at a different physical X.
        for (shift in listOf(0, 8, 16, 24)) assertEquals(
            ((rest.getPixel(318, 12) ushr shift) and 255).toFloat(),
            ((dragging.getPixel(178, 12) ushr shift) and 255).toFloat(), 1f,
        )
        compose.onNodeWithText("60分").assertIsSelected()
        timer.performTouchInput { cancel() }
        compose.runOnIdle { selected = -1 }
        val custom = captureRail("max-custom")
        for (cell in 0..4) assertEquals("custom must clear preset $cell", empty, custom.getPixel(38 + 70 * cell, 12))
        assertEquals(0, changes)
        compose.runOnIdle { selected = 60; quality = RenderQuality.HIGH }
        val high = captureRail("high-rest")
        val softwareHigh = captureRail("high-software", hardware = false)
        assertTrue("A software capture must use the HIGH artwork", software.sameAs(softwareHigh))
        var different = 0
        for (y in 0 until 48) for (x in 285..353) {
            if (high.getPixel(x, y) != rest.getPixel(x, y)) different++
            if (x in 301..335 && y in 10..37) assertEquals(high.getPixel(x, y), rest.getPixel(x, y))
        }
        assertTrue("The actual MAX hardware control silently fell back", different > 25)
    }


    @Test @Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-mdpi")
    fun typeChangesColorInsideEachHanCharacterWithoutDoubleSemantics() {
        var tier by mutableStateOf(RenderQuality.MID)
        compose.setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color.Blue, onSurfaceVariant = Color.Red)) {
                CompositionLocalProvider(LocalRenderQuality provides tier, LocalReduceMotion provides true) {
                    CialloSegmentedSelector(listOf(LiquidSegmentOption(1, "晶"), LiquidSegmentOption(2, "中")),
                        1, {}, Modifier.width(307.dp).testTag("timer"), fontSp = 24f)
                }
            }
        }
        compose.onAllNodesWithText("晶", useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertCountEquals(2)
        val timer = compose.onNodeWithTag("timer")
        for (quality in listOf(RenderQuality.MID, RenderQuality.HIGH, RenderQuality.MAX)) {
            compose.runOnIdle { tier = quality }
            // Exactly half a cell: both clipping edges cross through the middle of a glyph.
            timer.performTouchInput { down(Offset(78.5f, 24f)); moveBy(Offset(75f, 0f)) }
            val image = captureRail("split-$quality")
            fun ink(xRange: IntRange, active: Boolean) {
                var expected = 0
                var wrong = 0
                for (x in xRange) for (y in 10..38) {
                    val pixel = image.getPixel(x, y)
                    val contrast = android.graphics.Color.blue(pixel) - android.graphics.Color.red(pixel)
                    if (kotlin.math.abs(contrast) > 125) {
                        if ((contrast > 0) == active) expected++ else wrong++
                    }
                }
                assertTrue("$quality $xRange has no crisp type", expected >= 6)
                assertEquals("$quality $xRange leaked other layer", 0, wrong)
            }
            ink(66..76, false)
            ink(80..90, true)
            ink(216..226, true)
            ink(230..240, false)
            timer.performTouchInput { cancel() }
        }
    }

    @Test @Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-mdpi")
    fun rtlKeyboardRingFollowsPhysicalFocusAndMinusOneCanBeARealId() {
        var selected by mutableIntStateOf(-1)
        val selectedIds = mutableListOf<Int>()
        lateinit var mode: androidx.compose.ui.input.InputModeManager
        compose.setContent {
            mode = LocalInputModeManager.current
            MaterialTheme(colorScheme = lightColorScheme(primary = Color.Blue)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl,
                    LocalRenderQuality provides RenderQuality.MINIMAL) {
                    CialloSegmentedSelector(
                        listOf(LiquidSegmentOption(-1, "极简"), LiquidSegmentOption(0, "流畅"),
                            LiquidSegmentOption(1, "均衡", 12, favorite = true)),
                        selected, { selected = it; selectedIds += it }, Modifier.width(307.dp).testTag("timer"),
                    )
                }
            }
        }
        val first = compose.onNodeWithText("极简").assertIsSelected()
        val before = captureRail("keyboard-before")
        assertNotEquals(before.getPixel(53, 12), before.getPixel(253, 12))
        compose.runOnIdle { mode.requestInputMode(InputMode.Keyboard) }
        first.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus) { it() }
        first.assertIsFocused()
        val after = captureRail("keyboard-focus")
        var stroke = 0
        for (x in 225..282) for (y in 2..5) {
            val pixel = after.getPixel(x, y)
            if (pixel != before.getPixel(x, y) && android.graphics.Color.red(pixel) < 100 &&
                android.graphics.Color.blue(pixel) > 200) stroke++
        }
        assertTrue("No focus outline on the right-hand cell", stroke > 30)
        first.performKeyInput { pressKey(Key.DirectionLeft) }
        compose.onNodeWithText("流畅").assertIsSelected().assertIsFocused().performKeyInput { pressKey(Key.MoveEnd) }
        compose.onNodeWithText("均衡").assertIsSelected().assertIsFocused()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "12 项"))
            .performKeyInput { pressKey(Key.MoveHome) }
        first.assertIsSelected().assertIsFocused()
        assertEquals(listOf(0, 1, -1), selectedIds)
    }

    @Test fun secondPointerBeforeOrAfterCaptureCancelsRadioAndRestoresExternalValue() {
        var selected by mutableIntStateOf(0)
        var tier by mutableStateOf(RenderQuality.MID)
        var changes = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalRenderQuality provides tier) {
                    SegmentedPillSelector(options, selected, { selected = it; changes++ }, Modifier.testTag("timer"))
                }
            }
        }
        val timer = compose.onNodeWithTag("timer")
        for (quality in RenderQuality.entries) for (captured in listOf(false, true)) {
            compose.runOnIdle { selected = 0; tier = quality }
            timer.performTouchInput {
                down(0, percentOffset(.3f, .5f))
                if (captured) moveTo(0, percentOffset(.7f, .5f))
            }
            compose.runOnIdle { selected = 30 }
            timer.performTouchInput {
                down(1, percentOffset(.9f, .5f))
                up(1)
                up(0)
            }
            compose.runOnIdle { assertEquals("$quality captured=$captured", 0, changes) }
            compose.onNodeWithText("30分").assertIsSelected()
        }
        timer.performTouchInput { down(percentOffset(.9f, .5f)); up() }
        compose.onNodeWithText("60分").assertIsSelected()
        assertEquals(1, changes)
    }

    @Test fun batchedMovesTickOncePerBoundaryButDoNotCommitUntilRelease() {
        val control = SegmentControl(listOf(0, 15, 30, 45, 60), false, 0, SegmentMotion.Elastic)
        var ticks = 0
        val changes = mutableListOf<Int>()
        control.tick = { ticks++ }
        control.select = { changes += it }
        control.move(3.8f, 2100f, 60f, 0f)
        control.move(3.7f, -10f, 60f, 0f)
        control.move(2f, -1000f, 60f, 0f)
        assertEquals(6, ticks)
        assertTrue(changes.isEmpty())
        control.release(false, 600f, 60f)
        assertEquals(0, control.model.index)
        assertEquals(0f, control.model.velocity, 0f)
        assertTrue(changes.isEmpty())
        control.tick = null
        control.move(3f, 1000f, 60f, 0f)
        control.release(true, 3600f, 60f)
        assertEquals(6, ticks)
        assertEquals(30f, control.model.velocity, 0f)
        assertEquals(listOf(45), changes)
    }


    @Test fun tapKeyboardAndExternalSelectionKeepRadioSemantics() {
        var changes = 0
        var selected by mutableIntStateOf(0)
        lateinit var inputMode: androidx.compose.ui.input.InputModeManager
        compose.setContent {
            inputMode = LocalInputModeManager.current
            MaterialTheme { SegmentedPillSelector(options, selected, { selected = it; changes++ }) }
        }
        compose.onNodeWithText("关").assertIsSelected()
        compose.onNodeWithText("15分").performClick().assertIsSelected()
        compose.onNodeWithText("15分").performClick()
        assertEquals(1, changes)
        compose.runOnIdle { inputMode.requestInputMode(InputMode.Keyboard) }
        compose.onNodeWithText("15分").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus) { it() }
        compose.onNodeWithText("15分").assertIsFocused()
        compose.onNodeWithText("15分").performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("30分").assertIsSelected()
        compose.runOnIdle { selected = 60 }
        compose.onNodeWithText("60分").assertIsSelected()
    }

    @Test fun horizontalDragCommitsOnceAndVerticalScrollDoesNotSelect() {
        var changes = 0
        var selected by mutableIntStateOf(0)
        compose.setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SegmentedPillSelector(options, selected, { selected = it; changes++ }, Modifier.testTag("timer"))
                    Spacer(Modifier.height(1200.dp))
                }
            }
        }
        compose.onNodeWithTag("timer").performTouchInput { swipeRight(durationMillis = 240) }
        compose.onNodeWithText("60分").assertIsSelected()
        assertEquals(1, changes)
        compose.onNodeWithText("30分").performTouchInput { swipeUp(startY = centerY, endY = -200f, durationMillis = 240) }
        assertEquals(1, changes)
        // A cancelled drag cannot persist a setting or replace the authoritative selection.
        compose.runOnIdle { /* Let the parent scroll settle before the cancel scenario. */ }
        compose.onRoot().performTouchInput { swipeDown(durationMillis = 240) }
        compose.onNodeWithTag("timer").performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(-100f, 0f)); cancel() }
        assertEquals(1, changes)
        compose.onNodeWithText("60分").assertIsSelected()
    }

    @Test fun lightAndDarkControlsRetainOptionsBadgesAndCompactWidths() {
        compose.setContent {
            CompositionLocalProvider(LocalReduceMotion provides true) {
                Column {
                    for (dark in listOf(false, true)) {
                        MyApplicationTheme(darkTheme = dark) {
                            Surface {
                                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    SegmentedPillSelector(options, 30, {})
                                    SegmentedPillSelector(listOf(-1 to "极简", 0 to "流畅", 1 to "均衡", 2 to "高", 3 to "极致"), 2, {})
                                    SegmentedPillSelector(listOf(0 to "月", 1 to "年"), 1, {}, Modifier.width(120.dp))
                                    com.example.ui.favorite.ShelfSegmentedTabs(1, {}, 12)
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.onAllNodesWithText("我喜欢的").assertCountEquals(2)
        compose.onAllNodesWithText("60分").assertCountEquals(2)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/liquid-segments-light-dark.png")
    }

    @Test @Config(sdk = [28]) fun olderAndroidGlassFallbackRemainsSelectable() {
        var selected by mutableIntStateOf(0)
        compose.setContent { MaterialTheme { SegmentedPillSelector(options, selected, { selected = it }) } }
        compose.onNodeWithText("45分").performClick().assertIsSelected()
    }

    @Test @Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-mdpi")
    fun rejectedModeChangeCannotLeaveAFalseSelectionBehind() {
        var attempts = 0
        var loading by mutableStateOf(true)
        var mode by mutableIntStateOf(0)
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.HIGH) {
                    SegmentedPillSelector(listOf(0 to "账号密码", 1 to "粘贴 Cookie"), mode, {
                        attempts++
                        if (!loading) mode = it
                    }, Modifier.width(307.dp).testTag("timer"))
                }
            }
        }
        val before = captureRail("mode-before")
        val timer = compose.onNodeWithTag("timer")
        timer.performTouchInput { down(percentOffset(.25f, .5f)); moveBy(Offset(150f, 0f)); up() }
        compose.mainClock.advanceTimeBy(1000L)
        assertEquals(1, attempts)
        compose.onNodeWithText("账号密码").assertIsSelected()
        assertTrue("Declined request must return the crystal to the real selection",
            before.sameAs(captureRail("mode-rejected")))
        compose.runOnIdle { loading = false }
        timer.performTouchInput { down(percentOffset(.25f, .5f)); moveBy(Offset(150f, 0f)); up() }
        compose.mainClock.advanceTimeBy(1000L)
        assertEquals(2, attempts)
        compose.onNodeWithText("粘贴 Cookie").assertIsSelected()
        assertNotEquals(before.getPixel(80, 12), captureRail("mode-accepted").getPixel(80, 12))
    }

    @Test fun entranceScaleDoesNotMasqueradeAsAHorizontalScrollContainer() {
        var selected by mutableIntStateOf(0)
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxWidth().graphicsLayer(scaleX = .9f, scaleY = .9f)) {
                    SegmentedPillSelector(options, selected, { selected = it }, Modifier.testTag("timer"))
                }
            }
        }
        compose.onNodeWithTag("timer").performTouchInput { swipeRight(durationMillis = 240) }
        compose.onNodeWithText("60分").assertIsSelected()
    }

    @Test fun customValueKeepsAllPresetButtonsUnselectedUntilUserChoosesOne() {
        var selected by mutableIntStateOf(-1)
        compose.setContent { MaterialTheme { SegmentedPillSelector(options, selected, { selected = it }) } }
        options.forEach { (_, label) -> compose.onNodeWithText(label).assertIsNotSelected() }
        compose.onNodeWithText("15分").performClick().assertIsSelected()
    }
}
