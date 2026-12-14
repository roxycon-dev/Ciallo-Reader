package com.example.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.example.source.ComicChapter
import com.example.source.SearchBook
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalHapticsEnabled
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.pageturn.PageTurnContainer
import com.example.ui.pageturn.PageTurnType
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w411dp-h1100dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GestureBookmarkTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun novelPullUsesRawDpAndHysteresisWithoutActivatingOnCancelOrPageReplacement() {
        var bookmarks = 0
        var page by mutableIntStateOf(1)
        var menu by mutableStateOf(false)
        var taps = 0
        var turns = 0
        compose.setContent {
            CompositionLocalProvider(LocalRenderQuality provides RenderQuality.HIGH,
                LocalReduceMotion provides true, LocalHapticsEnabled provides false) {
                MaterialTheme {
                    PageTurnContainer(
                        pageTurnMode = PageTurnType.SLIDE.id, pageKey = page, menuVisible = menu,
                        currentContent = { Box(Modifier.fillMaxSize()) }, nextContent = {}, prevContent = {},
                        onNextPage = { turns++ }, onPrevPage = { turns++ }, onClickCenter = { taps++ },
                        onClickLeft = { taps++ }, onClickRight = { taps++ }, onToggleBookmark = { bookmarks++ },
                        modifier = Modifier.testTag("reader"),
                    )
                }
            }
        }
        val reader = compose.onNodeWithTag("reader").assertIsDisplayed()
        fun pull(dp: Int) = reader.performTouchInput {
            down(Offset(center.x, 50.dp.toPx()))
            moveBy(Offset(0f, dp.dp.toPx()), 50)
        }
        pull(79).performTouchInput { up() }
        assertEquals(0, bookmarks) // 158 physical px is still short of 80 dp at 2x
        pull(85)
        val charged = compose.onNodeWithText("松开即可保存书签")
        charged.assertIsDisplayed()
        reader.performTouchInput { moveBy(Offset(0f, -15.dp.toPx())) }
        charged.assertIsDisplayed()
        assertEquals(0, bookmarks)
        reader.performTouchInput { up() }
        compose.runOnIdle { assertEquals(1, bookmarks) }
        pull(85).performTouchInput { moveBy(Offset(0f, -25.dp.toPx())) }
        charged.assertDoesNotExist()
        reader.performTouchInput { up() }
        pull(85).performTouchInput { cancel() }
        pull(85).performTouchInput { down(1, center); up(1); up(0) }
        pull(85)
        compose.runOnIdle { page++ }
        reader.performTouchInput { up() }
        pull(85)
        compose.runOnIdle { menu = true }
        reader.performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(1, bookmarks)
            assertEquals(0, turns)
            assertEquals(0, taps)
            menu = false
        }
        reader.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, taps) }
    }

    @Test fun comicDirectoryCommitsOnceAfterCrossingFortyDpAndCancelsBelowTheRetreatPoint() {
        val changes = mutableListOf<Boolean>()
        var marked by mutableStateOf(false)
        var opens = 0
        val book = SearchBook("book", "fixture", "测试漫画", "测试作者")
        val title = "书签手势专用"
        val chapters = listOf(ComicChapter("fixture-chapter", title, order = 0f))
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.HIGH,
                    LocalReduceMotion provides true, LocalHapticsEnabled provides false) {
                    ComicChaptersScreen(
                        book = book, chapters = chapters,
                        loading = false, error = null, downloadingChapters = emptySet(),
                        downloadProgress = emptyMap(), pausedChapters = emptySet(),
                        onBack = {}, onRetry = {}, onChapterClick = { opens++ }, onDownloadChapter = {},
                        onDownloadAll = {}, onPauseDownload = {}, onResumeDownload = {}, onCancelDownload = {},
                        bookmarkedChapterIds = if (marked) setOf("fixture-chapter") else emptySet(),
                        onSetChapterBookmark = { id, index, value ->
                            assertEquals("fixture-chapter", id)
                            assertEquals(0, index)
                            marked = value
                            changes.add(value)
                        },
                    )
                }
            }
        }
        val row = compose.onNodeWithContentDescription("$title，", substring = true).assertIsDisplayed()
        fun drag(dp: Int) = row.performTouchInput { down(center); moveBy(Offset(dp.dp.toPx(), 0f), 50) }
        drag(35).performTouchInput { up() }
        compose.runOnIdle { assertTrue(changes.isEmpty()) }
        drag(45).performTouchInput { moveBy(Offset(-8.dp.toPx(), 0f)) }
        compose.runOnIdle { assertTrue(changes.isEmpty()) }
        row.performTouchInput { up() }
        compose.runOnIdle { assertEquals(listOf(true), changes) }
        drag(45).performTouchInput { moveBy(Offset(-16.dp.toPx(), 0f)); up() }
        drag(45).performTouchInput { cancel() }
        drag(45).performTouchInput { down(1, center); up(1); up(0) }
        drag(45).performTouchInput { moveBy(Offset(-95.dp.toPx(), 0f)); up() }
        compose.runOnIdle { assertEquals(listOf(true), changes) }
        drag(-45).performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(listOf(true, false), changes)
            assertEquals(0, opens)
        }
        row.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, opens) }
    }
}
