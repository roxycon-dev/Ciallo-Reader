@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.example.ui.reader

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.graphics.HardwareRendererCompat
import com.example.data.*
import com.example.data.favorite.FavoriteRepository
import com.example.data.favorite.novelBookmarks
import com.example.i18n.tr
import com.example.library.OnlineNovelChapterState
import com.example.library.OnlineNovelPage
import com.example.source.ComicChapter
import com.example.source.SearchBook
import com.example.ui.OnlineBookReader
import com.example.ui.ReaderScreen
import com.example.ui.comic.ComicReaderTestActivity
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.pageturn.PageTurnType
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File

/** Isolated debug emulator only. Synthetic text, isolated settings and an in-memory database. */
@RunWith(AndroidJUnit4::class)
class ReaderHotfixDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComicReaderTestActivity>()
    private val raw = "桥边水面， water 静静地流向河岸上的那扇旧门，人群陆续散去。\r\n" +
        "隔岸停着小船， lamp 已经亮了。\r\n" +
        (1..110).joinToString("\r\n") { "第" + it + "阵风穿过山谷，远处传来摇桨的声音。" }
    private val drawing = HardwareRendererCompat.isDrawingEnabled()
    private val context get() = compose.activity.applicationContext
    private var marks by mutableStateOf(emptyList<Highlight>())
    private var bookmarks by mutableStateOf(emptyList<Bookmark>())
    private var serial = 1

    @Before fun enable() { HardwareRendererCompat.setDrawingEnabled(true) }
    @After fun restore() { HardwareRendererCompat.setDrawingEnabled(drawing) }

    private fun capture(name: String, node: SemanticsNodeInteraction = compose.onRoot()) {
        compose.waitForIdle()
        val image = if (name == "records" || name == "typesetting") {
            // Include the underlying page and system insets, not a transparent dialog-only crop.
            val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            instrumentation.waitForIdleSync()
            // Allow a transient bookmark toast to finish before photographing the sheet.
            android.os.SystemClock.sleep(if (name == "typesetting") 1_850 else 350)
            instrumentation.uiAutomation.takeScreenshot()
        } else node.captureToImage().asAndroidBitmap()
        try {
            val directory = File(context.cacheDir, "reader-1781").apply { mkdirs() }
            File(directory, name + ".png").outputStream().use {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { image.recycle() }
    }
    private fun options(mode: PageTurnType) = PreferencesManager(object : ContextWrapper(context) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
            super.getSharedPreferences("reader_1781_synthetic", Context.MODE_PRIVATE)
    }).apply {
        readerTheme = 1; fontFamilyIndex = 1; pageTurnMode = mode.id
        showOverlayHeaderFooter = true; fontSize = 18f; lineHeightMultiplier = 1.65f
        readerSelectionEnabled = true; readerSelectionHoldMs = 450
        paragraphSpacingDp = 0f; firstLineIndent = true; incognitoBrowsingEnabled = true
    }
    private fun mounted() {
        compose.waitUntil(25_000) { hasOpening() }
        compose.waitForIdle()
    }
    private fun hasOpening() = compose.onAllNodesWithText("water", substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun action(label: String) = compose.onNodeWithContentDescription(tr(label))
    private fun topBookmark() = action("书签")
    private fun hud() {
        compose.onRoot().performTouchInput { click(center) }
        action("排版设置").assertIsDisplayed()
    }
    private fun back() {
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }
    // Start inside the page, below the status bar, camera cutout and running folio.
    private fun pull() {
        compose.onRoot().performTouchInput {
            val start = Offset(width - 26.dp.toPx(), 108.dp.toPx())
            swipe(start, start + Offset(-3.dp.toPx(), 115.dp.toPx()), durationMillis = 460)
        }
        compose.waitForIdle()
    }

    private fun open(mode: PageTurnType) {
        val book = Book(id = 1781, title = "河岸拾光", filePath = "memory", totalChapters = 1)
        val chapter = Chapter(bookId = book.id, chapterOrder = 0, title = "渡口", content = raw)
        val prefs = options(mode)
        val app = context
        compose.setContent {
            val tts = remember { TtsManager(app) }
            DisposableEffect(tts) { onDispose { tts.release() } }
            MyApplicationTheme(darkTheme = false) {
                CompositionLocalProvider(LocalRenderQuality provides RenderQuality.HIGH, LocalReduceMotion provides false) {
                    ReaderScreen(
                        book = book, bookTitle = book.title, chapters = listOf(chapter), prefs = prefs, ttsManager = tts,
                        readerLoading = false, loadedChapterIndices = setOf(0), readerLoadError = null,
                        onRetryLoad = {}, onEnsureChapterLoaded = { _, _ -> }, onBack = {},
                        onUpdateProgress = { _, _, _, _ -> }, highlights = marks, bookmarks = bookmarks,
                        onAddPageBookmark = { bookmarks = bookmarks + it.copy(id = serial++) },
                        onDeleteBookmark = { id -> bookmarks = bookmarks.filterNot { it.id == id } },
                        onAddRangeHighlight = { id, chapterIndex, from, to, text, note, line ->
                            marks = marks + Highlight(serial++, id, chapterIndex, text, note,
                                startOffset = from, endOffset = to, markStyle = if (line) "underline" else "highlight")
                        },
                        onAddHighlight = { _, _, _, _, _ -> }, onDeleteHighlight = {},
                        searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {},
                    )
                }
            }
        }
        mounted()
    }

    private fun glyph(word: String, index: Int): Rect {
        val node = compose.onAllNodesWithText(word, substring = true).onFirst()
        val rows = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(rows) }
        var origin = node.fetchSemanticsNode().boundsInRoot.topLeft
        for (layout in rows) {
            val at = layout.layoutInput.text.text.indexOf(word)
            if (at >= 0) return layout.getBoundingBox(at + index).translate(origin)
            origin += Offset(0f, layout.size.height.toFloat())
        }
        error("Missing " + word)
    }
    private fun select(target: String, label: String, line: Boolean) {
        val first = glyph("water", 0)
        val point = glyph("water", 2).center
        val last = glyph(target, target.lastIndex)
        assertTrue(last.top > first.top)
        val root = compose.onRoot()
        root.performTouchInput { down(point) }
        try {
            compose.mainClock.advanceTimeBy(1_100)
            compose.waitForIdle()
            root.performTouchInput { moveTo(Offset(last.right - .5f, last.center.y), delayMillis = 38) }
        } finally { root.performTouchInput { up() } }
        val a = action("选段起点").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val b = action("选段终点").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("first glyph=" + first + " handle=" + a, a.center.y < first.center.y)
        assertTrue("last glyph=" + last + " handle=" + b, b.center.y > last.center.y)
        capture(label + "-live")
        compose.onNodeWithText(tr(if (line) "下划线" else "高亮")).performClick()
        val mark = compose.runOnIdle { marks.last() }
        val from = raw.indexOf("water")
        val end = raw.indexOf(target) + target.length
        assertEquals(from, mark.startOffset)
        assertEquals(end, mark.endOffset)
        assertEquals(raw.substring(from, end), mark.selectedText)
        capture(label + "-saved")
    }

    @Test fun draggingPastTheFixedWordSwapsSidesWithoutTurningThePage() {
        open(PageTurnType.COVER)
        val first = glyph("水面", 0)
        val point = glyph("water", 2).center
        val middle = glyph("人群", 1)
        val end = glyph("lamp", 3)
        val root = compose.onRoot()
        root.performTouchInput { down(point) }
        try {
            compose.mainClock.advanceTimeBy(1_100)
            compose.waitForIdle()
            root.performTouchInput { moveTo(Offset(end.right - .5f, end.center.y), delayMillis = 38) }
        } finally { root.performTouchInput { up() } }
        val handle = action("选段终点")
        val before = handle.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        handle.performTouchInput {
            down(center)
            moveBy(Offset(middle.right - end.right, middle.center.y - end.center.y))
            up()
        }
        val after = handle.fetchSemanticsNode().boundsInRoot
        assertTrue("move from $before to $after", after.center.y < before.center.y)
        handle.performTouchInput {
            down(center)
            moveBy(Offset(first.left - middle.right + .5f, first.center.y - middle.center.y))
            up()
        }
        assertTrue(hasOpening())
        capture("reverse")
        compose.onNodeWithText(tr("下划线")).performClick()
        val saved = compose.runOnIdle { marks.single() }
        assertEquals(raw.indexOf("水面"), saved.startOffset)
        assertEquals(raw.indexOf("water"), saved.endOffset)
        assertEquals(raw.substring(raw.indexOf("水面"), raw.indexOf("water")), saved.selectedText)
    }

    @Test fun pagedRealGlyphRangesAndAdjacentPageBookmarkIsolation() {
        open(PageTurnType.COVER)
        select("人群", "line", false)
        select("lamp", "paragraph", true)
        hud()
        topBookmark().assertIsNotSelected().performClick()
        topBookmark().assertIsSelected()
        assertEquals(0, bookmarks.single().rawOffset)
        capture("first-selected")
        back()
        compose.onRoot().performTouchInput {
            val start = Offset(width - 25.dp.toPx(), 108.dp.toPx())
            swipe(start, Offset(28.dp.toPx(), start.y + 17.dp.toPx()), durationMillis = 410)
        }
        compose.waitUntil(10_000) { !hasOpening() }
        hud()
        topBookmark().assertIsNotSelected()
        capture("second-empty")
        back()
        pull()
        assertFalse(hasOpening())
        assertEquals(2, bookmarks.size)
        val newOffset = requireNotNull(bookmarks.last().rawOffset)
        assertTrue(newOffset > 0)
        hud()
        topBookmark().assertIsSelected()
        capture("second-selected")
        back()
        pull()
        assertEquals(0, bookmarks.single().rawOffset)
        hud()
        topBookmark().assertIsNotSelected()
        capture("second-removed")
        back()
        compose.onRoot().performTouchInput { swipeRight() }
        mounted()
        hud()
        topBookmark().assertIsSelected()
        // Include a prior note alongside the two freshly drawn marks and this page's ribbon.
        compose.runOnIdle {
            val excerpt = "远处传来摇桨的声音"
            val start = raw.indexOf(excerpt)
            marks = marks + Highlight(serial++, 1781, 0, excerpt, "小船已经离岸了。",
                startOffset = start, endOffset = start + excerpt.length)
        }
        action("更多").performClick()
        compose.onNodeWithText(tr("书签与批注")).performClick()
        for (kind in listOf("All", "Highlighted", "Underlined", "Note", "Bookmark")) {
            compose.onNodeWithTag("reader-filter-" + kind).assertExists()
        }
        capture("records", compose.onNode(isDialog()))
        action("关闭").performClick()
        compose.waitForIdle()
        if (compose.onAllNodesWithContentDescription(tr("排版设置")).fetchSemanticsNodes().isEmpty()) hud()
        action("排版设置").performClick()
        val panel = compose.onNodeWithTag("reading-settings-panel").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(900)
        compose.waitForIdle()
        val bounds = panel.fetchSemanticsNode().boundsInRoot
        val dialog = compose.onNode(isDialog()).fetchSemanticsNode().boundsInRoot
        capture("typesetting", compose.onNode(isDialog()))
        assertTrue("panel=" + bounds + " dialog=" + dialog,
            bounds.top > 0f && bounds.bottom <= dialog.height * .90f)
        action("关闭阅读排版").performClick()
    }

    @Test fun scrollingRealParagraphsAndVisibleBookmarkOnly() {
        open(PageTurnType.SCROLL)
        select("lamp", "rail", false)
        pull()
        assertEquals(0, bookmarks.single().rawOffset)
        val rail = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        rail.performTouchInput { swipeUp(durationMillis = 690) }
        compose.waitForIdle()
        assertTrue(rail.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value() > 100)
        hud()
        topBookmark().assertIsNotSelected()
        back()
        pull()
        assertEquals(2, bookmarks.size)
        assertTrue(requireNotNull(bookmarks.last().rawOffset) > 0)
        pull()
        assertEquals(0, bookmarks.single().rawOffset)
    }

    @Test fun onlinePageBookmarksRoundTripThroughRoomWithoutClearingLegacyChapterStart() {
        val app = context
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        val repo = FavoriteRepository(dao = db.favoriteDao(), comicSourceOf = { null })
        val chapter = ComicChapter("chapter", "第一章")
        val page = OnlineNovelPage(chapter, raw, 1)
        val prefs = options(PageTurnType.COVER)
        fun anchors() = runBlocking { db.favoriteDao().chapterState("src", "book", chapter.id)!!.novelBookmarks() }
        try {
            runBlocking { repo.setChapterBookmark("src", "book", chapter.id, 0, true) }
            val states = repo.chapterStatesFlow("src", "book")
            compose.setContent {
                val scope = rememberCoroutineScope()
                val results by states.collectAsState(initial = emptyList())
                val tts = remember { TtsManager(app) }
                DisposableEffect(tts) { onDispose { tts.release() } }
                MyApplicationTheme(darkTheme = false) {
                    OnlineBookReader(
                        work = SearchBook("book", "src", "夜航", "测试"), catalog = listOf(chapter),
                        state = OnlineNovelChapterState(page, chapter), pages = mapOf(chapter.id to page),
                        marked = results.filter { it.bookmarked }.map { it.chapterId }.toSet(),
                        pageStates = results, bookmarkPage = { c, index, raw, enabled ->
                            scope.launch { repo.setChapterBookmark("src", "book", c.id, index, enabled, raw) }
                        },
                        prefs = prefs, tts = tts, load = {}, openExternal = {},
                        position = { _, _, _, _, _ -> }, continuation = null, onRecord = {}, onSession = {}, onBack = {},
                    )
                }
            }
            mounted()
            hud()
            topBookmark().assertIsSelected()
            back()
            compose.onRoot().performTouchInput { swipeLeft() }
            compose.waitUntil(10_000) { !hasOpening() }
            hud()
            topBookmark().assertIsNotSelected().performClick()
            compose.waitUntil(10_000) { anchors().size == 2 }
            topBookmark().assertIsSelected()
            assertTrue(anchors().first() > 0)
            back()
            pull()
            compose.waitUntil(10_000) { anchors() == listOf(0) }
            hud()
            topBookmark().assertIsNotSelected()
            capture("online-second-removed")
        } finally { db.close() }
    }
}
