package com.example.ui.reader

import android.app.Application
import android.view.View
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.data.Book
import com.example.data.Chapter
import com.example.data.PreferencesManager
import com.example.data.TtsManager
import com.example.ui.ReaderScreen
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.pageturn.PageTurnType
import com.example.ui.wenku.FoldPose
import com.example.ui.wenku.FoldPosture
import com.example.ui.wenku.LocalFoldPosture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Synthetic FoldingFeature coordinates, real ReaderScreen, real pagination and page-turn input. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w840dp-h760dp-mdpi", application = Application::class)
class FoldReaderSurfaceTest {
    @Target(AnnotationTarget.FUNCTION)
    @Retention(AnnotationRetention.RUNTIME)
    private annotation class QueuedFrames

    private lateinit var compose: ComposeContentTestRule
    private var queuedFrames = false

    // Reflow disposes lifecycle-bound UI after background layout returns. Queue those
    // frames on the test clock; leave the manual tabletop timer on its normal clock.
    @get:Rule val host = TestRule { statement, test ->
        queuedFrames = test.getAnnotation(QueuedFrames::class.java) != null
        compose = if (queuedFrames) createComposeRule(effectContext = kotlinx.coroutines.test.StandardTestDispatcher())
            else createComposeRule()
        compose.apply(statement, test)
    }
    private var fold by mutableStateOf(FoldPosture.None)
    private var viewport = Rect.Zero
    private lateinit var view: View
    private val offsets = mutableListOf<Int>()
    private data class Position(val leaf: Int, val count: Int, val done: Boolean)
    private val reports = mutableListOf<Position>()
    private var transferError by mutableStateOf<String?>(null)
    private var requestedChapter = -1
    private val text = (1..220).joinToString("\n") { "春江第" + it + "段，船过石桥，岸边的柳树刚刚抽出新芽。" }

    // Four leaves with the 1.75× default leading and 8dp inter-paragraph gap.
    private val fourLeafChapter = text.lineSequence().take(35).joinToString("\n")

    @OptIn(ExperimentalSharedTransitionApi::class)
    private fun open(online: Boolean = false, privateMode: Boolean = false, withPendingNext: Boolean = false, onlineText: String = fourLeafChapter) {
        val book = Book(id = 25, title = "试读", filePath = "fixture", totalChapters = if (withPendingNext) 2 else 1)
        val chapters = listOf(
            Chapter(bookId = book.id, chapterOrder = 0, title = "春水", content = if (online) onlineText else text)
        ) + if (withPendingNext) listOf(
            Chapter(bookId = book.id, chapterOrder = 1, title = "未加载", content = "")
        ) else emptyList()
        compose.setContent {
            val context = LocalContext.current
            view = LocalView.current
            val prefs = remember { PreferencesManager(context).apply {
                pageTurnMode = PageTurnType.COVER.id
                readerTheme = 1
                incognitoBrowsingEnabled = privateMode
                firstLineIndent = false
                showOverlayHeaderFooter = true
            } }
            val tts = remember { TtsManager(context) }
            DisposableEffect(tts) { onDispose { tts.release() } }
            MaterialTheme {
                CompositionLocalProvider(
                    LocalRenderQuality provides RenderQuality.MINIMAL,
                    LocalReduceMotion provides true,
                    LocalFoldPosture provides fold
                ) {
                    Box(Modifier.fillMaxSize().onGloballyPositioned { viewport = it.boundsInWindow() }) {
                        ReaderScreen(
                            book = book, bookTitle = book.title, chapters = chapters,
                            onlineBookKey = if (online) "fold-offline-fixture" else null,
                            onlineChapterKeys = if (online) chapters.map { "fixture-" + it.chapterOrder } else null,
                            onOnlinePosition = { _, page, total, done ->
                                reports += Position(page, total, done)
                            },
                            readerLoading = false, loadedChapterIndices = setOf(0), readerLoadError = transferError,
                            onRetryLoad = { transferError = null }, onBack = {},
                            onEnsureChapterLoaded = { _, i -> requestedChapter = i },
                            onReturnToLoaded = { transferError = null; 0 },
                            onUpdateProgress = { _, _, offset, _ -> offsets += offset },
                            prefs = prefs, ttsManager = tts, highlights = emptyList(), bookmarks = emptyList(),
                            onAddBookmark = { _, _, _, _, _ -> }, onDeleteBookmark = {},
                            onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                            searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {}
                        )
                    }
                }
            }
        }
        await { viewport.width > 0f && offsets.isNotEmpty() && leaves().isNotEmpty() }
    }

    private fun leaves() = compose.onAllNodes(hasText("春江第", substring = true), useUnmergedTree = true)
        .fetchSemanticsNodes().filter { it.boundsInRoot.width > 0 }.sortedBy { it.boundsInRoot.left }

    private fun leafText() = leaves().joinToString("") { node ->
        node.config[SemanticsProperties.Text].joinToString("") { it.text }
    }

    private fun await(check: () -> Boolean) {
        compose.waitUntil(12_000) { compose.waitForIdle(); check() }
    }

