package com.example.library

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Run independently on each pre-sized synthetic tablet. No display changes, network or imports. */
@RunWith(AndroidJUnit4::class)
class TabletCatalogDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()

    @Test fun searchEntryAndWelcomeMatchCurrentTabletGeometry() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val config = compose.activity.resources.configuration
        val width = config.screenWidthDp
        val portrait = config.screenHeightDp > width
        val nominalWidth = if (portrait) 800 else 1280
        assertTrue("Configure tablet dp first. Actual: " + width + "×" + config.screenHeightDp,
            kotlin.math.abs(width - nominalWidth) <= 64 &&
                config.screenHeightDp >= if (portrait) 1100 else 640)
        val density = compose.activity.resources.displayMetrics.density
        var downloads = 0
        var imports = 0
        var submissions = 0
        var submitted = ""

        compose.setContent {
            MyApplicationTheme {
                val focus = LocalFocusManager.current
                var query by remember { mutableStateOf("冬日旅途") }
                Surface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                    Box(Modifier.width(if (portrait) 580.dp else 340.dp).padding(horizontal = 6.dp).padding(top = 8.dp)) {
                        UnifiedSearchField(
                            query = query,
                            onQueryChange = { query = it },
                            onSearch = { submissions++; submitted = query; focus.clearFocus() },
                            onFocusChanged = {},
                            onSourceClick = {},
                            sourceLabel = "全部小说",
                            sourceSheetOpen = false,
                            split = !portrait,
                            splitActions = {
                                DownloadCenterButton(DownloadIndicatorState()) { downloads++ }
                            },
                        )
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        LibraryWelcomeScreen({ imports++ }, {}, {}, true)
                    }
                }
                }
            }
        }
        val field = compose.onNodeWithTag("library_query").assertIsDisplayed()
        val queryBounds = field.fetchSemanticsNode().boundsInRoot
        val local = compose.onNodeWithTag("welcome_import_local_card").assertIsDisplayed()
        val online = compose.onNodeWithTag("welcome_online_search_card").assertIsDisplayed()
        val localBounds = local.fetchSemanticsNode().boundsInRoot
        val onlineBounds = online.fetchSemanticsNode().boundsInRoot
        if (portrait) {
            assertEquals(localBounds.left, onlineBounds.left, density * 2f)
            assertTrue(localBounds.bottom < onlineBounds.top)
        } else {
            assertTrue("Search field too narrow: " + queryBounds.width / density, queryBounds.width >= 218 * density)
            val entry = compose.onNodeWithTag("download_tasks_entry").assertIsDisplayed()
            assertTrue(entry.fetchSemanticsNode().boundsInRoot.top >= queryBounds.bottom)
            entry.performClick()
            compose.runOnIdle { assertEquals(1, downloads) }
            assertTrue(localBounds.right < onlineBounds.left)
        }

        // Capture before the IME is requested, while the actual production widgets are visible.
        compose.waitForIdle()
        val screenshot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            val target = File(instrumentation.targetContext.cacheDir, "tablet-catalog-" + nominalWidth + ".png")
            target.outputStream().use { assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            screenshot.recycle()
        }

        local.performClick()
        field.performClick().performTextReplacement("Another fixture")
        field.assertTextContains("Another fixture")
        field.performImeAction()
        compose.runOnIdle {
            assertEquals(1, imports)
            assertEquals(1, submissions)
            assertEquals("Another fixture", submitted)
        }
    }
}
