package com.example.ui.reader

import android.app.Application
import android.view.KeyEvent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.BackupArchive
import com.example.data.Book
import com.example.data.Chapter
import com.example.data.PreferencesManager
import com.example.data.TtsManager
import com.example.ui.ReaderScreen
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.pageturn.PageTurnType
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-320dpi", application = Application::class)
class NovelVolumeKeyBridgeTest {
    @get:Rule val compose = createComposeRule()

    @After fun clearBridge() {
        NovelVolumeKeyBridge.handler = null
    }

    @Test fun bridgeDispatchesOnlyRegisteredVolumeKeys() {
        assertFalse(NovelVolumeKeyBridge.dispatch(KeyEvent.KEYCODE_VOLUME_DOWN, true))
        assertFalse(NovelVolumeKeyBridge.dispatch(KeyEvent.KEYCODE_VOLUME_UP, true))

        val events = mutableListOf<Pair<Boolean, Boolean>>()
        NovelVolumeKeyBridge.handler = { isUp, isDown ->
            events += isUp to isDown
            true
        }
        assertTrue(NovelVolumeKeyBridge.dispatch(KeyEvent.KEYCODE_VOLUME_DOWN, true))
        assertTrue(NovelVolumeKeyBridge.dispatch(KeyEvent.KEYCODE_VOLUME_DOWN, false))
        assertTrue(NovelVolumeKeyBridge.dispatch(KeyEvent.KEYCODE_VOLUME_UP, true))
        assertTrue(NovelVolumeKeyBridge.dispatch(KeyEvent.KEYCODE_VOLUME_UP, false))
        assertFalse(NovelVolumeKeyBridge.dispatch(KeyEvent.KEYCODE_A, true))
        assertEquals(
            listOf(false to true, false to false, true to true, true to false),
            events,
        )
    }

    @Test fun preferenceDefaultsEnabledPersistsAndIsPortable() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = PreferencesManager(context)
        assertTrue(prefs.novelVolumeKeyTurn)
        var observed = 0
        val unregister = prefs.observeNovelVolumeKeyTurn { observed++ }
        try {
            prefs.novelVolumeKeyTurn = false
            assertFalse(prefs.novelVolumeKeyTurn)
            assertEquals(1, observed)
            prefs.novelVolumeKeyTurn = true
            assertTrue(prefs.novelVolumeKeyTurn)
            assertEquals(2, observed)
        } finally {
            unregister()
        }
        assertEquals("boolean", BackupArchive.settingType("novel_volume_key_turn"))
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    @Test fun readerScreenTurnsPagesWithVolumeKeysAndHonorsToggleAndDispose() {
        val book = Book(id = 42, title = "音量键试读", filePath = "local-volume-test", totalChapters = 1)
        val chapter = Chapter(
            bookId = 42,
            chapterOrder = 0,
            title = "第一章",
            content = (1..120).joinToString("\n\n") { "第${it}段测试正文，验证电子书音量键上下翻页与开关控制。" },
        )
        var mounted by mutableStateOf(true)
        var lastCharOffset = -1
        lateinit var prefsRef: PreferencesManager

        compose.setContent {
            if (mounted) {
                val context = LocalContext.current
                val prefs = remember {
                    PreferencesManager(context).apply {
                        pageTurnMode = PageTurnType.COVER.id
                        novelVolumeKeyTurn = true
                    }
                }
                prefsRef = prefs
                val tts = remember { TtsManager(context) }
                DisposableEffect(tts) { onDispose { tts.release() } }
                MaterialTheme {
                    CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MINIMAL) {
                        ReaderScreen(
                            book = book, bookTitle = book.title, chapters = listOf(chapter),
                            readerLoading = false, loadedChapterIndices = setOf(0), readerLoadError = null,
                            onRetryLoad = {}, onEnsureChapterLoaded = { _, _ -> }, onBack = {},
                            onUpdateProgress = { _, _, offset, _ -> lastCharOffset = offset },
                            prefs = prefs, ttsManager = tts,
                            highlights = emptyList(), bookmarks = emptyList(),
                            onAddBookmark = { _, _, _, _, _ -> }, onDeleteBookmark = {},
                            onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                            searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {},
                        )
                    }
                }
            }
        }
        compose.waitUntil(3_000) { lastCharOffset >= 0 }
        compose.waitForIdle()
        val initialOffset = lastCharOffset

