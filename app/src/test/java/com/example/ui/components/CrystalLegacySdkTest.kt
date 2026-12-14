package com.example.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import java.io.File
import kotlin.math.roundToInt
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.ui.theme.AppFonts
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Older SDK sandbox coverage; this is not a substitute for testing an OEM hardware canvas. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 25, 26, 27], qualifiers = "zh-rCN-w360dp-h720dp-mdpi")
class CrystalLegacySdkTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun compactControlInDialogKeepsItsFullNumericDomain() {
        var speed by mutableFloatStateOf(60f)
        var finishes = 0
        compose.setContent {
            MyApplicationTheme(darkTheme = false) {
                Dialog(onDismissRequest = {}) {
                    Column(Modifier.width(280.dp).background(Color.White)) {
                        Text("自动滚动", fontFamily = AppFonts.Serif, fontWeight = FontWeight.ExtraBold)
                        Text("阅读速度", fontFamily = AppFonts.Default, fontWeight = FontWeight.Light)
                        CialloCrystalSlider(
                            value = speed,
                            onValueChange = { speed = it },
                            valueRange = 5f..400f, steps = 394,
                            variant = CrystalSliderVariant.Compact,
                            contentDescription = "滚动速度",
                            onValueChangeFinished = { finishes++ }
                        )
                    }
                }
            }
        }
        val slider = compose.onNodeWithContentDescription("滚动速度").assertIsDisplayed()
        slider.assertHeightIsAtLeast(48.dp)
        val info = slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(394, info.steps)
        for (target in listOf(201f, 202f, 399f, 400f, 5f)) {
            slider.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(target)) }
            compose.runOnIdle { assertEquals(target, speed, 0f) }
        }
        assertEquals(5, finishes)
        slider.performTouchInput { swipeRight() }
        compose.runOnIdle {
            assertTrue("SDK " + Build.VERSION.SDK_INT + " horizontal drag", speed > 300f)
            assertEquals(6, finishes)
        }
    }

    @Test
    @Config(sdk = [26, 27], qualifiers = "zh-rCN-w360dp-h720dp-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun lightAndDarkNativeSoftwareFramesKeepCentralAxisVisible() {
        var dark by mutableStateOf(false)
        var tier by mutableStateOf(RenderQuality.MID)
        compose.setContent {
            MyApplicationTheme(darkTheme = dark) {
                CompositionLocalProvider(LocalRenderQuality provides tier) {
                    Box(Modifier.width(300.dp).background(if (dark) Color(0xFF151412) else Color.White)) {
                        CialloCrystalSlider(value = .5f, onValueChange = {}, contentDescription = "亮度")
                    }
                }
            }
        }
        for (q in listOf(RenderQuality.MID, RenderQuality.MAX)) for (night in listOf(false, true)) {
            compose.runOnIdle { dark = night; tier = q }
            val bounds = compose.onNodeWithContentDescription("亮度").assertIsDisplayed().fetchSemanticsNode().boundsInWindow
            val bitmap = compose.runOnIdle {
                val root = compose.activity.window.decorView
                Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
            }
            try {
                val dir = File("build/reports/crystal-slider").apply { mkdirs() }
                File(dir, "axis-" + Build.VERSION.SDK_INT + "-" + q + "-" + night + ".png").outputStream().use {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                val mid = bounds.center.x.roundToInt()
                val y = bounds.center.y.roundToInt()
                // Sample both the precision mark and the border beyond the central 6dp track.
                fun color(x: Int, y: Int) = Color(bitmap.getPixel(x, y))
                fun contrast(a: Color, b: Color) = kotlin.math.abs(a.red - b.red) +
                    kotlin.math.abs(a.green - b.green) + kotlin.math.abs(a.blue - b.blue)
                val center = color(mid, y)
                val body = color(mid + 6, y)
                assertTrue("centre and body must differ on $q night=$night", contrast(center, body) > .24f)
                // Keep the old ceramic probe and exercise the larger 14dp glass rim on pre-T MAX.
                val rim = if (q == RenderQuality.MID) y-12..y-6 else y-16..y-13
                assertTrue("thumb edge must not disappear on $q night=$night",
                    rim.any { contrast(color(mid, it), color(mid, y-20)) > .12f })
            } finally {
                bitmap.recycle()
            }
        }
    }
}
