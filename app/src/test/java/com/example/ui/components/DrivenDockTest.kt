package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.HardwareRenderer
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.*
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h720dp-mdpi")
@OptIn(ExperimentalRoborazziApi::class)
class DrivenDockTest {
    @get:Rule val compose = createComposeRule()
    private val selected = mutableIntStateOf(0)
    private val commits = mutableListOf<Int>()
    private val visible = mutableMapOf<Int, Boolean>()
    private val lifecycles = mutableMapOf<Int, Lifecycle>()
    private lateinit var drag: WenkuPlaneDrag<Int>
    private val colors = listOf(Color.Red, Color.Blue, Color.Yellow, Color.Green, Color.Magenta)

    private fun mount(rtl: Boolean = false, reduced: Boolean = false) {
        val tabs = (0..4).map { AppTabItem("Slot $it", Icons.Default.Home) }
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                CompositionLocalProvider(
                    LocalRenderQuality provides RenderQuality.HIGH,
                    LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    LocalWenkuReduceMotion provides reduced,
                ) {
                    drag = rememberWenkuPlaneDrag(tabs.indices.toList())
                    Box(Modifier.fillMaxSize()) {
                        WenkuPlaneTabSwitcher(
                            selected.intValue, Modifier.fillMaxWidth().height(240.dp).testTag("plane"),
                            direction = { a, b -> b - a }, drag = drag,
                        ) { page ->
                            val onstage = LocalWenkuPaneVisible.current
                            val lifecycle = LocalLifecycleOwner.current.lifecycle
                            SideEffect {
                                visible[page] = onstage
                                lifecycles[page] = lifecycle
                            }
                            Box(Modifier.fillMaxSize().background(colors[page]))
                        }
                        AppBottomTabBar(tabs, selected.intValue, { commits += it; selected.intValue = it },
                            Modifier.align(Alignment.BottomCenter), planeDrag = drag)
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun pixels(name: String, check: (Bitmap) -> Unit) {
        val out = File("build/reports/driven-dock/$name.png").apply { parentFile?.mkdirs() }
        compose.onNodeWithTag("plane").captureRoboImage(out.absolutePath,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        val bitmap = requireNotNull(BitmapFactory.decodeFile(out.absolutePath))
        try { check(bitmap) } finally { bitmap.recycle() }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun heldFingerCutsLiveThenCrossesMultipleSlotsWithoutIntermediateCommits() {
        mount()
        val dock = compose.onNodeWithTag("app_tab_bar_surface")
        dock.performTouchInput {
            down(Offset(width * .1f, centerY))
            moveTo(Offset(width * .2f, centerY))
        }
        compose.runOnIdle {
            assertEquals(.5f, requireNotNull(drag.track).slot, .001f)
            assertEquals(0, selected.intValue)
            assertTrue(commits.isEmpty())
            assertEquals(setOf(0, 1), visible.filterValues { it }.keys)
            assertEquals(Lifecycle.State.CREATED, lifecycles.getValue(1).currentState)
        }
        pixels("half") { image ->
            fun boundary(y: Int) = (0 until image.width).count { Color(image.getPixel(it, y)).blue > .9f }
            assertEquals(image.width / 2f, boundary(image.height / 2).toFloat(), 2f)
            assertEquals(180f, (boundary(0) - boundary(image.height - 1)).toFloat(), 3f)
        }
        dock.performTouchInput { moveTo(Offset(width * .55f, centerY)) }
        compose.runOnIdle {
            assertEquals(2.25f, requireNotNull(drag.track).slot, .001f)
            assertEquals(setOf(2, 3), visible.filterValues { it }.keys)
            assertTrue(commits.isEmpty())
            assertEquals(1, lifecycles.values.count { it.currentState.isAtLeast(Lifecycle.State.STARTED) })
        }
        pixels("quarter") { image ->
            val y = image.height / 2
            val count = (0 until image.width).count { Color(image.getPixel(it, y)).red < .1f }
            assertEquals(image.width * .25f, count.toFloat(), 2f)
        }
        compose.mainClock.autoAdvance = false
        dock.performTouchInput {
            moveTo(Offset(width * .59f, centerY), delayMillis = 16)
            moveTo(Offset(width * .63f, centerY), delayMillis = 16)
            up()
        }
        compose.runOnIdle {
            val release = requireNotNull(drag.track)
            assertEquals(2.65f, release.slot, .001f)
            assertTrue(requireNotNull(release.velocity) > 0f)
            assertEquals(listOf(3), commits)
        }
        compose.mainClock.advanceTimeBy(1_200)
        compose.mainClock.autoAdvance = true
        compose.runOnIdle {
            assertNull(drag.track)
            assertEquals(setOf(3), visible.filterValues { it }.keys)
            assertEquals(listOf(3), commits)
        }
    }

    @Test @Config(sdk = [24], qualifiers = "zh-rCN-w360dp-h720dp-mdpi")
    fun preShaderDeviceKeepsTheLiveCutAndLandsWithoutAnOpticsDependency() {
        mount()
        val bar = compose.onNodeWithTag("app_tab_bar_surface")
        bar.performTouchInput {
            down(Offset(width * .1f, centerY))
            moveTo(Offset(width * .62f, centerY))
        }
        compose.runOnIdle {
            assertEquals(2.6f, requireNotNull(drag.track).slot, .001f)
            assertEquals(setOf(2, 3), visible.filterValues { it }.keys)
            assertTrue(commits.isEmpty())
        }
        bar.performTouchInput { up() }
        compose.runOnIdle {
            assertNull(drag.track)
            assertEquals(listOf(3), commits)
            assertEquals(setOf(3), visible.filterValues { it }.keys)
        }
    }

    @Test fun landingExactlyOnAnUnvisitedDetentDoesNotMountAnExtraNeighbour() {
        mount()
        compose.runOnIdle { drag.move(3f, 1) }
        compose.runOnIdle {
            assertEquals(setOf(0, 3), lifecycles.keys)
            assertEquals(setOf(3), visible.filterValues { it }.keys)
            assertEquals(Lifecycle.State.CREATED, lifecycles.getValue(3).currentState)
            assertTrue(commits.isEmpty())
            drag.move(2.95f, 1)
        }
        compose.runOnIdle {
            assertEquals(setOf(2, 3), visible.filterValues { it }.keys)
            assertFalse(4 in lifecycles)
            drag.release(0f)
        }
        compose.runOnIdle { assertEquals(setOf(0), visible.filterValues { it }.keys) }
    }

    @Test fun cancelledOrInterruptedPreviewNeverNavigates() {
        mount()
        val bar = compose.onNodeWithTag("app_tab_bar_surface")
        bar.performTouchInput { down(Offset(width * .1f, centerY)); moveTo(Offset(width * .66f, centerY)) }
        compose.runOnIdle { assertNotNull(drag.track) }
        bar.performTouchInput { cancel() }
        compose.runOnIdle {
            assertNull(drag.track)
            assertEquals(setOf(0), visible.filterValues { it }.keys)
            assertTrue(commits.isEmpty())
        }
        bar.performTouchInput {
            down(0, Offset(width * .1f, centerY)); moveTo(0, Offset(width * .5f, centerY))
            down(1, center); up(1); up(0)
        }
        compose.runOnIdle { assertNull(drag.track); assertTrue(commits.isEmpty()) }
        compose.onNodeWithContentDescription("Slot 4").performClick().assertIsSelected()
        compose.runOnIdle { assertEquals(listOf(4), commits) }
    }

    @Test @Config(sdk = [24, 35], qualifiers = "zh-rCN-w360dp-h720dp-mdpi")
    fun reducedMotionRtlStillCommitsExactlyOneTabWithoutPreview() {
        mount(rtl = true, reduced = true)
        val bar = compose.onNodeWithTag("app_tab_bar_surface")
        bar.performTouchInput {
            down(Offset(width * .9f, centerY))
            moveTo(Offset(width * .1f, centerY))
        }
        compose.runOnIdle {
            assertNull(drag.track)
            assertEquals(mapOf(0 to true), visible)
            assertTrue(commits.isEmpty())
        }
        bar.performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(listOf(4), commits)
            assertEquals(setOf(4), visible.filterValues { it }.keys)
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun quarticShaderReallyRefractsTheRimButPreservesTheCenterAndOutside() {
        val shader = RuntimeShader(DOCK_LENS_SHADER)
        shader.setInputShader("content", LinearGradient(0f, 0f, 72f, 0f,
            android.graphics.Color.BLACK, android.graphics.Color.WHITE, Shader.TileMode.CLAMP))
        shader.setFloatUniform("size", 72f, 48f)
        shader.setFloatUniform("depth", 8f)
        val node = RenderNode("dock-optics").apply { setPosition(0, 0, 72, 96) }
        val canvas = node.beginRecording(72, 96)
        canvas.drawColor(android.graphics.Color.MAGENTA)
        for (amount in listOf(0f, 6f)) {
            shader.setFloatUniform("bend", amount)
            canvas.drawRect(0f, 0f, 72f, 48f, Paint().apply { this.shader = shader })
            canvas.translate(0f, 48f)
        }
        node.endRecording()
        val hardware = HardwareRenderer::class.java.getDeclaredMethod("createHardwareBitmap",
            RenderNode::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .invoke(null, node, 72, 96) as Bitmap
        val image = requireNotNull(hardware.copy(Bitmap.Config.ARGB_8888, false))
        try {
            assertEquals(android.graphics.Color.MAGENTA, image.getPixel(0, 0))
            assertEquals(image.getPixel(36, 24), image.getPixel(36, 72))
            assertTrue("Left rim should sample brighter interior pixels",
                Color(image.getPixel(1, 72)).red > Color(image.getPixel(1, 24)).red + .012f)
        } finally {
            image.recycle()
            hardware.recycle()
        }
    }
}