    private fun setPosture(value: FoldPosture) {
        compose.runOnIdle { fold = value }
        compose.waitForIdle()
    }

    @Config(qualifiers = "zh-rCN-w1280dp-h800dp-mdpi")
    @Test fun ordinaryLandscapeTabletTurnsSpreadFromBothPhysicalEdges() {
        open()
        await { leaves().size == 2 }
        val first = leafText()
        val left = leaves().first().boundsInRoot
        val right = leaves().last().boundsInRoot
        assertTrue(left.right < viewport.width / 2f && right.left > viewport.width / 2f)
        compose.onRoot().performTouchInput { click(Offset(width * .03f, height * .50f)) }
        assertEquals(first, leafText())
        compose.onRoot().performTouchInput { click(Offset(width * .97f, height * .50f)) }
        await { offsets.last() > 0 && leafText() != first }
        assertEquals(first.length, offsets.last())
        compose.onRoot().performTouchInput { click(Offset(width * .03f, height * .50f)) }
        await { leafText() == first }
    }

    @Config(qualifiers = "zh-rCN-w800dp-h1280dp-mdpi")
    @Test fun portraitTabletKeepsOneLeafButTurnsOutsideTheTextColumn() {
        open()
        await { leaves().size == 1 }
        val first = leafText()
        assertTrue(leaves().single().boundsInRoot.left > 40f)
        compose.onRoot().performTouchInput { click(Offset(width * .97f, height * .50f)) }
        await { offsets.last() > 0 && leafText() != first }
        assertEquals(first.length, offsets.last())
    }

    @Config(qualifiers = "zh-rCN-w1280dp-h800dp-mdpi")
    @Test fun tabletToolbarExposesSearchAndDictionaryAndSettingsOpenOnTheRight() {
        open()
        compose.onRoot().performTouchInput { click(Offset(width * .97f, height * .84f)) }
        compose.onNodeWithContentDescription("全文搜索").assertHasClickAction()
        compose.onNodeWithContentDescription("词典查词").assertHasClickAction()
        compose.onNodeWithContentDescription("排版设置").performClick()
        val settings = compose.onNode(androidx.compose.ui.test.hasTestTag("reading-settings-panel")).fetchSemanticsNode()
        assertTrue("Settings start inside the right half", settings.boundsInRoot.left > viewport.width * .5f)
        assertTrue("Settings leaves at least half the live page unobscured", settings.boundsInRoot.width <= 420f)
        compose.onNodeWithText("始终单页").performClick()
        compose.onNodeWithContentDescription("关闭阅读排版").performClick()
        await { leaves().size == 1 }
    }

    @Test fun onlineEndUsesTheRightLeafOnceAndLocalPositionKeepsTheLeftCharacter() {
        exerciseOnlineSpread(privateMode = false)
        assertEquals(listOf(Position(1, 4, false), Position(3, 4, true)), reports)
        assertEquals(1, reports.count { it.done })
        val last = reports.last()
        assertTrue(com.example.data.favorite.ComicReadingLogic.isFinished(last.leaf, last.count))
    }

    @Test fun partialFifthLeafIsNotSkippedOrReportedFinishedAfterFour() {
        fold = FoldPosture(FoldPose.Book, Rect(370f, 0f, 380f, 780f))
        val original = text.take(880)
        open(online = true, onlineText = original)
        await { leaves().size == 2 && reports.isNotEmpty() }
        val first = leafText()
        fun turn() = compose.onRoot().performTouchInput { click(Offset(width * .87f, height * .5f)) }
        turn()
        await { reports.size >= 2 && leafText() != first }
        val second = leafText()
        assertEquals(first.length, offsets.last())
        assertTrue(reports.none { it.done })
        turn()
        await { reports.last().done && leaves().size == 1 }
        assertEquals(original, first + second + leafText())
        assertEquals(first.length + second.length, offsets.last())
        assertEquals(listOf(Position(1, 5, false), Position(3, 5, false), Position(4, 5, true)), reports)
    }

    @Test fun privateOnlineSpreadNeverReportsEitherLeaf() {
        exerciseOnlineSpread(privateMode = true)
        assertTrue(reports.isEmpty())
    }

    @Test fun cancelledChapterTransferDoesNotFinishAgainButTurningBackAndRetryingCan() {
        fold = FoldPosture(FoldPose.Book, Rect(370f, 0f, 380f, 780f))
        open(online = true, withPendingNext = true)
        fun turn(x: Float) = compose.onRoot().performTouchInput { click(Offset(width * x, height * .5f)) }
        await { reports.size == 1 && leaves().size == 2 }
        turn(.87f)
        await { reports.last().done }
        val last = leafText()
        turn(.87f)
        await { requestedChapter == 1 }
        compose.runOnIdle { transferError = "offline fixture" }
        assertEquals(last, leafText())
        compose.onNodeWithText("返回阅读").performClick()
        await { requestedChapter == 0 && transferError == null && leafText() == last }
        assertEquals(listOf(Position(1, 4, false), Position(3, 4, true)), reports)
        turn(.12f)
        await { !reports.last().done }
        turn(.87f)
        await { reports.count { it.done } == 2 }
        compose.runOnIdle { transferError = "offline fixture" }
        compose.onNodeWithText("重试加载").performClick()
        await { reports.count { it.done } == 3 }
    }

