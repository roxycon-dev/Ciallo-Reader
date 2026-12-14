package com.example.ui.reader

import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.runner.RunWith
import android.app.Application
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.Chapter
import com.example.ui.paginationChunkRanges
import com.example.ui.prepareChapterLayout
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class SelectionStopsTest {
    @Test fun handlesDoNotSplitSurrogatesAccentsOrJoinedEmoji() {
        for (word in listOf("𠮷", "🙂", "e\u0301", "👩🏾‍💻", "✈️", "\r\n")) {
            val text = "甲" + word + "乙"
            val stops = SelectionStops(text)
            assertEquals(text.lastIndex, stops.next(1))
            assertEquals(1, stops.previous(text.lastIndex))
            for (inside in 2 until text.lastIndex) {
                assertEquals(1, stops.floor(inside))
                assertEquals(text.lastIndex, stops.ceil(inside))
            }
        }
    }

    @Test fun dictionaryNoteAndCardCapsEndAtCompleteCharacters() {
        for (limit in listOf(120, 1_200, 1_600)) {
            for (glyph in listOf("𠮷", "🙂", "e\u0301", "👩🏾‍💻", "✈️", "\r\n")) {
                for (cut in 1 until glyph.length) {
                    val prefix = "甲".repeat(limit - cut)
                    assertEquals(prefix, (prefix + glyph + "尾").readerTextWindow(limit))
                }
                val exact = "甲".repeat(limit - glyph.length) + glyph
                assertEquals(exact, (exact + "尾").readerTextWindow(limit))
            }
        }
        assertEquals("灯", "𠮷灯".readerTextWindow(3, offset = 1))
        assertEquals("", "👩🏾‍💻".readerTextWindow(2))
    }

    @Test fun dragClampsToVisibleTextAndKeepsOneWholeGlyph() {
        val stops = SelectionStops("雨𠮷森")
        assertEquals(0, stops.move(first = true, proposed = -20, fixed = 3))
        assertEquals(1, stops.move(first = true, proposed = 9, fixed = 3))
        assertEquals(3, stops.move(first = false, proposed = 0, fixed = 1))
        assertEquals(4, stops.move(first = false, proposed = 7, fixed = 1))
        assertEquals(0, stops.previous(0))
        assertEquals(4, stops.next(4))
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h780dp-320dpi", application = Application::class)
class ReaderScrollBoundaryTest {
    @get:Rule val compose = createComposeRule()
    private val token = "[IMG:cover|800|1200]"
    private val glyphs = listOf("𠮷", "👩🏾‍💻", "e\u0301", "✈️", "🇨🇳", "\r\n")
    private fun verify(text: String, limit: Int, ranges: List<IntRange>) {
        assertEquals(text, ranges.joinToString("") { text.substring(it.first, it.last + 1) })
        assertTrue(ranges.all { !it.isEmpty() && it.last - it.first < limit + 33 })
        var at = text.indexOf(token)
        while (at >= 0) {
            val containing = ranges.binarySearchBy(at) { it.first }.let { if (it < 0) -it - 2 else it }
            assertTrue(at + token.length <= ranges[containing].last + 1)
            at = text.indexOf(token, at + token.length)
        }
    }

    @Test fun everySplitOfEveryGlyphAtNormalRowAndBesideImages() {
        var cases = 0
        for (glyph in glyphs) for (k in 1 until glyph.length) {
            for (before in listOf("", token)) for (after in listOf("", token)) {
                val offset = 1280 - k
                val raw = before + "甲".repeat(offset - before.length) + glyph + after + "尾"
                val ranges = readerScrollChunkRanges(raw, 1280).toList()
                verify(raw, 1280, ranges)
                val end = ranges.first().last + 1
                assertFalse("$glyph@$k:$end", end in (offset + 1) until (offset + glyph.length))
                cases++
            }
        }
        assertEquals(52, cases)
    }

    @Test fun ordinaryTextRetainsItsPreviousChunkIndicesAndCopiedOffsets() {
        val raw = ("天色渐亮，江岸线沿着薄雾伸远。\n".repeat(64) + token).repeat(361)
        val old = paginationChunkRanges(raw, 1280).toList()
        val fresh = readerScrollChunkRanges(raw, 1280).toList()
        assertEquals(old, fresh)
        verify(raw, 1280, fresh)
    }

    @Test fun largeAndUnusualRunsRemainBoundedAndCancellable() {
        for (raw in listOf("甲".repeat(1_280_000),
            ("甲".repeat(1279) + "👩🏾‍💻" + token + "乙".repeat(1301)).repeat(240),
            "a" + "\u0301".repeat(200_001) + "尾")) {
            var callbacks = 0
            val rows = readerScrollChunkRanges(raw, 1280) { callbacks++ }.toList()
            verify(raw, 1280, rows)
            assertTrue(callbacks in rows.size..(rows.size * 40))
            var cancel = 0
            try {
                readerScrollChunkRanges(raw, 1280) {
                    if (++cancel == 35) throw kotlinx.coroutines.CancellationException("fixture")
                }.toList()
                fail("missing cancellation")
            } catch (_: kotlinx.coroutines.CancellationException) {
                assertEquals(35, cancel)
            }
        }
    }

    @Test fun measuredRowsKeepSpeechImageAndBookmarkOffsetsInOriginalUnits() {
        val text = "甲".repeat(1279) + "e\u0301" + token + "风过👩🏾‍💻山林。\n" + "江河".repeat(860)
        val source = Chapter(bookId = 52, chapterOrder = 0, title = "江上", content = text)
        lateinit var result: ContinuousChapter
        compose.setContent {
            val density = LocalDensity.current
            val resolver = LocalFontFamilyResolver.current
            result = remember {
                buildContinuousChapter(0, prepareChapterLayout(source, false, prefetch = true),
                    null, with(density) { 328.dp.roundToPx() }, density, resolver,
                    TextStyle(fontSize = 18.sp, lineHeight = 28.sp))
            }
        }
        compose.waitForIdle()
        val section = result.section
        val rail = ReaderRail(listOf(section), 0)
        assertEquals(text, result.blocks.joinToString("") { it.raw.raw })
        val image = result.blocks.single { it.raw is NovelInlineImages.InlineBlock.Image }
        assertEquals(text.indexOf(token), image.offset)
        assertTrue(result.blocks.first().text.endsWith("e\u0301"))
        for ((index, row) in result.blocks.withIndex()) {
            val top = section.top(index + 1)
            assertEquals(index, result.blockAt(row.offset))
            assertEquals(row.offset, result.offsetAt(top))
            assertEquals(ReaderRailAnchor(index + 1, 0), rail.anchor(top))
            assertEquals(top, rail.localPixel(section.key(index + 1), 0))
        }
    }
}
