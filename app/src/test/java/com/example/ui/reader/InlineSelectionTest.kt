package com.example.ui.reader

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
class InlineSelectionTest {
    @get:Rule val compose = createComposeRule()
    private val passage = "看山 water 雾散天青，沿水而行。\n雨落松间，庭前几树新绿。"
    private val source = 927
    private var selected: ReaderTextSelection? by mutableStateOf(null)
    private var mark: Saved? = null
    private var lookup: String? = null
    private val lensPoints = mutableListOf<Offset>()
    private var lensClosed = 0
    // Robolectric has no Surface for Magnifier's asynchronous PixelCopy. Exercise the
    // actual pointer / range / window lifecycle with a recording adapter, not a fake drag.
    private val testLoupe: (android.view.View) -> SelectionLoupe = {
        object : SelectionLoupe {
            override fun show(point: Offset) { lensPoints += point }
            override fun dismiss() { lensClosed++ }
        }
    }
    private lateinit var context: Context
    private lateinit var root: android.view.View
    private data class Saved(val start: Int, val end: Int, val text: String, val note: String, val underline: Boolean)

    private var resizedWidth by mutableIntStateOf(0)
    private fun content(fontScale: Float = 1f, animate: Boolean = false) {
        compose.setContent {
            context = LocalContext.current
            root = LocalView.current.rootView
            val hold = remember { ReaderHold(true, 450) }
            var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
            MaterialTheme {
                val density = androidx.compose.ui.platform.LocalDensity.current
                CompositionLocalProvider(LocalReaderHold provides hold,
                    androidx.compose.ui.platform.LocalDensity provides
                        androidx.compose.ui.unit.Density(density.density, fontScale),
                    LocalSelectionLoupeFactory provides testLoupe,
                    LocalRenderQuality provides (if (animate) RenderQuality.HIGH else RenderQuality.MINIMAL),
                    LocalReduceMotion provides !animate) {
                    Box(Modifier.fillMaxSize()) {
                        selected?.let { current ->
                            ReaderSelectionSheet(current, "舟行", "渡口",
                                onDismiss = { selected = null },
                                onDictionary = { lookup = it },
                                onMark = { start, end, text, note, underline ->
                                    mark = Saved(start, end, text, note, underline)
                                })
                        }
                        Box(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 164.dp)) {
                            BasicText(passage, style = TextStyle(fontSize = 18.sp, lineHeight = 28.sp),
                                onTextLayout = { layout = it },
                                modifier = (if (resizedWidth > 0) Modifier.width(resizedWidth.dp) else Modifier.fillMaxWidth())
                                .testTag("body")
                                    .readerTextLongPress(passage, source, { layout }) { selected = it })
                        }
                    }
                }
            }
        }
    }

    private fun hold(node: SemanticsNodeInteraction = compose.onNodeWithTag("body")) {
        val result = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(result) }
        val layout = result.first()
        val at = layout.layoutInput.text.text.indexOf("water") + 2
        assertTrue(at >= 2)
        val point = layout.getBoundingBox(at).center
        node.performTouchInput { down(point); advanceEventTime(850); up() }
        compose.waitForIdle()
    }

    private fun dismiss() {
        compose.onRoot().performTouchInput { click(Offset(42f, 1120f)) }
        compose.waitForIdle()
    }

    private fun await(check: () -> Boolean) {
        compose.waitUntil(12_000) { compose.waitForIdle(); check() }
    }

    @Test fun originalRangeAndBothDirectMarksUseChapterOffsets() {
        content()
        hold()
        for (label in listOf("高亮", "下划线", "批注", "查词", "复制", "摘录卡")) {
            compose.onNodeWithText(label).assertIsDisplayed()
        }
        compose.onNodeWithText("正文选段").assertDoesNotExist()
        compose.onNodeWithText("保存摘录图片").assertDoesNotExist()
        assertEquals("water", selected!!.let { it.passage.substring(it.start, it.end) })
        val start = source + passage.indexOf("water")
        compose.onNodeWithText("高亮").performClick()
        assertEquals(Saved(start, start + 5, "water", "", false), mark)
        hold()
        val anchor = selected!!.anchor!!
        compose.onNodeWithText("下划线").performClick()
        assertNull(anchor.placement.trace)
        assertEquals(Saved(start, start + 5, "water", "", true), mark)
        assertNull(selected)
    }

    @Test fun underlineConfirmsBeforeItsSingleInkTraceAndDisposesTheClock() {
        content(animate = true)
        hold()
        val anchor = selected!!.anchor!!
        val start = source + anchor.start
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithText("下划线").performClick()
            compose.mainClock.advanceTimeBy(74)
            assertEquals(Saved(start, source + anchor.end, "water", "", true), mark)
            val stroke = checkNotNull(anchor.placement.trace)
            assertEquals(anchor.start, stroke.range.min)
            assertEquals(anchor.end, stroke.range.max)
            assertTrue(readerInkLines(anchor.layout, stroke).isNotEmpty())
            compose.mainClock.advanceTimeBy(440)
            assertNull(anchor.placement.trace)
            assertNull(selected)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun dropletDragAndAccessibleHandleMovesChangeTheActualSavedRange() {
        content()
        hold()
        val first = compose.onNodeWithContentDescription("选段起点")
        val last = compose.onNodeWithContentDescription("选段终点")
        val anchor = selected!!.anchor!!
        val before = anchor.end
        last.performTouchInput { swipe(center, center + Offset(133f, 0f), durationMillis = 480) }
        compose.waitForIdle()
        assertTrue("Dragged $before to " + anchor.end, anchor.end > before)
        assertTrue(lensPoints.size > 1)
        assertTrue(lensPoints.last().x > lensPoints.first().x)
        assertEquals(1, lensClosed)
        val original = anchor.start
        val actions = first.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { assertTrue(actions.first().action()) }
        compose.waitForIdle()
        assertTrue(anchor.start < original)
        compose.onNodeWithText("高亮").performClick()
        assertEquals(Saved(source + anchor.start, source + anchor.end, passage.substring(anchor.start, anchor.end), "", false), mark)
    }

    @Test fun reflowUsesTheCurrentGlyphBoxesWithoutLosingTheNoteDraft() {
        resizedWidth = 280
        content(fontScale = 1.5f)
        hold()
        val anchor = requireNotNull(selected?.anchor)
        val old = anchor.endpoint(true)
        compose.runOnIdle { resizedWidth = 84 }
        compose.waitForIdle()
        val actual = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("body").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(actual) }
        val layout = actual.first()
        val expected = layout.getLineBottom(layout.getLineForOffset(anchor.start))
        assertTrue("fixture must cause a line break", expected > old.y)
        assertEquals(expected, anchor.endpoint(true).y, .01f)
        assertEquals(layout.getHorizontalPosition(anchor.start, true), anchor.endpoint(true).x, .01f)
        assertSame(anchor, selected?.anchor)
        assertNull(mark)
        compose.onNodeWithText("批注").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("新排版")
        compose.runOnIdle { resizedWidth = 280 }
        compose.waitForIdle()
        compose.onNode(hasSetTextAction() and hasText("新排版")).assertExists()
        assertNull(mark)
        compose.onNodeWithText("保存").performClick()
        await { mark != null }
        assertEquals("water", mark?.text)
        assertEquals("新排版", mark?.note)
    }

    @Test fun lookupCopyAndOutsideCancelRemainSeparateOperations() {
        content()
        hold()
        dismiss()
        assertNull(selected)
        assertNull(mark)
        hold()
        compose.onNodeWithText("查词").performClick()
        assertEquals("water", lookup)
        assertNull(selected)
        hold()
        compose.onNodeWithText("复制").performClick()
        assertEquals("water", context.getSystemService(ClipboardManager::class.java)!!
            .primaryClip!!.getItemAt(0).text.toString())
        assertNull(selected)
    }

    @Test fun noteSavesOnlyAfterConfirmationAndCardOpensAPreviewNotTheChooser() {
        content()
        hold()
        compose.onNodeWithText("批注").performClick()
        compose.onNodeWithText("分享摘录图片").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextInput("江水")
        assertNull(mark)
        compose.onNodeWithText("保存").performClick()
        await { mark != null }
        assertEquals("江水", mark!!.note)
        assertEquals("water", mark!!.text)
        hold()
        compose.onNodeWithText("摘录卡").performClick()
        await { compose.onAllNodesWithContentDescription("摘录预览").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("分享摘录图片").assertExists()
        compose.onNodeWithText("保存摘录图片").assertExists()
        compose.onNodeWithContentDescription("关闭").performClick()
        await { selected == null }
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    private fun reader(
        scroll: Boolean, rightHand: Boolean? = null,
        noteOnNeighbour: Boolean = false, evictNeighbour: Boolean = false,
        lookupOnNeighbour: Boolean = false,
    ) {
        var neighbourLoaded by mutableStateOf(true)
        val active = if (rightHand == null) 0 else 1
        val sourceChapter = if (rightHand == null) 0 else 2
        val requests = mutableListOf<Int>()
        val positions = mutableListOf<Int>()
        val book = Book(id = 28, title = "读书", filePath = "sample",
            currentChapterIndex = active, totalChapters = sourceChapter + 1)
        val chapter = Chapter(bookId = 28, chapterOrder = sourceChapter, title = "渡口",
            content = passage + "\n" + "从江面上往远处看，天光正一点点亮起来。\n".repeat(85))
        val allChapters = if (rightHand == null) listOf(chapter) else listOf(
            Chapter(bookId = 28, chapterOrder = 0, title = "上篇", content = "再向江畔。"),
            Chapter(bookId = 28, chapterOrder = 1, title = "河岸", content = "暮色将尽。"),
            chapter,
        )
        compose.setContent {
            context = LocalContext.current
            root = LocalView.current.rootView
            val prefs = remember { PreferencesManager(context).apply {
                pageTurnMode = if (scroll) PageTurnType.SCROLL.id else PageTurnType.COVER.id
                readerSelectionEnabled = true; readerSelectionHoldMs = 450
                firstLineIndent = true; readerTheme = 1
                if (rightHand != null) NovelTouchZoneStore(context).save(
                    "novel_page_$pageTurnMode", oneHandZones(rightHand))
            } }
            val tts = remember { TtsManager(context) }
            DisposableEffect(tts) { onDispose { tts.release() } }
            MaterialTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MINIMAL,
                    LocalReduceMotion provides true) {
                    ReaderScreen(
                        book = book, bookTitle = book.title, chapters = allChapters,
                        readerLoading = false, loadedChapterIndices = if (neighbourLoaded)
                        allChapters.indices.toSet() else setOf(0, 1), readerLoadError = null,
                        onRetryLoad = {}, onEnsureChapterLoaded = { _, i -> requests += i }, onBack = {},
                        onUpdateProgress = { _, i, _, _ -> positions += i }, prefs = prefs, ttsManager = tts,
                        highlights = emptyList(), bookmarks = emptyList(),
                        onAddBookmark = { _, _, _, _, _ -> }, onDeleteBookmark = {},
                        onAddRangeHighlight = { _, index, start, end, text, note, underline ->
                            assertEquals(sourceChapter, index)
                            mark = Saved(start, end, text, note, underline)
                        },
                        onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                        searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {},
                    )
                }
            }
        }
        await { compose.onAllNodesWithText("water", substring = true).fetchSemanticsNodes().isNotEmpty() }
        val node = compose.onAllNodesWithText("water", substring = true).onFirst()
        hold(node)
        compose.onNodeWithContentDescription("选段起点").assertIsDisplayed()
        compose.onNodeWithContentDescription("选段终点").assertIsDisplayed()
        compose.onNodeWithText("正文选段").assertDoesNotExist()
        compose.onNodeWithContentDescription("更多").assertDoesNotExist()
        if (rightHand == null) System.getProperty("ciallo.reader.probes")?.let { path ->
            val image = compose.runOnIdle {
                android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
                    .also { root.draw(android.graphics.Canvas(it)) }
            }
            java.io.File(path, if (scroll) "inline-scroll.png" else "inline-page.png").outputStream().use {
                image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        val rawStart = passage.indexOf("water")
        if (evictNeighbour) {
            if (lookupOnNeighbour) {
                compose.onNodeWithText("查词").performClick()
                await { compose.onAllNodesWithText("词典查词").fetchSemanticsNodes().isNotEmpty() }
            }
            compose.runOnIdle { neighbourLoaded = false }
            await { compose.onAllNodesWithContentDescription("选段起点").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithText("下划线").assertDoesNotExist()
            compose.onNodeWithText("词典查词").assertDoesNotExist()
            compose.runOnIdle { neighbourLoaded = true }
            await { compose.onAllNodesWithText("water", substring = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("选段起点").assertDoesNotExist()
            compose.onNodeWithText("下划线").assertDoesNotExist()
            compose.onNodeWithText("词典查词").assertDoesNotExist()
            assertNull(mark)
        } else if (noteOnNeighbour) {
            compose.onNodeWithText("批注").performClick()
            compose.onNodeWithText("保存").performClick()
            await { mark != null }
            assertEquals(Saved(rawStart, rawStart + 5, "water", "", false), mark)
        } else {
            compose.onNodeWithText("下划线").performClick()
            assertEquals(Saved(rawStart, rawStart + 5, "water", "", true), mark)
        }
        assertEquals(listOf(active), requests)
        assertTrue(positions.isNotEmpty() && positions.all { it == active })
    }

    @Test fun lookupTracksTheSelectedNeighbourRatherThanTheViewportOwner() =
        reader(scroll = true, rightHand = true, evictNeighbour = true, lookupOnNeighbour = true)
    @Test fun evictedNeighbourDoesNotReopenASelectionWhenItReturns() =
        reader(scroll = true, rightHand = false, evictNeighbour = true)
    @Test fun leftHandPresetCanMarkTheVisibleFollowingChapterWithoutNavigating() =
        reader(scroll = true, rightHand = false)
    @Test fun rightHandPresetNoteUsesOriginatingChapterAfterEditorCloses() =
        reader(scroll = true, rightHand = true, noteOnNeighbour = true)

    @Test fun pageReaderPreservesIndentCoordinatesAndDoesNotOpenTheScrubber() = reader(false)
    @Test fun lazyReaderPreservesIndentCoordinatesAndDoesNotOpenTheToolbar() = reader(true)
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-320dpi", application = Application::class)
class ReaderSelectionLifecycleTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var id by mutableIntStateOf(402)
    private var available by mutableStateOf(true)
    private var onlineKey by mutableStateOf<String?>(null)
    private val passage = "晨光 water 👩🏾‍💻出发。\n风声 e\u0301 𠮷雨落。\n松林 lamp 晚灯。"
    private val saved = mutableListOf<String>()

    private fun waitFor(condition: () -> Boolean) {
        compose.waitUntil(10_000) { compose.waitForIdle(); condition() }
    }

    private fun has(text: String): Boolean = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @OptIn(ExperimentalSharedTransitionApi::class)
    private fun open(multi: Boolean = false) {
        compose.setContent {
            val ctx = LocalContext.current
            val prefs = remember { PreferencesManager(ctx).apply {
                pageTurnMode = PageTurnType.SCROLL.id
                readerSelectionEnabled = true
                readerSelectionHoldMs = 450
                firstLineIndent = true
                readerTheme = 1
            } }
            val tts = remember { TtsManager(ctx) }
            DisposableEffect(tts) { onDispose { tts.release() } }
            val bookId = if (onlineKey != null) 0 else id
            val book = Book(id = bookId, title = if (id == 402) "旧书" else "新书",
                filePath = "fixture:$id", totalChapters = 1)
            val chapter = Chapter(bookId = bookId, title = if (id == 402) "晨雨" else "晚霞", chapterOrder = 0,
                content = if (!available) "" else if (id == 402) passage else "晚霞 river 渡口。")
            MaterialTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MINIMAL,
                    LocalReduceMotion provides true, LocalSelectionLoupeFactory provides { null }) {
                    ReaderScreen(book = book, bookTitle = book.title, chapters = listOf(chapter), prefs = prefs,
                        ttsManager = tts, readerLoading = !available, onlineBookKey = onlineKey,
                        onlineChapterKeys = onlineKey?.let { listOf("chapter-1") },
                        loadedChapterIndices = if (available) setOf(0) else emptySet(), readerLoadError = null,
                        onRetryLoad = {}, onEnsureChapterLoaded = { _, _ -> }, onBack = {},
                        onUpdateProgress = { _, _, _, _ -> }, highlights = emptyList(), bookmarks = emptyList(),
                        onAddBookmark = { _, _, _, _, _ -> }, onDeleteBookmark = {},
                        onAddRangeHighlight = { bookId, index, start, end, text, note, _ ->
                            saved += "$bookId/$index/$start/$end/$text/$note"
                        },
                        onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                        searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {})
                }
            }
        }
        waitFor { compose.onAllNodesWithText("water", substring = true).fetchSemanticsNodes().isNotEmpty() }
        val node = compose.onAllNodesWithText("water", substring = true).onFirst()
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.first()
        val text = layout.layoutInput.text.text
        val point = layout.getBoundingBox(text.indexOf("water") + 2).center
        node.performTouchInput {
            down(point)
            advanceEventTime(850)
            if (multi) {
                val bound = layout.getBoundingBox(text.indexOf("lamp") + 3)
                moveTo(Offset(bound.right - .1f, bound.center.y))
            }
            up()
        }
        compose.waitForIdle()
        compose.onNodeWithText("批注").assertExists()
    }

    private fun background(change: () -> Unit = {}) {
        val scenario = compose.activityRule.scenario
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.onActivity { change() }
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
    }

    @Test fun noteCanResumeWithoutAnImplicitSave() {
        open()
        compose.onNodeWithText("批注").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("松影")
        background()
        assertTrue(saved.toString(), saved.isEmpty())
        compose.onNodeWithText("保存").performClick()
        waitFor { saved.isNotEmpty() }
        assertEquals(listOf("402/0/3/8/water/松影"), saved)
    }

    @Test fun draftNeverMovesToAnotherBook() {
        open()
        compose.onNodeWithText("批注").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("松影")
        background { id = 403 }
        compose.onNodeWithText("保存").assertDoesNotExist()
        assertTrue(saved.toString(), saved.isEmpty())
    }

    @Test fun cardDoesNotResurfaceWhenSourceIsEvicted() {
        open()
        compose.onNodeWithText("摘录卡").performClick()
        waitFor { compose.onAllNodesWithContentDescription("摘录预览").fetchSemanticsNodes().isNotEmpty() }
        background { available = false }
        compose.onNodeWithText("分享摘录图片").assertDoesNotExist()
        compose.runOnIdle { available = true }
        compose.waitForIdle()
        compose.onNodeWithText("保存摘录图片").assertDoesNotExist()
        assertTrue(saved.toString(), saved.isEmpty())
    }

    @Test fun lookupDoesNotRetainOldTextAcrossBooks() {
        open()
        compose.onNodeWithText("查词").performClick()
        waitFor { has("词典查词") }
        background { id = 403 }
        assertTrue(saved.toString(), saved.isEmpty())
        compose.onNode(hasSetTextAction() and hasText("water")).assertDoesNotExist()
        compose.onNodeWithText("词典查词").assertDoesNotExist()
    }

    @Test fun lookupUsesOnlineIdentityWhenBookIdAndChapterIdAreSharedSentinels() {
        onlineKey = "online:fixture:A"
        open()
        compose.onNodeWithText("查词").performClick()
        waitFor { has("词典查词") }
        background { onlineKey = "online:fixture:B" }
        compose.onNodeWithText("词典查词").assertDoesNotExist()
        assertTrue(saved.isEmpty())
    }

    @Test fun lookupSurvivesSameBookResumeButNotExplicitCancel() {
        open()
        compose.onNodeWithText("查词").performClick()
        waitFor { has("词典查词") }
        compose.onNode(hasSetTextAction()).performTextReplacement("river")
        background()
        compose.onNode(hasSetTextAction() and hasText("river")).assertExists()
        compose.onNodeWithContentDescription("关闭").performClick()
        waitFor { !has("词典查词") }
        background()
        compose.onNodeWithText("词典查词").assertDoesNotExist()
        assertTrue(saved.isEmpty())
    }

    @Test fun noteLengthCapCannotLeaveAnUnpairedSurrogate() {
        open()
        compose.onNodeWithText("批注").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("a".repeat(1199) + "𠮷末")
        compose.onNodeWithText("保存").performClick()
        waitFor { saved.isNotEmpty() }
        val note = saved.single().substringAfterLast('/')
        assertEquals("a".repeat(1199), note)
    }

    @Test fun dictionaryLengthCapCannotLeaveAnUnpairedSurrogate() {
        open()
        compose.onNodeWithText("查词").performClick()
        waitFor { has("词典查词") }
        val field = compose.onNode(hasSetTextAction())
        field.performTextReplacement("a".repeat(119) + "𠮷末")
        compose.waitForIdle()
        val query = field.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text
        assertEquals("a".repeat(119), query)
    }

    @Test fun threeParagraphGestureReturnsWholeSurrogatesAndRawOffsets() {
        open(multi = true)
        compose.onNodeWithText("下划线").performClick()
        waitFor { saved.isNotEmpty() }
        val end = passage.indexOf("lamp") + 4
        val raw = passage.substring(3, end)
        assertEquals(listOf("402/0/3/$end/$raw/"), saved)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-320dpi", application = Application::class)
class ReaderFallbackIdentityTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var id by mutableIntStateOf(402)
    private val passage = "晨光 water 👩🏾‍💻出发。\n风声 e\u0301 𠮷雨落。\n松林 lamp 晚灯。"

    private fun waitFor(condition: () -> Boolean) {
        compose.waitUntil(10_000) { compose.waitForIdle(); condition() }
    }

    private fun has(text: String): Boolean = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @OptIn(ExperimentalSharedTransitionApi::class)
    private fun open() {
        compose.setContent {
            val ctx = LocalContext.current
            val prefs = remember { PreferencesManager(ctx).apply {
                readerSelectionEnabled = true
                readerSelectionHoldMs = 450
            } }
            val tts = remember { TtsManager(ctx) }
            DisposableEffect(tts) { onDispose { tts.release() } }
            val name = if (id == 402) "旧书" else "新书"
            val ch = com.example.source.ComicChapter(id = "1", title = if (id == 402) "晨雨" else "远渡")
            val page = com.example.library.OnlineNovelPage(ch,
                if (id == 402) passage else "渡口 river 晚霞。", 0)
            MaterialTheme {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.MINIMAL,
                    LocalReduceMotion provides true, LocalSelectionLoupeFactory provides { null }) {
                    com.example.ui.NovelReaderScreen(bookTitle = name, listeningBookKey = "online:fake:$id",
                        ttsManager = tts, prefs = prefs, state = com.example.library.OnlineNovelChapterState(page),
                        hasNextChapter = false, hasPrevChapter = false, onBack = {}, onRetry = {},
                        onLoadPrev = {}, onLoadNext = {})
                }
            }
        }
        waitFor { compose.onAllNodesWithText("water", substring = true, useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty() }
        val node = compose.onAllNodesWithText("water", substring = true, useUnmergedTree = true).onFirst()
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.first()
        val text = layout.layoutInput.text.text
        val point = layout.getBoundingBox(text.indexOf("water") + 2).center
        node.performTouchInput {
            down(point)
            advanceEventTime(1700)
            up()
        }
        compose.waitForIdle()
        compose.onNodeWithText("批注").assertExists()
    }

    private fun background(change: () -> Unit = {}) {
        val scenario = compose.activityRule.scenario
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.onActivity { change() }
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
    }


    private fun marks(book: Int) = OnlineNovelMarks(
        compose.activity.applicationContext, "online:fake:$book", "1").load()

    @Test fun sameBookMaySaveAfterResumeAndOnlyAfterConfirmation() {
        open()
        compose.onNodeWithText("批注").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("不换书")
        background()
        assertTrue(marks(402).isEmpty())
        compose.onNodeWithText("保存").performClick()
        waitFor { marks(402).isNotEmpty() }
        val saved = marks(402).single()
        assertEquals(3, saved.mark.start)
        assertEquals(8, saved.mark.end)
        assertEquals("water", saved.text)
        assertEquals("不换书", saved.note)
        assertTrue(marks(403).isEmpty())
    }

    @Test fun sameChapterIdInAnotherWorkDoesNotRetainTheLookup() {
        open()
        compose.onNodeWithText("查词").performClick()
        waitFor { has("词典查词") }
        background { id = 403 }
        compose.onNodeWithText("词典查词").assertDoesNotExist()
        assertTrue(marks(403).isEmpty())
    }

    @Test fun fallbackSameChapterLabelInAnotherBookDoesNotKeepTheEditor() {
        open()
        compose.onNodeWithText("批注").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("旧草稿")
        background { id = 403 }
        compose.onNodeWithText("保存").assertDoesNotExist()
        compose.onNode(hasSetTextAction() and hasText("旧草稿")).assertDoesNotExist()
        assertTrue(marks(402).isEmpty())
        assertTrue(marks(403).isEmpty())
    }
}
