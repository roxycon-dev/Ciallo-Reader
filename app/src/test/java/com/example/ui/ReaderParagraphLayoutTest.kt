package com.example.ui

import android.app.Application
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.example.ui.reader.NovelPaper
import com.example.ui.reader.ReaderTextSelection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp
import com.example.data.BookTextSpan
import com.example.data.BookTextStyle
import com.example.data.Chapter
import com.example.data.spokenParagraphs
import com.example.ui.reader.NovelInlineImages
import com.example.ui.reader.ReaderTextCoordinates
import com.example.ui.reader.buildContinuousChapter
import com.example.ui.reader.readerParagraphStyle
import com.example.ui.reader.readerParagraphText
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

/** Re-shape each complete paragraph using the foreground renderer, not the page substring:
 * Text(page + '\n') would add a phantom line, and Text(truncatedParagraph) re-balances. */
internal fun measuredReaderPageHeight(
    pages: List<String>, page: Int, measurer: TextMeasurer, body: TextStyle, width: Int,
): Int {
    val layout = pages as ReaderPages
    val slice = layout.slices[page]
    var cursor = slice.startOffset
    var height = 0
    for ((i, item) in slice.blocks.withIndex()) {
        if (i == 0) assertEquals("top gap", 0, item.beforePx)
        height += item.beforePx
        if (item.image != null) {
            assertEquals(cursor, item.offset)
            assertTrue(item.heightPx <= item.image.heightPx.roundToInt())
            height += item.heightPx
            cursor += item.image.raw.length
        } else {
            val style = readerParagraphStyle(body, emptyList(), item.offset, item.text.length)
            val result = measurer.measure(
                readerParagraphText(item.text, style, emptyList(), item.offset, layout.cjkLatinAutoSpace),
                style = style, constraints = Constraints(minWidth = width, maxWidth = width),
            )
            val first = result.getLineForOffset(item.firstChar)
            val last = result.getLineForOffset(item.endChar - 1)
            assertEquals(cursor, item.offset + item.firstChar)
            assertEquals("line head", item.firstChar, result.getLineStart(first))
            assertEquals("line end", item.endChar, result.getLineEnd(last))
            val top = result.getLineTop(first).roundToInt()
            val bottom = if (last == result.lineCount - 1) result.size.height else result.getLineTop(last + 1).roundToInt()
            assertEquals(top, item.topPx)
            assertEquals("no clipped lines", bottom - top, item.heightPx)
            height += bottom - top
            cursor = item.offset + item.endChar
        }
        while (slice.text.getOrNull(cursor - slice.startOffset) in listOf('\r', '\n')) cursor++
    }
    assertEquals(slice.startOffset + slice.text.length, cursor)
    assertEquals(height, slice.heightPx)
    return height
}

class ReaderProjectionTest {
    @Test fun normalizationKeepsRawUtf16AnchorsAndExcludesTitlesDividersAndSignatures() {
        val source = "\uFEFF \t序章 \r\n \n\t　 甲🙂A \u200B\n\n\n────────\n独立标题\n落款\n诗歌\n　　正文"
        val spans = listOf("独立标题" to BookTextStyle.Heading, "落款" to BookTextStyle.AlignEnd,
            "诗歌" to BookTextStyle.AlignCenter).map { (text, style) ->
            val start = source.indexOf(text)
            BookTextSpan(start, start + text.length, style)
        }
        val map = ReaderTextCoordinates(source, true, spans)
        assertEquals("序章\n　　甲🙂A\n────────\n独立标题\n落款\n诗歌\n　　正文", map.formatted)
        for (i in source.indices) {
            if (source[i].isWhitespace() || source[i] == '\uFEFF' || source[i] == '\u200B') continue
            assertEquals("start@$i", i, map.raw(map.display(i)))
            assertEquals("end@$i", i + 1, map.raw(map.display(i + 1, false), endExclusive = true))
            assertEquals("legacy@$i", map.display(i), map.fromLegacy(map.legacyOffset(map.display(i))))
        }
        val speech = spokenParagraphs(map.formatted).first { it.text.contains("🙂") }
        assertEquals("甲🙂A", map.formatted.substring(speech.start, speech.end).trim())
        assertEquals(source.indexOf("甲"), map.raw(speech.start))
    }

