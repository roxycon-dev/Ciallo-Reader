package com.example.ui.reader

import android.app.Application
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.comments.*
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.example.data.Chapter
import com.example.ui.RenderSinglePage
import com.example.ui.pageturn.PageTurnContainer
import com.example.ui.pageturn.PageTurnType
import com.example.ui.prepareChapterLayout
import com.example.ui.rememberChapterPages
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.LocalWenkuReduceMotion
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w400dp-h800dp-160dpi", application = Application::class)
class CommentDecorComposeTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val directory = TemporaryFolder()

    @Test fun croppedPagedQuoteOpensFocusAndTextStillTurnsPages() = checkReader(scroll = false)
    @Test fun scrollQuoteOpensFocusAndTextStillTogglesChrome() = checkReader(scroll = true)

    private fun checkReader(scroll: Boolean) {
        val text = "A quiet paragraph with one sentence that readers saved. ".repeat(27) +
            "\n\nUnmarked text is still selectable and keeps ordinary taps."
        val chapter = prepareChapterLayout(Chapter(bookId = 1, chapterOrder = 0, title = "", content = text),
            indent = false, prefetch = false)
        val index = chapterCommentParagraphs(chapter.formatted)
        val excerpt = index.paragraph(0)!!.text
        val start = if (scroll) 0 else 255
        val span = QuoteSpan(start until start + 53, CommentHeat.HOT, "saved", 12, excerpt.substring(start, start + 53).trim())
        val summary = ChapterCommentSummary("weread", "微信读书", "book", "chapter")
        val binding = CommentSourceBinding("local", "weread", "微信读书", "book", "Example")
        val bundle = ChapterCommentUiBundle(summary, mapOf(0 to ResolvedParagraphComments(
            0, 12, emptyList(), spans = listOf(span), kind = AnchorKind.QUOTE)), binding)
        val data = ReaderChapterComments(index, bundle)
        val load = ReaderCommentLoad(false).apply { comments = data }
        val book = ReaderCommentBook("local", "Example", "", null, null)
        val repository = NovelCommentRepository(CommentBindingStore(directory.root.resolve("bindings.json")),
            CommentCacheStore(directory.root.resolve("cache.json")), emptyList())
        val registry = ReaderCommentBadgeHits()
        val history = CommentRevealHistory()
        val paper = NovelPaper(Color.White, null, 0f, 0f, null, null, false)
        val style = TextStyle(color = Color.Black, fontSize = 16.sp, lineHeight = 25.sp)
        var focus by mutableStateOf<CommentSheetTarget.Paragraph?>(null)
        val open: (CommentHitTarget) -> Unit = { target ->
            val quote = target as? CommentHitTarget.Quote
            focus = CommentSheetTarget.Paragraph(target.paragraphIndex, target.excerpt, quote?.key, quote?.quoteText)
        }
        lateinit var host: LayoutCoordinates
        var plainTaps = 0
        var selections = 0
        var cropped = false
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuReduceMotion provides true, LocalReaderHold provides ReaderHold(true, 300)) {
                    val page = ReaderCommentOverlay(0, data, true, false, true, registry, history, open)
                    val tap: (Offset) -> Boolean = { p ->
                        registry.hitTest(p)?.let { open(it); true } ?: false
                    }
                    Box(Modifier.fillMaxSize().testTag("reader").onGloballyPositioned { host = it }
                        .observeCommentPress(registry)) {
                        if (scroll) {
                            val density = LocalDensity.current
                            val resolver = LocalFontFamilyResolver.current
                            val rails = remember(density, resolver) {
                                ContinuousWindow(listOf(buildContinuousChapter(0, chapter, null, 376, density,
                                    resolver, style, marginVertical = 12)), 0, 0)
                            }
                            ContinuousNovelBody(rails, remember { ContinuousScrollState() }, null,
                                12, style, Color.Black, emptyMap(), null, Color.Transparent, -1, null,
                                SpanStyle(), onChapter = {}, onImage = null, onSelect = { selections++ },
                                paper = paper, comments = mapOf(0 to page),
                                modifier = Modifier.fillMaxSize().touchZoneGestures(
                                    zones = emptyList(), defaultDistance = { 48f }, onAction = { plainTaps++ },
                                    vertical = true, defaultTap = { _, _ -> TouchAction.CONTROLS },
                                    prioritizeChildTap = true, nativePageDrag = true,
                                    badgeTap = { tap(host.localToWindow(it)) },
                                ))
                        } else {
                            val pages = rememberChapterPages(chapter.formatted, 376, 96, style, 0, false,
                                marginVertical = 12)
                            val pageIndex = pages.runningFold(0) { offset, part -> offset + part.length }
                                .indexOfFirst { it > start + 5 } - 1
                            if (pageIndex in pages.indices) {
                                SideEffect {
                                    cropped = (pages as? com.example.ui.ReaderPages)?.slices?.get(pageIndex)
                                        ?.blocks?.any { it.topPx > 0 } == true
                                }
                                val offset = pages.take(pageIndex).sumOf { it.length }
                                PageTurnContainer(PageTurnType.SLIDE.id,
                                    currentContent = {
                                        RenderSinglePage(pageIndex, pages[pageIndex], null, paper, 376f, 100f, {},
                                            style, 12, registerImageHit = true, pages = pages, pageOffset = offset,
                                            onSelect = { selections++ }, comments = page)
                                    }, nextContent = {}, prevContent = {}, onNextPage = { plainTaps++ },
                                    onPrevPage = { plainTaps++ }, onClickCenter = { plainTaps++ },
                                    onClickLeft = { plainTaps++ }, onClickRight = { plainTaps++ },
                                    onBadgeTapAt = tap, onCommentPageSettled = registry::watchSettledPage)
                            }
                        }
                    }
                    focus?.let { ReaderCommentsSheet(repository, book, it, load, {}, {}, {}, { focus = null }) }
                }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodes(
            SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.CustomActions),
        ).fetchSemanticsNodes().isNotEmpty() }
        var point = Offset.Zero
        compose.runOnIdle {
            if (!scroll) assertTrue(cropped)
            point = locate(registry, host)
        }
        val reader = compose.onNodeWithTag("reader")
        reader.performTouchInput { click(point) }
        compose.onNodeWithTag("comment-quote-focus").assertIsDisplayed()
        compose.runOnIdle { assertEquals("saved", focus?.focusQuoteKey); assertEquals(0, plainTaps) }
        for (word in listOf("暂无", "快去", "提示", "加载中", "条评论")) {
            compose.onNodeWithText(word, substring = true).assertDoesNotExist()
        }
        compose.onNodeWithContentDescription("清除划线筛选").performClick()
        compose.onNodeWithTag("comment-paragraph-focus").assertIsDisplayed()
        compose.onNodeWithContentDescription("关闭").performClick()
        compose.waitUntil(5_000) { focus == null && registry.interactive }
        val plain = compose.runOnIdle {
            val x = host.size.width * .84f
            val y = (-60..60 step 5).map { point.y + it }
                .first { it > 28f && registry.hitTest(host.localToWindow(Offset(x, it))) == null }
            Offset(x, y)
        }
        reader.performTouchInput { click(plain) }
        compose.runOnIdle { assertEquals(1, plainTaps) }
        compose.waitUntil(5_000) { registry.interactive }
        reader.performTouchInput { down(point); advanceEventTime(850); up() }
        compose.runOnIdle { assertEquals(1, selections); assertNull(focus) }
    }

    @Test fun aDecorOnlyScrollBlockRegistersItsLayoutWithReducedMotion() {
        val line = "A sentence with an attached discussion."
        val paragraph = ResolvedParagraphComments(0, 30, emptyList(), kind = AnchorKind.PARAGRAPH_TEXT)
        val decor = CommentDecor("test", 0, mapOf(0 to paragraph), mapOf(0 to 0), 1,
            paragraphText = mapOf(0 to line))
        val registry = ReaderCommentBadgeHits()
        val overlay = ReaderCommentOverlay(0, null, true, true, true, registry, CommentRevealHistory(), {})
        compose.setContent {
            CompositionLocalProvider(LocalWenkuReduceMotion provides true) {
                SideEffect { registry.activate(Unit) }
                Box(Modifier.fillMaxSize()) {
                    ScrollBlockText(line, 0, emptyList(), emptyList(), null, SpanStyle(),
                        TextStyle(fontSize = 16.sp, lineHeight = 25.sp), androidx.compose.ui.unit.TextUnit.Unspecified,
                        false, commentDecor = decor, ink = commentInkFor(Color.White, Color.Black),
                        textLeft = 12f, overlay = overlay, interactive = true)
                }
            }
        }
        compose.onNode(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.CustomActions))
            .assertExists()
    }

    @Test fun highlightAndCommentGlyphsChangePixelsWithoutChangingTextLayout() {
        val line = "A paragraph with a badge."
        var kind by mutableStateOf(PillKind.COMMENT)
        val style = TextStyle(color = Color.Black, fontSize = 16.sp, lineHeight = 25.sp)
        compose.setContent {
            CompositionLocalProvider(LocalWenkuReduceMotion provides true) {
                val width = with(LocalDensity.current) { 320.dp.roundToPx() }
                val measurer = rememberTextMeasurer()
                val layout = remember(measurer, width) { measurer.measure(line, style, constraints = Constraints.fixedWidth(width)) }
                val paragraph = ResolvedParagraphComments(0, 12, emptyList(), pillKind = kind)
                val decor = CommentDecor("test", 0, mapOf(0 to paragraph), mapOf(0 to 0), 1,
                    paragraphText = mapOf(0 to line))
                BasicText(line, Modifier.width(320.dp).background(Color.White).testTag("pill-sample")
                    .commentDecor(layout, decor, commentInkFor(Color.White, Color.Black),
                        textLeft = 0f, animateReveal = false), style = style)
            }
        }
        val node = compose.onNodeWithTag("pill-sample")
        fun capture(name: String): androidx.compose.ui.graphics.PixelMap {
            val file = directory.root.resolve("$name.png")
            node.captureRoboImage(file.absolutePath, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
            val bitmap = requireNotNull(BitmapFactory.decodeFile(file.absolutePath))
            return bitmap.asImageBitmap().toPixelMap().also { bitmap.recycle() }
        }
        fun textLayout(): TextLayoutResult {
            val result = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(result) }
            return result.single()
        }
        val comment = capture("comment")
        val original = textLayout()
        val textEnd = original.getLineRight(0).toInt()
        compose.runOnIdle { kind = PillKind.HIGHLIGHT }
        val highlight = capture("highlight")
        val updated = textLayout()
        assertEquals(original.size, updated.size)
        assertEquals(textEnd, updated.getLineRight(0).toInt())
        var changes = 0
        for (y in 0 until comment.height) {
            for (x in 0 until comment.width) {
                if (comment[x, y] != highlight[x, y]) {
                    assertTrue("Only the draw-layer pill should change at $x,$y", x >= textEnd)
                    changes++
                }
            }
        }
        assertTrue("The visible pill should use a different glyph and tint", changes > 0)
    }

    @Test fun highlightThresholdFiltersLowHighlightsAndPreservesComments() {
        val highlightSpanLow = QuoteSpan(0..4, CommentHeat.WARM, "low", 40, "low quote", pillKind = PillKind.HIGHLIGHT)
        val highlightSpanHigh = QuoteSpan(5..9, CommentHeat.HOT, "high", 150, "high quote", pillKind = PillKind.HIGHLIGHT)
        val commentSpan = QuoteSpan(10..14, CommentHeat.WARM, "cmt", 2, "cmt quote", pillKind = PillKind.COMMENT)
        val lowOnly = ResolvedParagraphComments(0, 40, emptyList(), spans = listOf(highlightSpanLow),
            kind = AnchorKind.QUOTE, pillKind = PillKind.HIGHLIGHT, highlightCount = 40)
        val mixedHighlight = ResolvedParagraphComments(1, 150, emptyList(),
            spans = listOf(highlightSpanLow, highlightSpanHigh), kind = AnchorKind.QUOTE,
            pillKind = PillKind.HIGHLIGHT, highlightCount = 150)
        val commentWithLowHighlight = ResolvedParagraphComments(2, 2, emptyList(),
            spans = listOf(highlightSpanLow, commentSpan), kind = AnchorKind.QUOTE,
            pillKind = PillKind.COMMENT, commentCount = 2, highlightCount = 40)

        assertSame(lowOnly, filterHighlightThreshold(lowOnly, 0))
        assertNull(filterHighlightThreshold(lowOnly, 100))
        val keptHighlight = filterHighlightThreshold(mixedHighlight, 100)!!
        assertEquals(listOf("high"), keptHighlight.spans.map { it.key })
        val keptComment = filterHighlightThreshold(commentWithLowHighlight, 100)!!
        assertEquals(listOf("cmt"), keptComment.spans.map { it.key })
        assertEquals(0, keptComment.highlightCount)
        assertEquals(2, keptComment.commentCount)
    }

    private fun locate(registry: ReaderCommentBadgeHits, host: LayoutCoordinates): Offset {
        for (y in 20 until minOf(host.size.height, 650) step 4) {
            for (x in 24 until minOf(host.size.width, 260) step 4) {
                val p = Offset(x.toFloat(), y.toFloat())
                if (registry.hitTest(host.localToWindow(p)) is CommentHitTarget.Quote &&
                    registry.hitTest(host.localToWindow(p + Offset(6f, 7f))) is CommentHitTarget.Quote) {
                    return p + Offset(6f, 7f)
                }
            }
        }
        error("No visible quote hit")
    }
}