    private fun exerciseOnlineSpread(privateMode: Boolean) {
        // Start already folded: a synthetic 4-leaf chapter with an injected off-centre fold.
        fold = FoldPosture(FoldPose.Book, Rect(370f, 0f, 380f, 780f))
        open(online = true, privateMode = privateMode)
        await { leaves().size == 2 }
        val first = leafText()
        assertTrue(reports.none { it.done })
        compose.onRoot().performTouchInput { click(Offset(width * .87f, height * .5f)) }
        await { offsets.last() > 0 && leafText() != first }
        compose.waitForIdle()
        assertEquals(first.length, offsets.last())
        assertEquals(fourLeafChapter, first + leafText())
    }

    @QueuedFrames
    @Test fun bookRendersConsecutiveLeavesTurnsBothAndKeepsTheCharacterWhenUnfolded() {
        assertTrue("Page reflow requires queued Compose frames", queuedFrames)
        open()
        val x = viewport.width * .44f
        val crease = Rect(viewport.left + x, viewport.top, viewport.left + x + 10f, viewport.bottom)
        setPosture(FoldPosture(FoldPose.Book, crease))
        await { leaves().size == 2 }
        val pair = leaves()
        assertTrue(pair.first().boundsInRoot.right < x)
        assertTrue(pair.last().boundsInRoot.left > x + 10f)
        val first = leafText()
        assertTrue("The leaves do not form a continuous prefix", text.startsWith(first))
        compose.onRoot().performTouchInput { click(Offset(width * .87f, height * .5f)) }
        await { offsets.last() > 0 && leafText() != first }
        val anchor = offsets.last()
        val second = leafText()
        assertEquals(first.length, anchor)
        assertTrue(text.startsWith(first + second))
        setPosture(FoldPosture(FoldPose.Expanded, crease.copy(right = crease.left)))
        await { leaves().size == 2 && leafText().contains(second.take(24)) }
        setPosture(FoldPosture.None)
        await { leaves().size == 1 && leafText().contains(second.take(24)) }
        assertEquals(anchor, offsets.last())
    }

    // The previous page remains visible while the upper pane repaginates. The controls
    // already expose click actions in that state, but cannot accept input until it finishes.
    private fun tabletopControlsReady() =
        compose.onNode(hasContentDescription("下一页") and isEnabled()).isDisplayed() &&
            compose.onNode(hasText("自动翻页") and isEnabled()).isDisplayed()

    private fun keyboard(bottom: Int) {
        compose.runOnIdle {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, bottom))
                .setVisible(WindowInsetsCompat.Type.ime(), bottom > 0)
                .build()
            ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        compose.waitForIdle()
    }

    @Test fun tabletopPlacesControlsBelowTheHingeAndHidesThemForTheKeyboard() {
        open()
        val y = viewport.height * .46f
        val crease = Rect(viewport.left, viewport.top + y, viewport.right, viewport.top + y + 12)
        setPosture(FoldPosture(FoldPose.Tabletop, crease))
        await {
            compose.onAllNodesWithText("自动翻页").fetchSemanticsNodes().size == 1 &&
                tabletopControlsReady() && leaves().isNotEmpty() && leaves().all { it.boundsInRoot.bottom <= y }
        }
        assertTrue(leaves().isNotEmpty())
        val start = compose.onNodeWithText("自动翻页").assertHasClickAction()
        assertTrue(start.fetchSemanticsNode().boundsInRoot.top > y + 12)
        compose.onNodeWithContentDescription("开始听书").assertHasClickAction()
        compose.onNodeWithText("听书设置").assertHasClickAction()
        val upper = leaves().first().boundsInRoot
        keyboard(450)
        compose.onNodeWithText("自动翻页").assertDoesNotExist()
        assertEquals(upper, leaves().first().boundsInRoot)
        keyboard(0)
        await { tabletopControlsReady() }
        compose.onNodeWithText("自动翻页").assertHasClickAction()
        compose.onNodeWithContentDescription("下一页").assertIsEnabled().performClick()
        await { offsets.last() > 0 }
        val afterManual = offsets.last()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("自动翻页").performClick()
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithText("停止自动翻页").assertHasClickAction()
        compose.mainClock.advanceTimeBy(12_800)
        compose.mainClock.autoAdvance = true
        await { offsets.last() > afterManual }
        compose.onNodeWithText("停止自动翻页").performClick()
        compose.waitForIdle()
        val afterAuto = offsets.last()
        setPosture(FoldPosture.None)
        compose.onNodeWithText("自动翻页").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(14_000)
        compose.waitForIdle()
        assertEquals(afterAuto, offsets.last())
    }
}