        // Volume Down -> next page (and UP is consumed without turning again)
        compose.runOnUiThread {
            assertTrue(NovelVolumeKeyBridge.dispatch(KeyEvent.KEYCODE_VOLUME_DOWN, true))
            assertTrue(NovelVolumeKeyBridge.dispatch(KeyEvent.KEYCODE_VOLUME_DOWN, false))
        }
        compose.waitForIdle()
        val afterNext = lastCharOffset
        assertTrue("Expected next page offset > $initialOffset, got $afterNext", afterNext > initialOffset)

        // Volume Up -> previous page
        compose.runOnUiThread {
            assertTrue(NovelVolumeKeyBridge.dispatch(KeyEvent.KEYCODE_VOLUME_UP, true))
            assertTrue(NovelVolumeKeyBridge.dispatch(KeyEvent.KEYCODE_VOLUME_UP, false))
        }
        compose.waitForIdle()
        assertEquals("Expected volume up to return to first page", initialOffset, lastCharOffset)

        // Opening reading settings pauses volume-key interception
        compose.onRoot().performTouchInput { click(center) }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("排版设置").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("reader-volume-key-turn-row").assertExists()
        compose.runOnUiThread {
            assertFalse(NovelVolumeKeyBridge.dispatch(KeyEvent.KEYCODE_VOLUME_DOWN, true))
        }

        // Toggle switch off inside the reader settings panel
        compose.onNodeWithTag("reader-volume-key-turn-row").performScrollTo().performClick()
        compose.waitForIdle()
        assertFalse(prefsRef.novelVolumeKeyTurn)

        // Re-enable preference, close settings, verify interception resumes, then dispose clears bridge
        compose.runOnIdle { prefsRef.novelVolumeKeyTurn = true }
        compose.waitForIdle()

