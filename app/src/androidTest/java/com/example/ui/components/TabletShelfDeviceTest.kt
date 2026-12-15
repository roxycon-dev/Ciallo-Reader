package com.example.ui.components

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.platform.graphics.HardwareRendererCompat
import com.example.data.Book
import com.example.i18n.LocalStrings
import com.example.ui.adaptive.WindowPosture
import com.example.ui.adaptive.rememberWindowPosture
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.ArchiveShelf
import com.example.ui.wenku.LocalWenkuReduceMotion
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Run the same test once per isolated 800x1280 / 1280x800 dp AVD configuration.
 * No stored books, external covers, account state, or persistent settings are loaded.
 */
@RunWith(AndroidJUnit4::class)
class TabletShelfDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Test fun wideArchivePlacesChromeAndRespondsToStepsAndAnActualSwipe() {
        check(Build.HARDWARE in setOf("ranchu", "goldfish") || Build.MODEL.contains("sdk", ignoreCase = true)) {
            "This fixture is for an isolated emulator only."
        }
        val config = compose.activity.resources.configuration
        val landscape = config.screenWidthDp > config.screenHeightDp
        val nominalWidth = if (landscape) 1280 else 800
        val nominalHeight = if (landscape) 800 else 1280
        assertTrue("Use an 800x1280 or 1280x800 dp test window: " + config,
            config.screenWidthDp in (nominalWidth - 64)..(nominalWidth + 32) &&
                config.screenHeightDp in (nominalHeight - 96)..(nominalHeight + 32))

        val books = List(12) { index ->
            Book(id = 4096 + index, title = "Volume " + (index + 1), author = "Tablet fixture",
                filePath = "", totalChapters = 24, currentChapterIndex = index)
        }
        val drawing = HardwareRendererCompat.isDrawingEnabled()
        val density = compose.activity.resources.displayMetrics.density
        val opened = mutableListOf<Int>()
        lateinit var posture: WindowPosture
        lateinit var previousLabel: String
        lateinit var nextLabel: String
        try {
            HardwareRendererCompat.setDrawingEnabled(true)
            compose.setContent {
                MyApplicationTheme(darkTheme = false) {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWenkuReduceMotion provides true) {
                        posture = rememberWindowPosture()
                        previousLabel = LocalStrings.current.t("\u4e0a\u4e00\u672c")
                        nextLabel = LocalStrings.current.t("\u4e0b\u4e00\u672c")
                        Box(Modifier.fillMaxSize().background(androidx.compose.material3.MaterialTheme.colorScheme.background)
                            .safeDrawingPadding(), contentAlignment = Alignment.Center) {
                            ArchiveShelf(books = books, onBookClick = { opened += it.id }, initialIndex = 0,
                                scopeKey = "tablet-fixture-$nominalWidth")
                        }
                    }
                }
            }
            compose.waitForIdle()
            assertEquals(if (landscape) WindowPosture.TABLET_LANDSCAPE else WindowPosture.TABLET_PORTRAIT, posture)
            val volume = { i: Int -> compose.onNode(hasContentDescription("Volume $i\u300b", substring = true), useUnmergedTree = true) }
            val previous = compose.onNodeWithContentDescription(previousLabel).assertIsDisplayed()
            val next = compose.onNodeWithContentDescription(nextLabel).assertIsDisplayed()
            val first = volume(1).assertIsDisplayed().assertIsSelected().fetchSemanticsNode().boundsInRoot
            val step = previous.fetchSemanticsNode().boundsInRoot
            val nextBounds = next.fetchSemanticsNode().boundsInRoot
            assertTrue("step targets must be at least 48dp", step.height >= 48f * density - 1f &&
                step.width >= 48f * density - 1f && nextBounds.height >= 48f * density - 1f &&
                nextBounds.width >= 48f * density - 1f)
            if (landscape) {
                assertTrue("chrome is to the right of its canvas", step.left > first.right)
                assertTrue("chrome shares the canvas vertical region", step.top < first.bottom + 110f * density)
            } else {
                assertTrue("chrome is below its canvas", step.top > first.bottom)
                assertTrue("portrait steps sit at opposite edges", step.right < first.left && nextBounds.left > first.right)
            }
            next.performClick()
            volume(2).assertIsDisplayed().assertIsSelected()
            previous.performClick()
            volume(1).assertIsSelected()
            val center = volume(1).fetchSemanticsNode().boundsInRoot.center
            compose.onRoot().performTouchInput {
                swipe(center, center - Offset(58f * density, 0f), durationMillis = 380)
            }
            // Compare the actual titles: the selected semantics slot is reused.
            // A short thumb swipe traverses one display bay, or two compact spines.
            if (landscape) {
                volume(2).assertIsDisplayed().assertIsSelected()
                compose.onRoot().performTouchInput {
                    swipe(center, center - Offset(58f * density, 0f), durationMillis = 380)
                }
            }
            volume(3).assertIsDisplayed().assertIsSelected()
            volume(1).assertDoesNotExist()
            compose.runOnIdle { assertTrue("Swiping must not open a book", opened.isEmpty()) }

            // Use a physical tap at the visible cover rather than invoking its semantics action.
            // A spacing change must keep the renderer and pointer hit test in agreement.
            val selectedCover = volume(3).fetchSemanticsNode().boundsInRoot.center
            compose.onRoot().performTouchInput { click(selectedCover) }
            compose.runOnIdle { assertEquals(listOf(books[2].id), opened) }

            val instrumentation = InstrumentationRegistry.getInstrumentation()
            instrumentation.waitForIdleSync()
            val image = requireNotNull(instrumentation.uiAutomation.takeScreenshot()) { "No compositor screenshot" }
            try {
                val path = File(instrumentation.targetContext.cacheDir, "tablet-shelf-$nominalWidth.png")
                path.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                image.recycle()
            }
        } finally {
            HardwareRendererCompat.setDrawingEnabled(drawing)
        }
    }
}