    @Test fun hiddenRubyHasDistinctLeftAndRightSourceEdges() {
        val source = "  汉（hàn）字 \n\n　　第二行"
        val map = ReaderTextCoordinates(source, false,
            listOf(BookTextSpan(3, source.indexOf("字"), BookTextStyle.Ruby)), showRuby = false)
        assertEquals("汉字\n第二行", map.formatted)
        assertEquals(3, map.raw(1, endExclusive = true))
        assertEquals(source.indexOf("字"), map.raw(1))
        assertEquals(map.display(3), map.display(source.indexOf("字")))
        assertEquals(0, map.display(source.indexOf("汉")))
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-mdpi", application = Application::class)
class ReaderParagraphLayoutTest {
    private lateinit var compose: ComposeContentTestRule

    @OptIn(ExperimentalTestApi::class)
    @get:Rule val readerFixture = TestRule { base, description ->
        compose = if (description.methodName == "visibleSecondPageKeepsTheFullParagraphLayoutAndSelectsOnlyItsVisibleWord") {
            // Pagination completes on Dispatchers.Default and inserts the page's real view.
            // Queue Compose frames on the test clock rather than applying them inline on that worker.
            createComposeRule(effectContext = StandardTestDispatcher())
        } else {
            createComposeRule()
        }
        compose.apply(base, description)
    }

    private val style = TextStyle(color = Color.Black, fontSize = 18.sp, lineHeight = 31.sp,
        textAlign = TextAlign.Justify, lineBreak = LineBreak.Paragraph,
        platformStyle = PlatformTextStyle(includeFontPadding = false))

    @Test fun lineWindowsOwnTheOriginalParagraphAndEverySeparatorExactlyOnce() {
        val long = "日出江花红胜火，春来江水绿如蓝。Reader A123 𠮷🙂 ".repeat(35)
        val source = ("开篇\n目录\n$long\n\n[IMG:fixture|50|45]\n落款\n").repeat(3)
        var pages: ReaderPages? = null
        lateinit var measurer: TextMeasurer
        compose.setContent {
            val result = rememberChapterPages(source, 292, 228, style, 52, false, paragraphSpacingDp = 8f)
            measurer = rememberTextMeasurer()
            SideEffect { pages = result as? ReaderPages }
        }
        compose.waitUntil(20_000) { compose.waitForIdle(); pages != null }
        compose.runOnIdle {
            val ready = requireNotNull(pages)
            assertEquals(source, ready.joinToString(""))
            assertTrue(ready.slices.any { it.endsMidParagraph })
            assertTrue(ready.slices.any { it.blocks.any { block -> block.beforePx == 11 } })
            for ((i, slice) in ready.slices.withIndex()) {
                assertFalse(slice.text.startsWith('\n'))
                val tail = slice.blocks.last()
                assertEquals(tail.endChar < tail.text.length, slice.endsMidParagraph)
                if (slice.endsMidParagraph) {
                    val next = ready.slices[i + 1].blocks.first()
                    assertSame(tail.text, next.text)
                    assertEquals(tail.endChar, next.firstChar)
                    assertEquals(tail.topPx + tail.heightPx, next.topPx)
                }
                assertTrue(measuredReaderPageHeight(ready, i, measurer, style, 292) <= if (i == 0) 176 else 228)
            }
        }
    }

    @Test fun visibleSecondPageKeepsTheFullParagraphLayoutAndSelectsOnlyItsVisibleWord() {
        val source = (1..160).joinToString(" ") { "river$it water$it" }
        var second: ReaderPageSlice? = null
        var selected: ReaderTextSelection? = null
        val paper = NovelPaper(Color.White, null, 0f, 0f, null, null, false)
        compose.setContent {
            val pages = rememberChapterPages(source, 292, 228, style, 0, false)
            val slice = (pages as? ReaderPages)?.slices?.getOrNull(1)
            if (slice != null) {
                Box(Modifier.requiredSize(324.dp, 260.dp)) {
                    RenderSinglePage(1, slice.text, null, paper, 292f, 228f, {}, style, 16,
                        pageOffset = slice.startOffset, onSelect = { selected = it }, pages = pages)
                }
                SideEffect { second = slice }
            }
        }
        compose.waitUntil(20_000) { compose.waitForIdle(); second != null }
        val slice = requireNotNull(second)
        val window = slice.blocks.single()
        assertTrue(slice.endsMidParagraph && window.topPx > 0)
        val body = compose.onNodeWithText(slice.text)
        val layouts = mutableListOf<TextLayoutResult>()
        body.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val actual = layouts.single()
        assertEquals(source, actual.layoutInput.text.text)
        assertEquals(window.topPx, actual.getLineTop(actual.getLineForOffset(slice.startOffset)).roundToInt())
        val token = source.indexOf("water", slice.startOffset) + 2
        val point = actual.getBoundingBox(token).center - Offset(0f, window.topPx.toFloat())
        body.performTouchInput { down(point); advanceEventTime(900); up() }
        compose.waitForIdle()
        val hit = requireNotNull(selected)
        assertTrue(token in (hit.sourceOffset + hit.start) until (hit.sourceOffset + hit.end))
        assertTrue(hit.sourceOffset + hit.start >= slice.startOffset)
    }

    @Test fun scrollAndPagedParagraphsChargeTheSameGapEvenForZeroAndImageBoundaries() {
        val source = "甲乙\n第二行\n第三行\n[IMG:x|10|20]\n落款"
        val layout = prepareChapterLayout(Chapter(bookId = 1, chapterOrder = 0, title = "序",
            content = source), false, true)
        val heights = mutableMapOf<Int, Int>()
        compose.setContent {
            val density = LocalDensity.current
            val resolver = LocalFontFamilyResolver.current
            val measurer = rememberTextMeasurer()
            val line = measurer.measure("甲乙", style, constraints = Constraints(maxWidth = 300)).size.height
            for (gap in listOf(0, 1, 8, 13, 24)) {
                val chapter = buildContinuousChapter(0, layout, null, 300, density, resolver, style, gap.toFloat())
                SideEffect {
                    assertEquals(source, chapter.blocks.joinToString("") { it.raw.raw })
                    assertEquals(2, chapter.blocks.count { it.afterPx == 11 })
                    assertEquals(1, chapter.blocks.count { it.raw is NovelInlineImages.InlineBlock.Image })
                    heights[gap] = chapter.blocks.sumOf { it.heightPx } - line * 4 - 20 - 22
                }
            }
        }
        compose.waitForIdle()
        assertEquals(mapOf(0 to 0, 1 to 2, 8 to 16, 13 to 26, 24 to 48), heights)
    }
}
