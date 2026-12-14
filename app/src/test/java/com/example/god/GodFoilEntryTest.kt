package com.example.god

import android.graphics.Bitmap
import android.graphics.Canvas
import android.hardware.Sensor
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.ProvideMotion
import com.example.ui.theme.MyApplicationTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 33], qualifiers = "zh-rCN-w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GodFoilEntryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun render(name: String): Bitmap = compose.runOnIdle {
        val view = compose.activity.window.decorView
        Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also {
            view.draw(Canvas(it))
            val directory = File("build/reports/crystal-foil").apply { mkdirs() }
            File(directory, "$name-" + Build.VERSION.SDK_INT + ".png").outputStream().use { out ->
                it.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }
    }

    private fun difference(a: Bitmap, b: Bitmap, left: Int, top: Int, w: Int, h: Int): Int {
        var changed = 0
        for (y in top until top + h) for (x in left until left + w) {
            if (a.getPixel(x, y) != b.getPixel(x, y)) changed++
        }
        return changed
    }

    @Test fun onlyTheMaterialMasksReflectAndReducedMotionIsStatic() {
        val tilt = GodTilt()
        compose.setContent {
            Column(Modifier.fillMaxSize().background(Color.White)) {
                for (surface in FoilSurface.entries) {
                    val base = Modifier.size(144.dp).testTag(surface.name)
                    if (surface == FoilSurface.Record) GodRecordDisc(base, tilt, false)
                    else Box(base.background(Color(0xFF383735)).godFoil(tilt, surface, false))
                }
                Box(Modifier.size(144.dp).testTag("reduced").background(Color(0xFF383735))
                    .godFoil(tilt, FoilSurface.Photograph, true))
            }
        }
        val before = render("materials")
        compose.runOnIdle { tilt.x = 7f; tilt.y = -2f }
        val after = render("materials-tilted")
        for (surface in FoilSurface.entries) {
            val rect = compose.onNodeWithTag(surface.name).fetchSemanticsNode().boundsInWindow
            val x = rect.left.toInt()
            val y = rect.top.toInt()
            assertTrue("$surface did not react", difference(before, after, x, y, 144, 144) > 80)
            if (surface == FoilSurface.Photograph) {
                assertTrue(difference(before, after, x + 42, y + 42, 60, 60) > 280)
            } else {
                // The record label, rank and original jacket image are not washed out.
                assertEquals(0, difference(before, after, x + 60, y + 60, 24, 24))
            }
        }
        val stationary = compose.onNodeWithTag("reduced").fetchSemanticsNode().boundsInWindow
        assertEquals(0, difference(before, after, stationary.left.toInt(), stationary.top.toInt(), 144, 144))
        before.recycle()
        after.recycle()
    }

    @Test fun realRankingRespondsInEachStyleWithNoHorizontalTranslationAndBackStillWorks() {
        val fixture = FoilSensorFixture(compose.activity, Sensor.TYPE_ROTATION_VECTOR)
        var style by mutableStateOf(GodRankingStyle.PODIUM)
        val books = listOf("风停之后", "浮岛来信", "群星回廊").mapIndexed { i, title ->
            GodMomentEntity(id = i + 1L, bookId = "book-$i", chapterId = "a",
                bookTitle = title, chapterNumber = 17 - 3 * i, rating = 5f - i * .5f)
        }
        var back = 0
        var changes = 0
        compose.setContent {
            MyApplicationTheme {
                ProvideMotion(reduceMotion = false, hapticsEnabled = false) {
                    // A Bitmap Canvas cannot replay the API 31+ blur RenderNode. Exercise
                    // the real software path here and record the HIGH path separately.
                    CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MID) {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                            GodRankingScreen(
                                books, style, true, onBack = { back++ },
                                onItemClick = {}, onEdit = {}, onDelete = {}, onStyleChange = { style = it; changes++ }
                            )
                        }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(1100)
        compose.onNodeWithText("神回排行榜").assertIsDisplayed()
        for (target in GodRankingStyle.entries) {
            compose.runOnIdle { style = target }
            compose.mainClock.advanceTimeBy(1100)
            compose.runOnIdle {
                assertEquals(1, fixture.listeners)
                fixture.pose(50.0)
            }
            val before = render(target.code)
            // Pitch only: the old x-only 0.3px parallax cannot explain this pixel change.
            compose.runOnIdle { fixture.pose(57.0) }
            val after = render(target.code + "-pitch")
            val changed = difference(before, after, 0, 240, before.width, before.height - 240)
            assertTrue("$target: only $changed changed pixels", changed > 80)
            before.recycle()
            after.recycle()
        }
        compose.onNodeWithText("陈列方式").assertIsDisplayed()
        compose.onNodeWithText(GodRankingStyle.VINYL_SHELF.label).performClick()
        compose.runOnIdle {
            assertEquals(1, changes)
            assertEquals(GodRankingStyle.VINYL_SHELF, style)
        }
        compose.onNodeWithContentDescription("返回").performClick()
        compose.runOnIdle { assertEquals(1, back) }
    }
}
