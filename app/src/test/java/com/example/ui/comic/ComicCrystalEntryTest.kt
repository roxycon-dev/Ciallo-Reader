package com.example.ui.comic

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w411dp-h891dp-420dpi")
class ComicCrystalEntryTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>(effectContext = kotlinx.coroutines.test.StandardTestDispatcher())

    @Test fun automaticReadingSpeedIsSavedAtAdjacentHighStops() {
        val context = compose.activity
        val page = File(context.cacheDir, "crystal-entry.png")
        val image = Bitmap.createBitmap(320, 480, Bitmap.Config.ARGB_8888)
        image.eraseColor(Color.WHITE)
        page.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
        val pages = listOf(ComicPageRef.Local("entry-page", page.absolutePath))
        val store = ComicSettingsStore(context)
        compose.setContent {
            MyApplicationTheme {
                ComicReaderCore(pages = pages, title = "合成漫画", chapterTitle = "第一话",
                    bookKey = "crystal-entry", initialPage = 0, onExit = {})
            }
        }
        // ComicReaderCore reads its first preference snapshot on Dispatchers.IO.
        // Compose idle alone can describe the intentionally empty loading box.
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription("阅读设置").fetchSemanticsNodes().isNotEmpty()
        }
        val settings = compose.onNodeWithContentDescription("阅读设置")
        settings.assertIsDisplayed().performClick()
        compose.waitForIdle()
        // The seven tabs have a horizontal scroll container on a phone.
        compose.onNodeWithText("图像").performTouchInput {
            swipe(center, center - androidx.compose.ui.geometry.Offset(140.dp.toPx(), 0f), 200L)
        }
        // Let the fling end before tapping: its first touch would only stop scrolling.
        compose.mainClock.advanceTimeBy(900L)
        compose.waitForIdle()
        compose.onNodeWithText("自动").assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(500L)
        compose.waitForIdle()

        compose.onNodeWithText("自动").assertIsSelected()
        val slider = compose.onNodeWithContentDescription("滚动速度").assertIsDisplayed()
        assertEquals(394, slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].steps)
        for (speed in listOf(201, 202, 399, 400, 5)) {
            slider.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(speed.toFloat())) }
            compose.mainClock.advanceTimeBy(450L)
            compose.waitForIdle()
            compose.onNodeWithText(speed.toString() + " dp / 秒").assertExists()
            assertEquals(speed.toFloat(), store.loadGlobalConfig().autoScrollSpeedDp, 0f)
        }
    }
}