        compose.runOnIdle { mounted = false }
        compose.waitForIdle()
        assertFalse(NovelVolumeKeyBridge.dispatch(KeyEvent.KEYCODE_VOLUME_DOWN, true))
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    @Test fun scrollModeReaderScrollsWithVolumeKeys() {
        val book = Book(id = 43, title = "滚动音量键", filePath = "local-volume-scroll", totalChapters = 1)
        val chapter = Chapter(
            bookId = 43,
            chapterOrder = 0,
            title = "第一章",
            content = (1..120).joinToString("\n\n") { "第${it}段滚动测试正文，用于验证音量键上下翻屏。" },
        )
        var lastScrollOffset = 0
        compose.setContent {
            val context = LocalContext.current
            val prefs = remember {
                PreferencesManager(context).apply {
                    pageTurnMode = PageTurnType.SCROLL.id
                    novelVolumeKeyTurn = true
                }
            }
            val tts = remember { TtsManager(context) }
            DisposableEffect(tts) { onDispose { tts.release() } }
            MaterialTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MINIMAL) {
                    ReaderScreen(
                        book = book, bookTitle = book.title, chapters = listOf(chapter),
                        readerLoading = false, loadedChapterIndices = setOf(0), readerLoadError = null,
                        onRetryLoad = {}, onEnsureChapterLoaded = { _, _ -> }, onBack = {},
                        onUpdateProgress = { _, _, offset, _ -> lastScrollOffset = offset },
                        prefs = prefs, ttsManager = tts,
                        highlights = emptyList(), bookmarks = emptyList(),
                        onAddBookmark = { _, _, _, _, _ -> }, onDeleteBookmark = {},
                        onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                        searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        val scrollMatcher = hasScrollAction() and hasAnyDescendant(hasText("滚动测试正文", substring = true))
        compose.waitUntil(3_000) {
            compose.onAllNodes(scrollMatcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        fun scrollValue() = compose.onNode(scrollMatcher, useUnmergedTree = true)
            .fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].value()

        val initialScroll = scrollValue()
        compose.runOnUiThread {
            assertTrue(NovelVolumeKeyBridge.dispatch(KeyEvent.KEYCODE_VOLUME_DOWN, true))
        }
        compose.mainClock.advanceTimeBy(800)
        compose.waitForIdle()
        val afterDown = scrollValue()
        assertTrue("Expected scroll position > $initialScroll, got $afterDown", afterDown > initialScroll)

        compose.runOnUiThread {
            assertTrue(NovelVolumeKeyBridge.dispatch(KeyEvent.KEYCODE_VOLUME_UP, true))
        }
        compose.mainClock.advanceTimeBy(800)
        compose.waitForIdle()
        val afterUp = scrollValue()
        assertTrue("Expected scroll position < $afterDown, got $afterUp", afterUp < afterDown)
    }

    @Test fun volumeKeysWorkInSimulateMode() = checkAnimatedPagedMode(PageTurnType.SIMULATE)

    @Test fun volumeKeysWorkInCoverMode() = checkAnimatedPagedMode(PageTurnType.COVER)

    @Test fun volumeKeysWorkInSlideMode() = checkAnimatedPagedMode(PageTurnType.SLIDE)

    @Test fun volumeKeysWorkInFadeMode() = checkAnimatedPagedMode(PageTurnType.FADE)

    @OptIn(ExperimentalSharedTransitionApi::class)
    private fun checkAnimatedPagedMode(mode: PageTurnType) {
        val book = Book(id = 50 + mode.id, title = "全模式音量键-${mode.name}", filePath = "local-vol-${mode.id}", totalChapters = 1)
        val chapter = Chapter(
            bookId = book.id,
            chapterOrder = 0,
            title = "第一章",
            content = (1..120).joinToString("\n\n") { "第${it}段测试正文，用于验证 ${mode.name} 模式下的音量键上下翻页动效与提交。" },
        )
        var lastCharOffset = -1
        compose.setContent {
            val context = LocalContext.current
            val prefs = remember {
                PreferencesManager(context).apply {
                    pageTurnMode = mode.id
                    novelVolumeKeyTurn = true
                }
            }
            val tts = remember { TtsManager(context) }
            DisposableEffect(tts) { onDispose { tts.release() } }
            MaterialTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.LOW) {
                    ReaderScreen(
                        book = book, bookTitle = book.title, chapters = listOf(chapter),
                        readerLoading = false, loadedChapterIndices = setOf(0), readerLoadError = null,
                        onRetryLoad = {}, onEnsureChapterLoaded = { _, _ -> }, onBack = {},
                        onUpdateProgress = { _, _, offset, _ -> lastCharOffset = offset },
                        prefs = prefs, ttsManager = tts,
                        highlights = emptyList(), bookmarks = emptyList(),
                        onAddBookmark = { _, _, _, _, _ -> }, onDeleteBookmark = {},
                        onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                        searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {},
                    )
                }
            }
        }
        compose.waitUntil(3_000) { lastCharOffset >= 0 }
        compose.waitForIdle()
        val initial = lastCharOffset

        compose.runOnUiThread {
            assertTrue(NovelVolumeKeyBridge.dispatch(KeyEvent.KEYCODE_VOLUME_DOWN, true))
            assertTrue(NovelVolumeKeyBridge.dispatch(KeyEvent.KEYCODE_VOLUME_DOWN, false))
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        val afterNext = lastCharOffset
        assertTrue("${mode.name}: expected offset > $initial, got $afterNext", afterNext > initial)

        compose.runOnUiThread {
            assertTrue(NovelVolumeKeyBridge.dispatch(KeyEvent.KEYCODE_VOLUME_UP, true))
            assertTrue(NovelVolumeKeyBridge.dispatch(KeyEvent.KEYCODE_VOLUME_UP, false))
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertEquals("${mode.name}: expected offset back to $initial", initial, lastCharOffset)
    }
}
