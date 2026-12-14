package com.example.ui.reader

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.Book
import com.example.data.Bookmark
import com.example.data.Chapter
import com.example.data.PreferencesManager
import com.example.data.TtsManager
import com.example.ui.ReaderScreen
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.pageturn.PageTurnType
import com.example.ui.theme.LocalAppDarkTheme
import com.example.ui.wenku.wenkuColors
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Walk public reader controls; no navigation state, bar visibility or slider value is injected. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-320dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderW5EntryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var exits = 0

    @OptIn(ExperimentalSharedTransitionApi::class)
    private fun openBook(reduced: Boolean = true) {
        val book = Book(id = 21, title = "泊岸", filePath = "sample", totalChapters = 2)
        val chapters = List(2) { n -> Chapter(bookId = 21, chapterOrder = n,
            title = if (n == 0) "甲 · 渡口" else "乙 · 船笛",
            content = "天还未亮，渡船已经离岸。\n" + "潮水敲打着石阶。\n".repeat(180)) }
        val mark = Bookmark(88, book.id, 0, 0, "记号一", "渡船离岸")
        compose.setContent {
            val context = LocalContext.current
            val prefs = remember { PreferencesManager(context).apply {
                readerTheme = 3; pageTurnMode = PageTurnType.COVER.id; showOverlayHeaderFooter = true
                fontSize = 18f; lineHeight = 28f
            } }
            val tts = remember { TtsManager(context) }
            DisposableEffect(tts) { onDispose { tts.release() } }
            MaterialTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.HIGH, LocalReduceMotion provides reduced) {
                    BackHandler { exits++ }
                    ReaderScreen(
                        book = book, bookTitle = book.title, chapters = chapters,
                        readerLoading = false, loadedChapterIndices = chapters.indices.toSet(), readerLoadError = null,
                        onRetryLoad = {}, onEnsureChapterLoaded = { _, _ -> }, onBack = { exits++ },
                        onUpdateProgress = { _, _, _, _ -> }, prefs = prefs, ttsManager = tts,
                        highlights = emptyList(), bookmarks = listOf(mark),
                        onAddBookmark = { _, _, _, _, _ -> }, onDeleteBookmark = {},
                        onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                        searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {},
                    )
                }
            }
        }
        chapter(1)
    }

    private fun chapter(n: Int) {
        compose.waitUntil(15_000) {
            compose.onAllNodesWithText("CHAPTER 0$n").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
    }
    private fun hud() {
        compose.onRoot().performTouchInput { click() }
        action("排版设置").assertIsDisplayed()
    }
    private fun action(label: String) = compose.onNodeWithContentDescription(label)
    private fun back() {
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test @Config(qualifiers = "zh-rCN-w900dp-h780dp-160dpi")
    fun directAndLiftEnterTheWholeViewportAndBackNeverExitsTheBook() {
        openBook()
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val cylinder = compose.onNodeWithTag("reader-page-cylinder")
        hud()
        action("快速翻页").assertIsDisplayed().performClick()
        assertEquals(root, cylinder.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithText("CHAPTER 01").assertDoesNotExist()
        back()
        cylinder.assertDoesNotExist()
        action("排版设置").assertDoesNotExist()
        hud()
        compose.onNodeWithTag("reader-progress-track").performTouchInput {
            swipe(center, center - Offset(0f, 70.dp.toPx()), 250)
        }
        assertEquals(root, cylinder.assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithText("取消").performClick()
        cylinder.assertDoesNotExist()
        hud()
        back()
        action("排版设置").assertDoesNotExist()
        assertEquals(0, exits)
    }

    @Test fun horizontalSeekShowsOnePreviewAndCancelRestoresTheDock() {
        openBook()
        hud()
        val slider = compose.onNode(hasContentDescription("本章进度") and
            SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        val preview = compose.onNodeWithTag("reader-drag-preview")
        slider.performTouchInput {
            down(Offset(width * .21f, center.y))
            moveTo(Offset(width * .65f, center.y), 150)
        }
        preview.assertIsDisplayed()
        compose.onAllNodesWithText("本章第", substring = true).assertCountEquals(1)
        action("排版设置").assertDoesNotExist()
        slider.performTouchInput { cancel() }
        preview.assertDoesNotExist()
        action("排版设置").assertIsDisplayed()
        compose.onNodeWithTag("reader-page-cylinder").assertDoesNotExist()
        chapter(1)
    }

    @Test fun contentsAndAnnotationJumpDoNotRestoreTheHud() {
        openBook()
        hud()
        action("目录").performClick()
        compose.onNode(hasText("乙 · 船笛") and hasAnyAncestor(isDialog())).performClick()
        chapter(2)
        action("排版设置").assertDoesNotExist()
        hud()
        action("更多").performClick()
        compose.onNodeWithText("书签与批注").performClick()
        compose.onNodeWithText("记号一").performClick()
        chapter(1)
        action("排版设置").assertDoesNotExist()
        assertEquals(0, exits)
    }

    @Test fun chapterSearchResultKeepsTheHudClosed() {
        openBook()
        hud()
        action("更多").performClick()
        compose.onNodeWithText("全文搜索").performClick()
        compose.onNodeWithText("章内查找").performClick()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("离岸")
        val result = hasText("天还未亮", substring = true) and hasAnyAncestor(isDialog()) and hasClickAction()
        compose.waitUntil(8_000) { compose.onAllNodes(result).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(result).performClick()
        compose.onNode(isDialog()).assertDoesNotExist()
        action("排版设置").assertDoesNotExist()
        compose.onAllNodesWithText("离岸", substring = true).onFirst().assertIsDisplayed()
        assertEquals(0, exits)
    }

    @Test fun holdAtEitherCornerClosesOnReleaseNotOnTheTapTimeout() {
        openBook()
        val footer = compose.onNode(hasClickAction() and hasText("%", substring = true))
        val info = compose.onNodeWithText("本章约剩", substring = true)
        for (left in listOf(true, false)) {
            footer.performTouchInput { down(Offset(if (left) 8.dp.toPx() else width - 8.dp.toPx(), center.y)) }
            compose.mainClock.advanceTimeBy(340)
            info.assertIsDisplayed()
            compose.mainClock.advanceTimeBy(1_950)
            info.assertIsDisplayed()
            footer.performTouchInput { up() }
            compose.mainClock.advanceTimeBy(360)
            info.assertDoesNotExist()
            chapter(1)
        }
    }

    @Test fun dragHandleDismissesTheRealSettingsAndKeepsTheReaderOpen() {
        openBook(reduced = false)
        hud()
        action("排版设置").performClick()
        compose.onNodeWithTag("reading-settings-handle").assertIsDisplayed().performTouchInput {
            swipe(center, center + Offset(0f, 177.dp.toPx()), 160)
        }
        compose.onNode(isDialog()).assertDoesNotExist()
        chapter(1)
        assertEquals(0, exits)
    }

    @Test fun paperThemeControlsBothSheetAndSelectionWithoutChangingTheApp() {
        var theme by mutableIntStateOf(3)
        var observed: List<Any?> = emptyList()
        compose.setContent {
            val context = LocalContext.current
            val prefs = remember { PreferencesManager(context) }
            CompositionLocalProvider(LocalAppDarkTheme provides false) {
                ReaderPaperScope(theme, prefs) {
                    val glass = LocalReadingGlass.current
                    val state = listOf(LocalAppDarkTheme.current, wenkuColors().isDark,
                        MaterialTheme.colorScheme.background, glass.tint, glass.ink)
                    SideEffect { observed = state }
                }
                check(!LocalAppDarkTheme.current)
            }
        }
        for (index in listOf(3, 1, 5, 2, 4, 0)) {
            compose.runOnIdle { theme = index }
            compose.runOnIdle {
                val night = index == 3 || index == 5
                val (paper, ink) = readerPaperColors(index)
                assertEquals(listOf(night, night, paper, paper, ink), observed)
            }
        }
    }

    @Test fun traceUsesRealBaselinesAndClippedLinesWithNoNewlineBridge() {
        lateinit var layout: TextLayoutResult
        val text = "折角\n轻舟\n银烛"
        compose.setContent {
            BasicText(text, style = TextStyle(fontSize = 21.sp, lineHeight = 34.sp), onTextLayout = { layout = it })
        }
        compose.runOnIdle {
            val clip = Rect(0f, 0f, layout.size.width.toFloat(), layout.getLineBottom(1))
            val lines = readerInkLines(layout, ReaderInkTrace(TextRange(text.length, 1), clip))
            assertEquals(2, lines.size)
            lines.forEachIndexed { i, line -> assertEquals(layout.getLineBaseline(i), line.baseline, .01f) }
            assertTrue(lines[0].bounds.left > lines[1].bounds.left)
            assertTrue(lines[0].bounds.bottom <= lines[1].bounds.top)
            assertTrue(readerInkLines(layout, ReaderInkTrace(TextRange(2, 3), clip)).isEmpty())
            assertEquals(0f, handleFan(40f), .01f)
            assertEquals(27f, handleFan(5f), .01f)
            assertTrue(handleFan(12f) > handleFan(24f))
        }
    }
}
