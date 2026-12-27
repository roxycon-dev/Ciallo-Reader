package com.example.ui.reader

import android.app.Application
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import com.example.data.Book
import com.example.data.BookTextSpan
import com.example.data.BookTextStyle
import com.example.data.Chapter
import com.example.data.PreferencesManager
import com.example.data.SpokenParagraph
import com.example.data.TtsManager
import com.example.ui.ReaderScreen
import com.example.ui.components.CollapsingTabScreenHeader
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.pageturn.PageTurnType
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-320dpi", application = Application::class)
class ReaderFrameUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun offBlockSpeechKeepsTheSameStringAndLocalSpansInvalidateCorrectly() {
        var spoken by mutableStateOf(SpokenParagraph("outside", 80, 87))
        var query by mutableStateOf("ab")
        val style = SpanStyle(background = Color.Red)
        val spans = listOf(BookTextSpan(100, 101, BookTextStyle.Bold))
        var marks by mutableStateOf(listOf(ReaderMark(101, 103, false, Color.Green)))
        lateinit var rendered: AnnotatedString
        compose.setContent {
            val value = rememberScrollBlockText("ABab", 100, spans, marks, spoken, Color.Blue, query, style)
            SideEffect { rendered = value }
        }
        compose.waitForIdle()
        val initial = rendered
        assertEquals(listOf(0 to 1, 1 to 3, 0 to 2, 2 to 4), initial.spanStyles.map { it.start to it.end })
        compose.runOnIdle { spoken = SpokenParagraph("outside", 110, 117) }
        compose.waitForIdle()
        assertSame(initial, rendered)
        compose.runOnIdle { spoken = SpokenParagraph("xAB", 99, 102) }
        compose.waitForIdle()
        assertEquals(0 to 2, rendered.spanStyles.single { it.item.background == Color.Blue }.let { it.start to it.end })
        compose.runOnIdle { query = ""; marks = emptyList() }
        compose.waitForIdle()
        assertEquals(listOf(0 to 1, 0 to 2), rendered.spanStyles.map { it.start to it.end })
    }

    @Test fun headerReleasesHeightWithoutRecomposingItsSlotsThenRestores() {
        checkHeader(RenderQuality.MINIMAL)
    }

    @Test fun animatedHeaderReleasesAndRestoresTheSameHeight() {
        checkHeader(RenderQuality.LOW)
    }

    private fun checkHeader(quality: RenderQuality) {
        var fraction by mutableFloatStateOf(0f)
        var trailingCommits = 0
        var height = -1
        compose.setContent { MaterialTheme {
            CompositionLocalProvider(LocalRenderQuality provides quality) {
                CollapsingTabScreenHeader(
                    fractionSource = { fraction }, modifier = Modifier.onSizeChanged { height = it.height },
                    title = "发现", subtitle = "DISCOVER",
                    trailing = { SideEffect { trailingCommits++ } },
                )
            }
        } }
        compose.waitForIdle()
        val expanded = height
        val commits = trailingCommits
        assertTrue(expanded > 0)
        compose.runOnIdle { fraction = .4f }
        compose.waitForIdle()
        assertTrue("Expanded $expanded, compact $height", height in 1 until expanded)
        compose.runOnIdle { fraction = 1f }
        compose.waitForIdle()
        assertEquals(0, height)
        compose.runOnIdle { fraction = 0f }
        compose.waitForIdle()
        assertEquals(expanded, height)
        assertEquals(commits, trailingCommits)
    }

    @Test fun readerProgressDragSeeksChapter() = checkSeek(PageTurnType.SCROLL)

    @Test fun pagedProgressDragSeeksChapter() = checkSeek(PageTurnType.COVER)

    @Config(qualifiers = "zh-rCN-w1200dp-h800dp-land-160dpi")
    @Test fun wideProgressDragSeeksChapter() = checkSeek(PageTurnType.SCROLL)

    private fun checkSeek(mode: PageTurnType) {
        openReader(mode)
        compose.onRoot().performTouchInput { click(center) }
        val slider = compose.onNodeWithContentDescription("本章进度")
        slider.performTouchInput {
            down(centerLeft)
            moveTo(percentOffset(.35f, .5f))
        }
        compose.waitForIdle()
        slider.performTouchInput { moveTo(percentOffset(.8f, .5f)); up() }
        compose.waitForIdle()
        val progress = slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
        assertTrue("Progress $progress", progress > .5f)
    }

    @Test fun repeatedSearchResultClicks() {
        openReader()
        compose.onRoot().performTouchInput { click(center) }
        compose.onNodeWithContentDescription("更多").performClick()
        compose.onNodeWithText("全文搜索").performClick()
        compose.onNodeWithText("章内查找").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("纸晶")
        compose.mainClock.advanceTimeBy(500)
        val result = compose.onAllNodes(hasText("...", substring = true))[0]
        compose.waitUntil(3000) { compose.onAllNodes(hasText("...", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        result.performTouchInput { repeat(10) { click(center) } }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("关闭查找").assertDoesNotExist()
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    private fun openReader(mode: PageTurnType = PageTurnType.SCROLL) {
        val book = Book(id = 7, title = "试读", filePath = "local-test", totalChapters = 1)
        val chapter = Chapter(bookId = 7, chapterOrder = 0, title = "第一章",
            content = "纸晶测试正文，跟随帧时钟向前移动。\n".repeat(100))
        compose.setContent {
            val context = LocalContext.current
            val prefs = remember { PreferencesManager(context).apply { pageTurnMode = mode.id } }
            val tts = remember { TtsManager(context) }
            DisposableEffect(tts) { onDispose { tts.release() } }
            MaterialTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MINIMAL) {
                    ReaderScreen(
                        book = book, bookTitle = book.title, chapters = listOf(chapter),
                        readerLoading = false, loadedChapterIndices = setOf(0), readerLoadError = null,
                        onRetryLoad = {}, onEnsureChapterLoaded = { _, _ -> }, onBack = {},
                        onUpdateProgress = { _, _, _, _ -> }, prefs = prefs, ttsManager = tts,
                        highlights = emptyList(), bookmarks = emptyList(),
                        onAddBookmark = { _, _, _, _, _ -> }, onDeleteBookmark = {},
                        onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                        searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {},
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun scrollingReaderMenuStartsAndStopsAutomaticMotion() {
        openReader()
        val scroll = compose.onNode(hasScrollAction() and hasAnyDescendant(hasText("纸晶测试正文", substring = true)),
            useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue(scroll.maxValue() > 100f)
        val before = scroll.value()
        compose.onRoot().performTouchInput { click(center) }
        compose.onNodeWithContentDescription("更多").performClick()
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("自动滚屏").performClick()
        compose.mainClock.advanceTimeBy(1_300)
        compose.waitForIdle()
        val moving = scroll.value()
        assertTrue("Position: $before -> $moving", moving > before && moving < before + 150f)
        compose.onNodeWithText("自动滚屏中 · 点击停止").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        val stopped = scroll.value()
        assertTrue("Stop must not seek: $moving -> $stopped", stopped - moving in 0f..6f)
        compose.mainClock.advanceTimeBy(750)
        compose.waitForIdle()
        assertEquals(stopped, scroll.value(), 0f)
    }
}
