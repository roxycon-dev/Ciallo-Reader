package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.example.ui.glasskit.GlassTopBarStrip
import com.example.ui.glasskit.LocalGlassKitBackdrop
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.LocalWallpaperGlass
import com.example.ui.wenku.WallpaperGlass
import com.example.ui.wenku.WenkuGlassSurface
import com.example.ui.wenku.LocalWenkuHighContrast
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.kashif_e.backdrop.backdrops.layerBackdrop
import com.kashif_e.backdrop.backdrops.rememberLayerBackdrop
import com.kashif_e.backdrop.drawPlainBackdrop
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-mdpi")
@OptIn(ExperimentalRoborazziApi::class)
class HomeDockBackdropTest {
    @get:Rule val compose = createComposeRule()

    private fun pixels(assertions: (Bitmap) -> Unit) {
        compose.waitForIdle()
        val file = File.createTempFile("dock-layers", ".png")
        try {
            compose.onNodeWithTag("fixture").captureRoboImage(
                file.absolutePath, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record)
            )
            val bytes = file.readBytes()
            val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
            try {
                assertions(bitmap)
            } finally {
                bitmap.recycle()
            }
        } finally {
            file.delete()
        }
    }

    @Test fun selectionFromElsewhereDoesNotCancelAHeldDrag() {
        val selected = mutableIntStateOf(0)
        val callbacks = mutableListOf<Int>()
        val tabs = listOf("A", "B", "C", "D").map { AppTabItem(it, Icons.Default.Home) }
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MID) {
                    AppBottomTabBar(tabs, selected.intValue, {
                        callbacks += it
                        selected.intValue = it
                    })
                }
            }
        }
        val bar = compose.onNodeWithTag("app_tab_bar_surface")
        bar.performTouchInput {
            down(Offset(width * .125f, center.y))
            moveTo(Offset(width * .50f, center.y))
        }
        compose.runOnIdle { selected.intValue = 1 }
        bar.performTouchInput {
            moveTo(Offset(width * .875f, center.y))
            up()
        }
        compose.runOnIdle {
            assertEquals(listOf(3), callbacks)
            assertEquals(3, selected.intValue)
        }
    }

    @Test fun noCaptureOnRailReducedQualityOrHighContrast() {
        val rail = mutableStateOf(false)
        val quality = mutableStateOf(RenderQuality.HIGH)
        val contrast = mutableStateOf(false)
        var result: HomeDockBackdrop? = null
        compose.setContent {
            CompositionLocalProvider(
                LocalRenderQuality provides quality.value,
                LocalWenkuHighContrast provides contrast.value
            ) {
                val layers = rememberHomeDockBackdrop(rail.value, 0, 0.dp, null)
                SideEffect { result = layers }
            }
        }
        compose.runOnIdle {
            val active = requireNotNull(result)
            assertSame(active.scene, active.sample)
            rail.value = true
        }
        compose.runOnIdle {
            assertNull(result)
            rail.value = false
            quality.value = RenderQuality.MID
        }
        compose.runOnIdle {
            assertNull(result)
            quality.value = RenderQuality.MAX
            contrast.value = true
        }
        compose.runOnIdle { assertNull(result) }
    }

    @Test fun dockKeepsWallpaperUnderTheAlignedStripAcrossInsetChanges() {
        val nav = mutableStateOf(0.dp)
        val measured = mutableIntStateOf(0)
        val withWallpaper = mutableStateOf(true)
        val wallpaperColor = mutableStateOf(Color.Red)
        val landscape = mutableStateOf(false)
        var result: HomeDockBackdrop? = null
        compose.setContent {
            CompositionLocalProvider(LocalRenderQuality provides RenderQuality.HIGH) {
                val wall = rememberLayerBackdrop()
                val layers = requireNotNull(rememberHomeDockBackdrop(
                    rail = false,
                    measuredHeightPx = measured.intValue,
                    navigationBottom = nav.value,
                    wallpaper = wall.takeIf { withWallpaper.value }
                ))
                SideEffect { result = layers }
                val bounds = if (landscape.value) Modifier.size(300.dp, 200.dp) else Modifier.size(220.dp, 300.dp)
                Box(bounds.testTag("fixture")) {
                    Box(Modifier.fillMaxSize().layerBackdrop(wall).background(wallpaperColor.value))
                    Box(Modifier.fillMaxSize().layerBackdrop(layers.scene).graphicsLayer { }.drawBehind {
                        drawRect(
                            Color.Blue,
                            topLeft = Offset(size.width / 2f, size.height - 32.dp.toPx()),
                            size = Size(size.width / 2f, 32.dp.toPx())
                        )
                    })
                    // Hide both visible sources. Only correctly aligned samples can reveal their colors.
                    Box(Modifier.fillMaxSize().background(Color.Black))
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(64.dp)
                        .drawPlainBackdrop(layers.sample, shape = { RectangleShape }, effects = { }))
                }
            }
        }
        fun verify(expectedHeight: Int, under: Int) {
            pixels { bitmap ->
                assertEquals(android.graphics.Color.BLACK, bitmap.getPixel(40, 30))
                assertEquals(under, bitmap.getPixel(40, bitmap.height - 16))
                assertEquals(under, bitmap.getPixel(180, bitmap.height - 48))
                assertEquals(android.graphics.Color.BLUE, bitmap.getPixel(180, bitmap.height - 16))
            }
            compose.runOnIdle {
                val layers = requireNotNull(result)
                if (!withWallpaper.value) assertSame(layers.scene, layers.sample)
                val scene = layers.scene.graphicsLayer
                assertEquals(expectedHeight, scene.size.height)
                assertEquals((if (landscape.value) 200 else 300) - expectedHeight, scene.topLeft.y)
            }
        }
        verify(108, android.graphics.Color.RED) // 56 + 20dp fallback, plus 20 + 12dp optical margin.
        compose.runOnIdle { nav.value = 48.dp }
        verify(156, android.graphics.Color.RED)
        compose.runOnIdle {
            measured.intValue = 124
            wallpaperColor.value = Color.Yellow
        }
        verify(156, android.graphics.Color.YELLOW) // Measurement already includes the navigation bar.
        compose.runOnIdle { withWallpaper.value = false }
        verify(156, android.graphics.Color.BLACK) // No layout change: must still discard the wallpaper.
        compose.runOnIdle { withWallpaper.value = true }
        verify(156, android.graphics.Color.YELLOW) // Restore the previous source without a resize.
        compose.runOnIdle {
            landscape.value = true
            measured.intValue = 185
            withWallpaper.value = true
            wallpaperColor.value = Color.DarkGray
        }
        verify(200, android.graphics.Color.DKGRAY) // Small window: reset offset as well as layer size.
        compose.runOnIdle {
            measured.intValue = 76
            nav.value = 0.dp
        }
        verify(108, android.graphics.Color.DKGRAY)
    }

    @Test fun defaultGlassUsesOnlyMatchingWallpaperRadius() {
        val radius = mutableStateOf(22f)
        compose.setContent {
            val raw = rememberLayerBackdrop()
            // Mirror the shared wallpaper producer's custom onDraw block. An unmistakable
            // color sentinel distinguishes reuse from a fresh blur without testing a GPU shader.
            val filtered = rememberLayerBackdrop { drawRect(Color.Blue) }
            CompositionLocalProvider(
                LocalRenderQuality provides RenderQuality.HIGH,
                LocalGlassBackdrop provides raw,
                LocalWallpaperGlass provides WallpaperGlass(raw, filtered, 22f),
                LocalCardTweaks provides CardTweaks(blurRadiusDp = radius.value)
            ) {
                Box(Modifier.size(120.dp).testTag("fixture")) {
                    Box(Modifier.fillMaxSize().layerBackdrop(raw).background(Color.Red))
                    Box(Modifier.fillMaxSize().layerBackdrop(filtered))
                    Box(Modifier.fillMaxSize().background(Color.Black))
                    WenkuGlassSurface(Modifier.fillMaxSize(), shape = RectangleShape, tint = Color.Transparent) { }
                }
            }
        }
        fun checkBlue(expected: Boolean) {
            pixels {
                val c = Color(it.getPixel(60, 60))
                assertTrue("Expected blue=$expected but saw $c", if (expected) c.blue > .8f else c.red > .8f)
            }
        }
        checkBlue(true)
        compose.runOnIdle { radius.value = 16f }
        checkBlue(false)
        compose.runOnIdle { radius.value = 22f }
        checkBlue(true)
    }

    @Test fun cachedStripRespondsToOpacityAndThemeWithoutChangingSource() {
        val collapse = mutableStateOf(0f)
        val tint = mutableStateOf(Color.Blue)
        compose.setContent {
            val layer = rememberLayerBackdrop()
            MaterialTheme(colorScheme = lightColorScheme(background = tint.value)) {
                CompositionLocalProvider(
                    LocalRenderQuality provides RenderQuality.HIGH,
                    LocalGlassKitBackdrop provides layer
                ) {
                    Box(Modifier.size(120.dp).testTag("fixture")) {
                        Box(Modifier.fillMaxSize().layerBackdrop(layer).background(Color.Red))
                        Box(Modifier.fillMaxSize().background(Color.Black))
                        GlassTopBarStrip(collapse.value, Modifier.fillMaxSize())
                    }
                }
            }
        }
        pixels { assertEquals(android.graphics.Color.BLACK, it.getPixel(60, 60)) }
        compose.runOnIdle { collapse.value = 1f }
        pixels { assertTrue(Color(it.getPixel(60, 60)).blue > .5f) }
        compose.runOnIdle { tint.value = Color.Green }
        pixels { assertTrue(Color(it.getPixel(60, 60)).green > .5f) }
        compose.runOnIdle { collapse.value = 0f }
        pixels { assertEquals(android.graphics.Color.BLACK, it.getPixel(60, 60)) }
    }

    @Test
    @Config(sdk = [28, 30])
    fun legacyAndroidSkipsDockRecordingEvenAtMaximumQuality() {
        var composed = false
        compose.setContent {
            CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MAX) {
                val layers = rememberHomeDockBackdrop(false, 0, 0.dp, null)
                SideEffect {
                    assertNull(layers)
                    composed = true
                }
            }
        }
        compose.runOnIdle { assertTrue(composed) }
    }
}
