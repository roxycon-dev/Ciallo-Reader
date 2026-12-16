@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.example.ui.reader

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import com.example.data.*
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

/** Use the real reader's layout results and touch dispatcher; never set internal page/selection state. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-320dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Reader1781EntryTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val raw = "桥边水面， water 静静地流向河岸上的那扇旧门，人群陆续散去。\r\n" +
        "隔岸停着小船， lamp 已经亮了。\r\n" + (1..105).joinToString("\r\n") { "远山第" + it + "道剪影。" }
    private var bookmarks by mutableStateOf(emptyList<Bookmark>())
    private var marks by mutableStateOf(emptyList<Highlight>())
    private val savedPixels = java.util.concurrent.CopyOnWriteArrayList<Int>()
    private var nextId = 11
    private var mode by mutableStateOf(PageTurnType.COVER)
    private var size by mutableFloatStateOf(18f)
    private var scale = 1f

    private fun open() {
        val book = Book(id = 301, title = "河岸", filePath = "sample", totalChapters = 1)
        val chapters = listOf(Chapter(bookId = book.id, chapterOrder = 0, title = "渡口", content = raw))
        compose.setContent {
            val context = LocalContext.current
            val tts = remember { TtsManager(context) }
            DisposableEffect(tts) { onDispose { tts.release() } }
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale),
                    LocalRenderQuality provides RenderQuality.MINIMAL,
                    LocalReduceMotion provides true, LocalSelectionLoupeFactory provides { null }) {
                    key(mode, size) {
                        val prefs = remember { PreferencesManager(context).apply {
                            readerTheme = 1; pageTurnMode = mode.id; showOverlayHeaderFooter = true
                            readerSelectionEnabled = true; readerSelectionHoldMs = 450
                            firstLineIndent = true; paragraphSpacingDp = 0f
                            fontSize = size; lineHeight = size * 1.6f
                        } }
                        ReaderScreen(
                            book = book, bookTitle = book.title, chapters = chapters,
                            readerLoading = false, loadedChapterIndices = setOf(0), readerLoadError = null,
                            onRetryLoad = {}, onEnsureChapterLoaded = { _, _ -> }, onBack = {},
                            onUpdateProgress = { _, _, pixel, _ -> savedPixels += pixel }, prefs = prefs, ttsManager = tts,
                            highlights = marks, bookmarks = bookmarks,
                            onAddPageBookmark = { bookmarks = bookmarks + it.copy(id = nextId++) },
                            onDeleteBookmark = { id -> bookmarks = bookmarks.filterNot { it.id == id } },
                            onAddRangeHighlight = { id, chapter, from, to, quote, note, underline ->
                                marks = marks + Highlight(nextId++, id, chapter, quote, note,
                                    startOffset = from, endOffset = to,
                                    markStyle = if (underline) "underline" else "highlight")
                            },
                            onAddHighlight = { _, _, _, _, _ -> },
                            onDeleteHighlight = { id -> marks = marks.filterNot { it.id == id } },
                            searchResults = emptyList(), isSearching = false, onSearch = {}, onRecordTime = {},
                        )
                    }
                }
            }
        }
        body()
    }

    private fun body() {
        compose.waitUntil(15_000) { hasWater() }
        compose.mainClock.advanceTimeBy(700)
        if (mode != PageTurnType.SCROLL) {
            // On a cold launch the retained provisional leaf may include a final clipped
            // line while Dispatchers.Default measures the real header/footer slots. A
            // virtual clock advance alone does not wait for that measured replacement.
            compose.waitUntil(15_000) {
                val leaf = compose.onAllNodesWithText("water", substring = true).onFirst()
                val rows = mutableListOf<TextLayoutResult>()
                leaf.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(rows) }
                rows.isNotEmpty() && rows.sumOf { it.size.height } <= leaf.fetchSemanticsNode().boundsInRoot.height
            }
        }
        compose.waitForIdle()
    }
    private fun hasWater() = compose.onAllNodesWithText("water", substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun action(name: String) = compose.onNodeWithContentDescription(name)
    private fun hud() {
        compose.onRoot().performTouchInput { click() }
        action("排版设置").assertIsDisplayed()
    }
    private fun back() {
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }
    private fun records() {
        hud()
        action("更多").performClick()
        compose.onNodeWithText("书签与批注").performClick()
        compose.onNodeWithTag("reader-filter-All").assertIsDisplayed()
    }
    private fun filter(kind: String) = compose.onNodeWithTag("reader-filter-" + kind).performScrollTo().performClick()

    /** Same semantic node can contain multiple measured paragraphs, and vice versa in scroll. */
    private fun glyph(word: String, i: Int): Rect {
        val node = compose.onAllNodesWithText(word, substring = true).onFirst()
        val rows = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(rows) }
        var top = node.fetchSemanticsNode().boundsInRoot.topLeft
        for (layout in rows) {
            val at = layout.layoutInput.text.text.indexOf(word)
            if (at >= 0) return layout.getBoundingBox(at + i).translate(top)
            top += Offset(0f, layout.size.height.toFloat())
        }
        error("Missing glyph: " + word)
    }

    private fun selectAcrossParagraphs() {
        val first = glyph("water", 0)
        val downAt = glyph("water", 2).center
        val last = glyph("lamp", 3)
        assertTrue(last.top - first.top > first.height)
        val body = compose.onAllNodesWithText("water", substring = true).onFirst()
        val origin = body.fetchSemanticsNode().boundsInRoot.topLeft
        body.performTouchInput {
            down(downAt - origin)
            advanceEventTime(850)
            moveTo(Offset(last.right - .5f, last.center.y) - origin)
            up()
        }
        compose.waitForIdle()
        val start = action("选段起点").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val end = action("选段终点").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("first glyph " + first + ", handle " + start, start.center.y < first.center.y)
        assertTrue("last glyph " + last + ", handle " + end, end.center.y > last.center.y)
        action("更多").assertDoesNotExist()
    }

    private fun confirm(expectedFrom: Int, expectedTo: Int, underline: Boolean) {
        compose.onNodeWithText(if (underline) "下划线" else "高亮").performClick()
        compose.runOnIdle {
            val mark = marks.single()
            assertEquals(raw.substring(expectedFrom, expectedTo), mark.selectedText)
            assertEquals(expectedFrom, mark.startOffset)
            assertEquals(expectedTo, mark.endOffset)
            assertEquals(underline, mark.markStyle == "underline")
        }
    }
    @Test fun pagedCrossParagraphSelectionCommitsExactRawCrLf() {
        open()
        selectAcrossParagraphs()
        confirm(raw.indexOf("water"), raw.indexOf("lamp") + 4, false)
    }
    @Test fun scrollCrossParagraphSelectionCommitsExactRawCrLf() {
        mode = PageTurnType.SCROLL
        open()
        selectAcrossParagraphs()
        confirm(raw.indexOf("water"), raw.indexOf("lamp") + 4, true)
    }

    @Test fun movingHandleCanShrinkAndCrossTheFixedEndpointWithoutTurning() {
        open()
        val word = glyph("water", 2)
        val lastLetter = glyph("water", 4)
        val end = glyph("lamp", 3)
        val body = compose.onAllNodesWithText("water", substring = true).onFirst()
        val origin = body.fetchSemanticsNode().boundsInRoot.topLeft
        body.performTouchInput { down(word.center - origin); advanceEventTime(850); up() }
        compose.waitForIdle()
        action("选段终点").assertExists().assertIsDisplayed().performTouchInput {
            down(center)
            moveBy(Offset(end.right - lastLetter.right, end.center.y - lastLetter.center.y))
            up()
        }
        assertTrue(action("选段终点").fetchSemanticsNode().boundsInRoot.center.y > end.center.y)
        val shorter = glyph("人群", 1)
        val firstLine = glyph("水面", 0)
        action("选段终点").performTouchInput {
            down(center)
            moveBy(Offset(shorter.right - end.right, shorter.center.y - end.center.y))
            up()
        }
        assertTrue(action("选段终点").fetchSemanticsNode().boundsInRoot.center.y < end.center.y)
        action("选段终点").performTouchInput {
            down(center)
            moveBy(Offset(firstLine.left - shorter.right + .5f, firstLine.center.y - shorter.center.y))
            up()
        }
        assertTrue(hasWater())
        confirm(raw.indexOf("水面"), raw.indexOf("water"), true)
    }

    private fun pull() {
        compose.onRoot().performTouchInput {
            swipe(Offset(width * .92f, 80f), Offset(width * .92f, 310f), durationMillis = 380)
        }
        compose.waitForIdle()
    }

    @Test fun toolbarAndPullMarkOnlyTheirOwnLeafAndJumpAfterReflow() {
        open()
        hud()
        action("书签").assertIsNotSelected().performClick()
        action("书签").assertIsSelected()
        assertEquals(0, bookmarks.single().rawOffset)
        back()
        compose.onRoot().performTouchInput { swipeLeft() }
        compose.waitUntil(12_000) { !hasWater() }
        hud()
        action("书签").assertIsNotSelected()
        back()
        pull()
        assertEquals(2, bookmarks.size)
        assertFalse(hasWater())
        val second = requireNotNull(bookmarks.last().rawOffset)
        assertTrue(second > 0)
        assertTrue(raw.substring(second).startsWith(bookmarks.last().snippet))
        hud()
        action("书签").assertIsSelected()
        back()
        pull()
        assertEquals(0, bookmarks.single().rawOffset)
        assertFalse(hasWater())
        pull()
        assertEquals(second, bookmarks.last().rawOffset)
        val id = bookmarks.last().id
        compose.runOnIdle { size = 25f }
        body()
        records()
        filter("Bookmark")
        compose.onNodeWithTag("reader-record-bookmark:" + id).onChildAt(0).performClick()
        compose.waitUntil(12_000) { !hasWater() }
        hud()
        action("书签").assertIsSelected().performClick()
        assertEquals(0, bookmarks.single().rawOffset)
        action("书签").assertIsNotSelected()
    }

    @Test fun scrollRibbonTracksVisibleTextInsteadOfTheWholeChapter() {
        mode = PageTurnType.SCROLL
        open()
        hud()
        action("书签").performClick()
        action("书签").assertIsSelected()
        back()
        val rail = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        rail.performTouchInput { swipeUp(durationMillis = 600) }
        // The first block may still be mounted while its first line is off screen.
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(2_500)
        val axis = rail.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue("Scroll positions: " + savedPixels + " current=" + axis.value() + "/" + axis.maxValue(),
            axis.value() > 100 && savedPixels.lastOrNull()?.let { it > 100 } == true)
        hud()
        action("书签").assertIsNotSelected()
        back()
        pull()
        assertEquals(2, bookmarks.size)
        assertTrue(bookmarks.first().rawOffset!! < bookmarks.last().rawOffset!!)
        pull()
        assertEquals(0, bookmarks.single().rawOffset)
    }

    @Test @Config(qualifiers = "zh-rCN-w740dp-h330dp-land-320dpi")
    fun shortLandscapeWithLargeTypeCanReachPaperAndCloseWithoutScrollingBack() {
        scale = 1.5f
        open()
        hud()
        action("排版设置").performClick()
        val bounds = compose.onNode(isDialog()).fetchSemanticsNode().boundsInRoot
        val panel = compose.onNodeWithTag("reading-settings-panel").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(panel.top >= bounds.top && panel.bottom <= bounds.bottom)
        compose.onNodeWithText("字号").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("纸纹").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("透墨").performScrollTo().assertIsDisplayed()
        action("关闭阅读排版").assertIsDisplayed().performClick()
        compose.onNodeWithTag("reading-settings-panel").assertDoesNotExist()
    }

    @Test fun fourRecordKindsFilterDeleteAndKeepTheSheetOpen() {
        marks = listOf(Highlight(1, 301, 0, "water"), Highlight(2, 301, 0, "人群", markStyle = "underline"),
            Highlight(3, 301, 0, "隔岸", "看见一盏灯", markStyle = "underline"))
        bookmarks = listOf(Bookmark(4, 301, 0, 0, "旧页签", "一条旧记录"))
        open()
        records()
        filter("Highlighted")
        compose.onNodeWithTag("reader-record-mark:1").assertIsDisplayed()
        compose.onNodeWithTag("reader-record-mark:2").assertDoesNotExist()
        filter("Underlined")
        compose.onNodeWithTag("reader-record-mark:2").assertIsDisplayed()
        compose.onNodeWithTag("reader-record-mark:3").assertDoesNotExist()
        filter("Note")
        compose.onNodeWithText("看见一盏灯").assertIsDisplayed()
        compose.onNodeWithTag("reader-delete-mark:3").performClick()
        assertEquals(listOf(1, 2), marks.map { it.id })
        filter("Bookmark")
        compose.onNodeWithText("旧页签").assertIsDisplayed()
        compose.onNodeWithTag("reader-delete-bookmark:4").performClick()
        assertTrue(bookmarks.isEmpty())
        filter("All")
        compose.onNodeWithTag("reader-record-mark:2").assertIsDisplayed()
    }
}
