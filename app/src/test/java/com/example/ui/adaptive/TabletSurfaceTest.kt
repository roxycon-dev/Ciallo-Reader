package com.example.ui.adaptive

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.example.source.ComicChapter
import com.example.source.SearchBook
import com.example.ui.ComicChaptersScreen
import com.example.ui.StatisticsScreen
import com.example.ui.components.*
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.reader.ListeningDock
import com.example.ui.reader.ListeningPillPresence
import com.example.ui.reader.PillBounds
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.*
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** In-memory content only. Exercise real Compose layouts and input; no live catalogue,
 * personal library, media session, network account or installed release is required. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w1280dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TabletSurfaceTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private fun content(body: @Composable () -> Unit) {
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalReduceMotion provides true, LocalWenkuReduceMotion provides true,
                    LocalRenderQuality provides RenderQuality.LOW) { body() }
            }
        }
    }
    private fun bounds(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)
        .assertIsDisplayed().fetchSemanticsNode().boundsInRoot

    private fun shot(name: String) {
        val dest = System.getProperty("tablet.screens") ?: return
        File(dest).mkdirs()
        // PixelCopy needs a real compositor. Native Skia fixtures can draw the decor directly.
        val image = compose.runOnIdle {
            val view = compose.activity.window.decorView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also {
                view.draw(android.graphics.Canvas(it))
            }
        }
        try {
            File(dest, name + ".png").outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { image.recycle() }
    }

    @Test fun capIsAppliedBeforeFractionAndRichSheetUsesTwoPaneWidth() {
        val show = mutableStateOf(false)
        content {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Box(Modifier.adaptiveDialogWidth().height(80.dp).testTag("cap"))
                if (show.value) WenkuSheetHost(true, null, {}, wideMaxWidth = 840.dp) {
                    SheetColumns(Modifier.testTag("twin"),
                        primary = { Text("Left pane", Modifier.testTag("left")) },
                        secondary = { Text("Right pane", Modifier.testTag("right")) })
                }
            }
        }
        val cap = bounds("cap")
        assertTrue("dialog width " + cap, cap.width in 440f..520f)
        assertEquals(640f, cap.center.x, 1f)
        compose.runOnIdle { show.value = true }
        assertEquals(840f, bounds("twin").width, 1f)
        assertTrue(bounds("right").left > bounds("left").right)
    }

    @Test @Config(qualifiers = "zh-rCN-w360dp-h780dp-mdpi")
    fun compactWidthRemainsEightySixPercent() {
        content { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Box(Modifier.adaptiveDialogWidth().height(40.dp).testTag("cap"))
        } }
        assertEquals(360f * .86f, bounds("cap").width, 1f)
    }

    @Test fun quickModeRetainsItsRequestedWidthAtTheLeftAnchor() {
        content {
            WenkuMenuHost(true, Rect(104f, 220f, 152f, 268f), onDismiss = {}) {
                Box(Modifier.width(296.dp).height(180.dp).testTag("quick"))
            }
        }
        val quick = bounds("quick")
        assertEquals(296f, quick.width, 1f)
        assertEquals(112f, quick.left, 1f)
    }

    @Test fun sideSheetDoesNotDismissInwardThenClosesOutward() {
        val showing = mutableStateOf(true)
        var dismissed = 0
        content {
            WenkuSheetHost(showing.value, null, { dismissed++; showing.value = false },
                panelEdge = SheetEdge.Start, railWidth = 380.dp) {
                Box(Modifier.fillMaxSize().testTag("toc"))
            }
        }
        val start = bounds("toc")
        assertEquals(380f, start.width, 1f)
        assertTrue(start.left < 24f)
        compose.onNodeWithTag("toc").performTouchInput { swipeRight() }
        compose.runOnIdle { assertEquals(0, dismissed) }
        compose.onNodeWithTag("toc").performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals(1, dismissed) }
    }

    @Test fun listeningPillReachesRightThumbAndPreservesNavigationClearance() {
        content {
            ListeningPillPresence(PillBounds(ListeningDock(24.dp, rail = true), 64.dp), ended = false) {
                Box(Modifier.fillMaxSize().padding(horizontal = 16.dp).testTag("pill"))
            }
        }
        val pill = bounds("pill")
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertEquals(20f, root.right - pill.right, 1f)
        assertEquals(38f, root.bottom - pill.bottom, 1f)
        assertTrue(pill.width in 320f..360f)
    }

    @Test @Config(qualifiers = "zh-rCN-w800dp-h1280dp-mdpi")
    fun portraitDockAndStatisticsStayCentred() {
        content {
            Box(Modifier.fillMaxSize()) {
                StatisticsScreen(emptyList(), remember { MutableStateFlow(3600L) })
                AppBottomTabBar(List(5) { AppTabItem("Tab " + it, Icons.Filled.Home) }, 2, {},
                    modifier = Modifier.align(Alignment.BottomCenter))
            }
        }
        val dock = bounds("app_tab_bar_surface")
        assertEquals(460f, dock.width, 1f)
        assertEquals(400f, dock.center.x, 1f)
        assertTrue(bounds("daily_goal_dial").center.x > 400f)
        shot("stats-800x1280")
    }

    @Test fun landscapeYearShowsJanuaryAndDecemberWithoutHorizontalPan() {
        content { StatisticsScreen(emptyList(), remember { MutableStateFlow(7200L) }) }
        compose.onNodeWithTag("daily_goal_dial").assertIsDisplayed()
        shot("stats-1280x800")
        compose.onNodeWithTag("reading_calendar_period", useUnmergedTree = true)
            .performTouchInput { click(androidx.compose.ui.geometry.Offset(width * .77f, height * .5f)) }
        compose.onNodeWithTag("year_month_1", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("year_month_12", useUnmergedTree = true).assertIsDisplayed()
        shot("stats-year-1280x800")
    }

    @Test @Config(qualifiers = "zh-rCN-w800dp-h1280dp-mdpi")
    fun portraitChaptersUseTwoColumns() = checkChapters(false)

    @Test fun landscapePinnedActionsStayUsableWhenSelectingTheFiftiethChapter() = checkChapters(true)

    private fun checkChapters(landscape: Boolean) {
        val rows = List(80) { ComicChapter("fixture-" + it, "章节 " + (it + 1), order = it.toFloat()) }
        content {
            ComicChaptersScreen(
                book = SearchBook("fixture", "local", "冬日旅途", "样例作者"),
                chapters = rows, loading = false, error = null, downloadingChapters = emptySet(),
                downloadProgress = emptyMap(), pausedChapters = emptySet(),
                onBack = {}, onRetry = {}, onChapterClick = {}, onDownloadChapter = {},
                onDownloadAll = {}, onPauseDownload = {}, onResumeDownload = {}, onCancelDownload = {}
            )
        }
        val tools = bounds("chapter_pinned_tools")
        val grid = bounds("chapter_grid")
        assertTrue(tools.bottom <= grid.top + 1f)
        if (landscape) assertTrue(bounds("chapter_master").right < grid.left)
        else compose.onNodeWithTag("chapter_master").assertDoesNotExist()
        shot(if (landscape) "chapters-1280x800" else "chapters-800x1280")
        compose.onNodeWithTag("chapter_grid").performScrollToIndex(if (landscape) 49 else 50)
        val left = compose.onNodeWithText("章节 49", useUnmergedTree = true).assertIsDisplayed()
        val right = compose.onNodeWithText("章节 50", useUnmergedTree = true).assertIsDisplayed()
        assertTrue(left.fetchSemanticsNode().boundsInRoot.right < right.fetchSemanticsNode().boundsInRoot.left)
        right.performTouchInput { longClick() }
        compose.onNodeWithText("选未读").assertIsDisplayed()
        compose.onNodeWithText("选后 10 话").assertIsDisplayed().performClick()
        compose.onNodeWithText("已选 10 话").assertIsDisplayed()
        assertTrue(bounds("chapter_batch_dock").width <= 760f)
        assertEquals(tools.top, bounds("chapter_pinned_tools").top, 1f)
    }

    @Test fun animatedSwitchKeepsItsArtworkInsideARealFingerTarget() {
        var taps = 0
        content {
            CompositionLocalProvider(LocalRenderQuality provides RenderQuality.HIGH) {
                AppSwitch(false, { taps++ }, containerWidth = 44, containerHeight = 26, circleSize = 20, padding = 3)
            }
        }
        val toggle = compose.onNode(isToggleable()).assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
        toggle.performTouchInput { click(androidx.compose.ui.geometry.Offset(17f, 2f)) }
        compose.runOnIdle { assertEquals(1, taps) }
    }

    @Test fun hingePartitionsTheActualWorkspaceAfterTheRail() {
        content {
            val book = FoldPosture(FoldPose.Book, Rect(560f, 0f, 596f, 800f))
            CompositionLocalProvider(LocalFoldPosture provides book) {
                AdaptiveWorkspace(modifier = Modifier.fillMaxSize().padding(start = 84.dp),
                    splitAt = 1400.dp, landscapeOnly = true,
                    controls = { Box(Modifier.fillMaxSize().testTag("master")) },
                    content = { Box(Modifier.fillMaxSize().testTag("detail")) })
            }
        }
        compose.waitForIdle()
        assertEquals(552f, bounds("master").right, 1f)
        assertEquals(604f, bounds("detail").left, 1f)
    }
}
