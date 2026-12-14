package com.example.ui.reader

import android.app.Application
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.Book
import com.example.data.Chapter
import com.example.data.PreferencesManager
import com.example.data.TtsManager
import com.example.ui.ReaderScreen
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalReduceMotion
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
class ReaderContinuityTest {
    @get:Rule val compose = createComposeRule()
    private val names = listOf("桃花渡", "山水间", "归来时", "天已明")
    private val logs = mutableListOf<Pair<Int, Int>>()
    private val requested = mutableListOf<Int>()
    private val onlineReports = mutableListOf<Pair<Int, Boolean>>()
    private var ready by mutableStateOf(setOf(0, 1, 2, 3))
    private var problem by mutableStateOf<String?>(null)
    private var retries = 0
    private var restored = 0
    private var interceptRelease = false
    private var releaseIntercepted = false

    @OptIn(ExperimentalSharedTransitionApi::class)
    private fun start(
        scroll: Boolean, index: Int = 0, offset: Int = 0, lines: Int = 5,
        previousLines: Int = lines, online: Boolean = false, incognito: Boolean = false, reduced: Boolean = true,
    ) {
        val book = Book(id = 22, title = "试读", filePath = "local", totalChapters = names.size,
            currentChapterIndex = index, scrollOffset = offset)
        val original = names.mapIndexed { n, title ->
            Chapter(bookId = 22, chapterOrder = n, title = title,
                content = (1..(if (n < index) previousLines else lines)).joinToString("\n") { "$title 第 $it 行的正文。" })
        }
        compose.setContent {
            val context = LocalContext.current
            val prefs = remember { PreferencesManager(context).apply {
                readerTheme = 1
                incognitoBrowsingEnabled = incognito
                pageTurnMode = if (scroll) PageTurnType.SCROLL.id else PageTurnType.COVER.id
                showOverlayHeaderFooter = true
            } }
            val tts = remember { TtsManager(context) }
            DisposableEffect(tts) { onDispose { tts.release() } }
            MaterialTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MINIMAL,
                    LocalReduceMotion provides reduced) {
                    val interception = if (interceptRelease) Modifier.pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                event.changes.filter { it.changedToUp() }.forEach {
                                    releaseIntercepted = true
                                    it.consume()
                                }
                            }
                        }
                    } else Modifier
                    Box(interception.fillMaxSize()) {
                        ReaderScreen(
                            book = book, bookTitle = book.title,
                            chapters = original.mapIndexed { i, c -> if (i in ready) c else c.copy(content = "") },
                            readerLoading = false, loadedChapterIndices = ready, readerLoadError = problem,
                            onRetryLoad = { retries++; problem = null },
                            onEnsureChapterLoaded = { _, chapter -> requested += chapter }, onBack = {},
                            onReturnToLoaded = { restored++; problem = null; index },
                            onUpdateProgress = { _, chapter, pixel, _ -> logs += chapter to pixel },
                            onlineBookKey = if (online) "online:local-test:book" else null,
                            onlineChapterKeys = if (online) names.indices.map(Int::toString) else null,
                            onOnlinePosition = { chapter, page, count, done ->
                                if (done) assertEquals(count - 1, page)
                                onlineReports += chapter to done
                            },
                            prefs = prefs, ttsManager = tts, highlights = emptyList(), bookmarks = emptyList(),
                            onAddBookmark = { _, _, _, _, _ -> }, onDeleteBookmark = {},
                            onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                            searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {},
                        )
                    }
                }
            }
        }
        await { logs.any { it.first == index } }
    }

    private fun await(check: () -> Boolean) {
        compose.waitUntil(12_000) { compose.waitForIdle(); check() }
    }

    // Neighbour preparation is genuinely asynchronous. Wait for the actual stable row
    // key, never a guessed delay or the presence of the current chapter alone.
    private fun awaitNeighbour(index: Int, present: Boolean = true) {
        val key = index.toLong() shl 32
        await {
            val info = compose.onNode(hasScrollAction() and hasAnyDescendant(
                hasText("行的正文", substring = true)), useUnmergedTree = true).fetchSemanticsNode().config
            (info[SemanticsProperties.IndexForKey](key) >= 0) == present
        }
    }

    private fun selected(n: Int): Boolean = compose.onAllNodesWithText(
        names[n] + " 第 1 行", substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun showControls() {
        compose.onRoot().performTouchInput { click(center) }
        compose.waitForIdle()
    }

    private fun turn(forward: Boolean) {
        val name = if (forward) "下一章" else "上一章"
        compose.onNodeWithContentDescription(name).performClick()
        compose.waitForIdle()
    }

    @Test fun pendingPageIsRetainedThenFailureAndReturnPreserveOldProgress() {
        ready = setOf(0)
        start(scroll = false)
        assertTrue(selected(0))
        showControls()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("下一章").performClick()
        compose.mainClock.advanceTimeBy(110)
        compose.waitForIdle()
        assertTrue(selected(0))
        compose.onNodeWithContentDescription("正在加载章节").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(160)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("正在加载章节").assertExists()
        assertTrue(selected(0))
        compose.mainClock.autoAdvance = true
        compose.runOnIdle { problem = "离线" }
        compose.onNodeWithText("重试加载").performClick()
        assertEquals(1, retries)
        assertTrue(selected(0))
        compose.runOnIdle { problem = "离线" }
        compose.onNodeWithText("返回阅读").performClick()
        await { requested.lastOrNull() == 0 && restored == 1 }
        assertTrue(selected(0))
        assertFalse(logs.any { it.first == 1 })
    }

    @Test fun cachedNextAndPreviousTurnsReuseRealPagesWithoutProgressOverlay() {
        start(scroll = false, index = 1)
        showControls()
        turn(true)
        await { selected(2) && logs.any { it.first == 2 } }
        compose.onNodeWithContentDescription("正在加载章节").assertDoesNotExist()
        turn(false)
        await { selected(1) && logs.lastOrNull()?.first == 1 }
        assertEquals(listOf(1, 2, 1), requested)
        assertFalse(logs.any { it.second < 0 || it.second == Int.MAX_VALUE })
    }

    @Test fun lazyScrollCrossesBothWaysAndRebasesProgressToTheVisibleChapter() {
        start(scroll = true, index = 1, offset = 126, lines = 24)
        awaitNeighbour(2)
        val target = compose.onNode(hasScrollAction() and hasAnyDescendant(
            hasText("行的正文", substring = true)), useUnmergedTree = true)
        val pixels = target.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertEquals(126f, pixels.value(), .1f)
        assertEquals(1, requested.last())
        val jump = pixels.maxValue() - pixels.value() + 101
        target.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, jump) }
        await { requested.lastOrNull() == 2 && logs.lastOrNull()?.first == 2 }
        assertTrue("Stored wrong chapter pixel: $logs", logs.last().second in 0..180)
        assertTrue(selected(2))
        target.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -300f) }
        await { requested.lastOrNull() == 1 && logs.lastOrNull()?.first == 1 }
        assertEquals(listOf(1, 2, 1), requested)
        assertTrue("Expected previous chapter's tail, saw $logs", logs.last().second > 800)
        assertFalse(logs.any { it.first == 0 || it.first == 3 })
    }

    @Test fun insertingThenEvictingPreviousDoesNotMoveTheBookmarkOrEmitItsIndex() {
        ready = setOf(1)
        start(scroll = true, index = 1, offset = 470, lines = 80)
        fun pixel(): Float = compose.onNode(hasScrollAction() and hasAnyDescendant(
            hasText("行的正文", substring = true)), useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        assertEquals(470f, pixel(), .1f)
        compose.runOnIdle { ready = setOf(0, 1, 2) }
        awaitNeighbour(0)
        compose.waitForIdle()
        assertEquals(470f, pixel(), .1f)
        compose.runOnIdle { ready = setOf(1, 2) }
        awaitNeighbour(0, present = false)
        compose.waitForIdle()
        assertEquals(470f, pixel(), .1f)
        assertEquals(listOf(1), requested)
        assertTrue(logs.all { it == 1 to 470 })
    }

    @Test fun veryLongPreviousChapterCannotStealViewportOrProgressDuringInsertionOrEviction() {
        ready = setOf(1)
        // More than 230,000 UTF-16 units, i.e. beyond the nearest-key lookup window
        // in Foundation 1.7.6 even at the largest supported paragraph chunk size.
        start(scroll = true, index = 1, offset = 1_374, lines = 100, previousLines = 16_000)
        val target = compose.onNode(hasScrollAction() and hasAnyDescendant(
            hasText("行的正文", substring = true)), useUnmergedTree = true)
        fun index(): Int = target.fetchSemanticsNode().config[SemanticsProperties.IndexForKey](1L shl 32)
        fun verify() {
            compose.waitForIdle()
            assertEquals("requested=$requested progress=$logs", listOf(1), requested)
            assertTrue("progress=$logs", logs.isNotEmpty() && logs.all { it == 1 to 1_374 })
            assertTrue(selected(1))
            assertEquals(1_374f, target.fetchSemanticsNode().config[
                SemanticsProperties.VerticalScrollAxisRange].value(), .1f)
        }
        verify()
        compose.runOnIdle { ready = setOf(0, 1, 2) }
        await { index() >= 150 || requested.lastOrNull() != 1 }
        verify()
        assertTrue("previous rows=${index()}", index() >= 150)
        compose.runOnIdle { ready = setOf(1, 2) }
        await { index() == 0 || requested.lastOrNull() != 1 }
        verify()
        assertEquals(0, index())
    }

    private fun forwardOnlineCrossing(incognito: Boolean = false): SemanticsNodeInteraction {
        start(scroll = true, index = 1, offset = 540, lines = 30, online = true, incognito = incognito)
        awaitNeighbour(2)
        val target = compose.onNode(hasScrollAction() and hasAnyDescendant(
            hasText("行的正文", substring = true)), useUnmergedTree = true)
        val pixels = target.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        val jump = pixels.maxValue() - pixels.value() + 101
        target.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, jump) }
        await { requested.lastOrNull() == 2 && logs.lastOrNull()?.first == 2 }
        return target
    }

    @Test fun crossingAnOnlineChapterWithoutStoppingAtItsLastPixelStillReportsReadExactlyOnce() {
        val target = forwardOnlineCrossing()
        await { onlineReports.any { it.first == 2 } }
        assertEquals("reports=$onlineReports", listOf(1 to true), onlineReports.filter { it.second })
        assertTrue(onlineReports.indexOf(1 to true) < onlineReports.indexOfFirst { it.first == 2 })
        target.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -300f) }
        await { requested.lastOrNull() == 1 && logs.lastOrNull()?.first == 1 }
        assertEquals("reverse must not complete 2", listOf(1 to true), onlineReports.filter { it.second })
    }

    @Test fun crossingAnOnlineChapterInIncognitoNeverReportsRead() {
        forwardOnlineCrossing(incognito = true)
        assertFalse(onlineReports.toString(), onlineReports.any { it.second })
    }

    @Test fun explicitNextDoesNotMarkSkippedOnlineTextAsRead() {
        start(scroll = true, index = 1, offset = 265, lines = 30, online = true)
        awaitNeighbour(2)
        showControls()
        turn(true)
        await { requested.lastOrNull() == 2 && logs.lastOrNull()?.first == 2 }
        assertFalse(onlineReports.toString(), onlineReports.any { it.second })
    }

    private fun pullUnloadedBoundary(fast: Boolean = false): SemanticsNodeInteraction {
        ready = setOf(1)
        start(scroll = true, index = 1, lines = 3, reduced = !fast)
        val target = compose.onRoot()
        target.performTouchInput {
            down(0, Offset(center.x, height * .76f))
            if (fast) repeat(12) { moveBy(0, Offset(0f, -34f)) }
            else repeat(68) { moveBy(0, Offset(0f, -6f)) }
        }
        compose.waitForIdle()
        compose.onNodeWithText("松开切换下一章").assertExists()
        assertEquals(listOf(1), requested)
        return target
    }

    private fun assertBoundaryCancelled() {
        compose.waitForIdle()
        assertEquals(listOf(1), requested)
        assertTrue(logs.all { it.first == 1 })
        compose.onNodeWithText("松开切换下一章").assertDoesNotExist()
        assertTrue(selected(1))
    }

    @Test fun cancelledThresholdPullNeverSwitchesChapter() {
        pullUnloadedBoundary().performTouchInput { cancel() }
        assertBoundaryCancelled()
    }

    @Test fun aConsumedReleaseCannotCommitEvenAfterAFullPull() {
        interceptRelease = true
        pullUnloadedBoundary(fast = true).performTouchInput { up(0) }
        assertTrue(releaseIntercepted)
        assertBoundaryCancelled()
    }

    @Test fun secondFingerInvalidatesAThresholdPull() {
        pullUnloadedBoundary().performTouchInput {
            down(1, center + Offset(44f, 0f))
            up(1)
            repeat(46) { moveBy(0, Offset(0f, -6f)) }
            up(0)
        }
        assertBoundaryCancelled()
    }

    @Test fun normalSinglePointerUpAfterThresholdSwitchesExactlyOnce() {
        pullUnloadedBoundary(fast = true).performTouchInput { up(0) }
        await { requested.lastOrNull() == 2 }
        assertEquals(listOf(1, 2), requested)
        assertTrue(logs.all { it.first == 1 })
    }

    @Test fun actualTouchCanScrollAcrossAChapterWithoutOpeningControls() {
        start(scroll = true, index = 1, lines = 42)
        awaitNeighbour(2)
        val target = compose.onNode(hasScrollAction() and hasAnyDescendant(
            hasText("行的正文", substring = true)), useUnmergedTree = true)
        val pixels = target.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        target.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, pixels.maxValue() - 400) }
        compose.waitForIdle()
        target.performTouchInput { swipeUp(durationMillis = 800) }
        compose.waitForIdle()
        await { requested.lastOrNull() == 2 }
        compose.onNodeWithContentDescription("更多").assertDoesNotExist()
        assertEquals(listOf(1, 2), requested)
    }

    @Test fun farLazyRevealKeepsRawImageAndSpeechOffsetsAndReusesPrefetchedLayout() {
        val raw = buildString {
            append("序章🙂\n".repeat(254))
            append("[IMG:unresolved|800|1200][IMG:unresolved-2|120|30]\n")
            repeat(3_600) { append("第 $it 行，向晚的渡船停靠江边。𠮷野🙂\n") }
        }
        val chapters = listOf(
            Chapter(bookId = 90, chapterOrder = 0, title = "甲", content = "甲章"),
            Chapter(bookId = 90, chapterOrder = 1, title = "乙", content = raw),
            Chapter(bookId = 90, chapterOrder = 2, title = "丙", content = "丙章"),
        )
        var active by mutableIntStateOf(0)
        val state = ContinuousScrollState()
        var displayed: ContinuousWindow? = null
        var layout: com.example.ui.ReaderChapterLayout? = null
        var jump: ((Int) -> Unit)? = null
        var landed = false
        compose.setContent {
            val density = LocalDensity.current
            val layouts = rememberReaderWindow(chapters, setOf(0, 1, 2), active, false)
            val body = TextStyle(fontSize = 18.sp, lineHeight = 28.sp)
            val width = with(density) { 328.dp.roundToPx() }
            val window = rememberContinuousWindow(chapters, layouts, active, width, 1_300, body, Color.Black, "auto")
            val scope = rememberCoroutineScope()
            if (window != null) {
                ContinuousNovelBody(window, state, null, 16, body, Color.Black, emptyMap(), null,
                    Color.Transparent, -1, null, SpanStyle(), {}, {}, {}, Modifier.fillMaxSize())
                SideEffect {
                    displayed = window
                    layout = layouts[1]
                    jump = { offset ->
                        scope.launch {
                            state.reveal(window.current, offset, follow = false, alignStart = true)
                            landed = true
                        }
                    }
                }
            }
        }
        await { displayed?.chapters?.size == 2 }
        val prefetched = layout
        val section = displayed!!.chapters.last()
        assertTrue(section.blocks.size > 40)
        assertEquals(raw, section.blocks.joinToString("") { it.raw.raw })
        assertEquals(2, section.blocks.count { it.raw is NovelInlineImages.InlineBlock.Image })
        val image = section.blocks.first { it.raw is NovelInlineImages.InlineBlock.Image }
        assertEquals(raw.indexOf("[IMG:"), image.offset)
        assertEquals(image.heightPx, section.section.top(section.blockAt(image.offset) + 2) -
            section.section.top(section.blockAt(image.offset) + 1))
        compose.runOnIdle { active = 1 }
        await { displayed?.active == 1 && state.owns(1) }
        assertTrue("Layout should transfer by reference", prefetched === layout)
        assertTrue("Measured section should transfer by reference", section === displayed!!.current)
        val target = raw.indexOf("第 2939 行")
        val block = section.blockAt(target)
        assertNull(section.mounted[block])
        compose.runOnIdle { jump!!(target) }
        await { landed && section.mounted.containsKey(block) }
        val row = section.blocks[block]
        val paragraph = section.mounted.getValue(block)
        val local = target - row.offset
        val line = paragraph.getLineForOffset(local)
        val y = section.section.top(block + 1) + paragraph.getLineTop(line).toInt()
        assertEquals(y, state.value)
        assertEquals(row.offset + paragraph.getLineStart(line), section.offsetAt(state.value))
        assertTrue("Only mounted rows may retain paragraphs", section.mounted.size < 7)
    }
}
