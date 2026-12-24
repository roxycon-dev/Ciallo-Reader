package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.glasskit.GlassCardShape
import com.example.ui.glasskit.GlassKitCard
import com.example.ui.theme.LocalAppDarkTheme
import com.example.ui.wenku.LocalWenkuHighContrast
import com.example.ui.wenku.LocalWenkuMainSurface
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuContentPanel
import com.example.ui.wenku.WenkuGlassSurface
import com.example.ui.wenku.WenkuTokens
import com.example.ui.wenku.paperBaseTexture
import com.example.ui.wenku.rememberCrystalSurface
import com.example.ui.wenku.wenkuColors
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.kashif_e.backdrop.backdrops.CanvasBackdrop
import java.io.File
import org.junit.Assert.assertEquals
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
class PaperCrystalTest {
    @get:Rule val compose = createComposeRule()

    private fun pixels(tag: String, check: (Bitmap) -> Unit) {
        compose.waitForIdle()
        val file = File.createTempFile("paper-crystal-", ".png")
        try {
            compose.onNodeWithTag(tag).captureRoboImage(file.absolutePath,
                roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
            val bytes = file.readBytes()
            val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
            try { check(bitmap) } finally { bitmap.recycle() }
        } finally { file.delete() }
    }

    @Test fun physicalSpineAndShadowStayIndependentOfLocale() {
        val size = Size(90f, 120f)
        val density = Density(1f)
        for (direction in LayoutDirection.entries) {
            val rect = (PaperCrystal.BookShape.createOutline(size, direction, density) as Outline.Rounded).roundRect
            assertEquals(2f, rect.topLeftCornerRadius.x)
            assertEquals(2f, rect.bottomLeftCornerRadius.x)
            assertEquals(6f, rect.topRightCornerRadius.x)
            assertEquals(6f, rect.bottomRightCornerRadius.x)
        }
        val warm = Color(0xff2a2418)
        listOf(null, Color.Unspecified, Color.Transparent).forEach {
            assertEquals(warm, PaperCrystal.coverShadow(it))
        }
        assertEquals(lerp(warm, Color.Blue, .1f), PaperCrystal.coverShadow(Color.Blue.copy(alpha = .3f)))
        assertSame(PaperCrystal.Panel, GlassCardShape)
        assertSame(PaperCrystal.Floating, WenkuTokens.glassShape)
        assertEquals(6f, PaperCrystal.Micro.topStart.toPx(size, density))
        assertEquals(10f, PaperCrystal.Small.topStart.toPx(size, density))
        assertEquals(12f, PaperCrystal.Control.topStart.toPx(size, density))
        assertEquals(14f, PaperCrystal.Inset.topStart.toPx(size, density))
        assertEquals(16f, PaperCrystal.Panel.topStart.toPx(size, density))
        assertEquals(20f, PaperCrystal.Card.topStart.toPx(size, density))
        assertEquals(28f, PaperCrystal.Floating.topStart.toPx(size, density))
        assertEquals(45f, PaperCrystal.Pill.topStart.toPx(size, density))
        assertEquals(0f, PaperCrystal.Sheet.bottomStart.toPx(size, density))
        assertSame(PaperCrystal.Inset, PaperCrystal.concentric(28.dp, 14.dp))
        assertTrue(PaperCrystal.sealShape(16.dp).topStart.toPx(size, density) < 5f)
    }

    @Test fun paperFibersAreFaintAndNeverPaintOverWallpaperOrDarkroom() {
        val light = Color(0xfff6f4ef)
        assertEquals(light, WenkuTokens.PaperLight)
        assertEquals(Color(0xff121210), WenkuTokens.PaperDark)
        assertEquals(Color(0xff0b0b0d), PaperCrystal.Cinema)
        assertSame(Modifier, paperBaseTexture(WenkuTokens.PaperDark, false, true, false))
        assertSame(Modifier, paperBaseTexture(PaperCrystal.Cinema, false, true, false))
        assertSame(Modifier, paperBaseTexture(light, true, true, false))
        assertSame(Modifier, paperBaseTexture(light, false, true, true))
        assertSame(Modifier, paperBaseTexture(light, false, false, false))
        compose.setContent {
            Box(Modifier.size(192.dp).testTag("paper").background(light)
                .then(paperBaseTexture(light, false, true, false)))
        }
        pixels("paper") { image ->
            val pixelCount = image.width * image.height
            val pixels = IntArray(pixelCount)
            image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
            assertTrue(pixels.count { it != light.toArgb() } in 1 until pixelCount / 3)
            assertTrue(pixels.all { android.graphics.Color.red(it) in 242..246 })
        }
    }

    @Test fun sameSourceChangesTintWithoutReplacingTheOptics() {
        val dark = mutableStateOf(false)
        val contrast = mutableStateOf(false)
        var material: Modifier? = null
        compose.setContent {
            CompositionLocalProvider(LocalAppDarkTheme provides dark.value,
                LocalWenkuHighContrast provides contrast.value, LocalRenderQuality provides RenderQuality.HIGH) {
                val source = remember { CanvasBackdrop { drawRect(Color.Magenta) } }
                val color = wenkuColors().panel
                val optics = rememberCrystalSurface(PaperCrystal.Panel, source, color, Color.Blue, 16.dp)
                SideEffect { material = optics }
                Box(Modifier.size(176.dp, 64.dp).testTag("sample").then(optics))
            }
        }
        fun verify(expected: Color) = pixels("sample") { image ->
            assertEquals(expected.toArgb(), image.getPixel(image.width / 2, image.height / 2))
        }
        verify(WenkuTokens.PanelLight)
        val first = requireNotNull(material)
        compose.runOnIdle { dark.value = true }
        verify(WenkuTokens.PanelDark)
        assertSame(first, material)
        compose.runOnIdle { contrast.value = true; dark.value = false }
        verify(WenkuTokens.PanelLight)
        compose.runOnIdle { contrast.value = false; dark.value = true }
        verify(WenkuTokens.PanelDark)
    }

    @Test @Config(sdk = [28, 35])
    fun daytimeAndDarkEntryPointsKeepOpaqueTypeAndButtonActions() {
        val dark = mutableStateOf(false)
        var taps = 0
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalAppDarkTheme provides dark.value,
                    LocalRenderQuality provides RenderQuality.MAX) {
                    Column(Modifier.background(Color.Magenta)) {
                        WenkuContentPanel(Modifier.size(160.dp, 64.dp).testTag("panel")) {}
                        WenkuGlassSurface(Modifier.size(160.dp, 64.dp).testTag("glass")) {}
                        CompositionLocalProvider(LocalWenkuMainSurface provides false) {
                            GlassCard(Modifier.size(160.dp, 64.dp).testTag("reader"), onClick = { taps++ }) {}
                        }
                        GlassKitCard(Modifier.size(160.dp, 64.dp).testTag("kit"), onClick = { taps++ }) {}
                        AppActionButton("完成", { taps++ }, Modifier.testTag("cta"))
                    }
                }
            }
        }
        for (night in listOf(false, true)) {
            compose.runOnIdle { dark.value = night }
            val expected = if (night) WenkuTokens.PanelDark else WenkuTokens.PanelLight
            for (tag in listOf("panel", "glass")) pixels(tag) { image ->
                assertEquals(expected.toArgb(), image.getPixel(image.width / 2, image.height / 2))
            }
            for (tag in listOf("reader", "kit", "cta")) {
                compose.onNodeWithTag(tag).assertHeightIsAtLeast(48.dp).performClick()
            }
        }
        compose.runOnIdle { assertEquals(6, taps) }
    }
}
