package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.kashif_e.backdrop.backdrops.layerBackdrop
import com.kashif_e.backdrop.backdrops.rememberLayerBackdrop
import com.kashif_e.backdrop.drawPlainBackdrop
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A software snapshot of a hardware scene must not poison its next RenderNode frame. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 33, 35], qualifiers = "w360dp-h780dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SoftwareBackdropTest {
    @get:Rule val compose = createComposeRule()

    private fun assertHardwareSample(expected: Int) {
        compose.waitForIdle()
        val file = File.createTempFile("hardware-after-software", ".png")
        try {
            compose.onNodeWithTag("sample").captureRoboImage(
                file.absolutePath, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record)
            )
            val bitmap = checkNotNull(BitmapFactory.decodeFile(file.absolutePath))
            try {
                assertEquals(expected, bitmap.getPixel(72, 50))
            } finally {
                bitmap.recycle()
            }
        } finally { file.delete() }
    }

    @Test fun bitmapDrawKeepsContentTintAndForegroundThenRestoresHardwareSampling() {
        val wallpaper = mutableStateOf(Color.Red)
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            val layer = rememberLayerBackdrop()
            Box(Modifier.size(100.dp).testTag("sample")) {
                Box(Modifier.fillMaxSize().layerBackdrop(layer).background(wallpaper.value))
                Box(Modifier.fillMaxSize().background(Color.Black))
                Box(Modifier.fillMaxSize().drawPlainBackdrop(
                    layer, shape = { RectangleShape }, effects = {},
                    onDrawSurface = { drawRect(Color.Green, size = Size(40f, 100f)) },
                    onDrawFront = { drawRect(Color.Yellow, size = Size(8f, 100f)) }
                )) {
                    Box(Modifier.size(22.dp).background(Color.Blue))
                }
            }
        }
        assertHardwareSample(android.graphics.Color.RED)
        compose.runOnIdle {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                view.draw(Canvas(bitmap))
                assertEquals(android.graphics.Color.YELLOW, bitmap.getPixel(4, 12))
                assertEquals(android.graphics.Color.BLUE, bitmap.getPixel(16, 12))
                assertEquals(android.graphics.Color.GREEN, bitmap.getPixel(32, 12))
                assertEquals(android.graphics.Color.BLACK, bitmap.getPixel(72, 50))
            } finally { bitmap.recycle() }
            wallpaper.value = Color.Magenta
        }
        assertHardwareSample(android.graphics.Color.MAGENTA)
    }
}
