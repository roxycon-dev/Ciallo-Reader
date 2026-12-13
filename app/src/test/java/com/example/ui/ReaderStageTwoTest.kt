package com.example.ui

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.Chapter
import com.example.data.ListeningChapter
import com.example.data.ListeningState
import com.example.data.SpokenParagraph
import com.example.ui.reader.NovelInlineImages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderStageTwoTest {
    @get:Rule val compose = createComposeRule()

    @Test fun scrollBlocksMatchSearchTtsAndAnnotationsAcrossTokensAndSurrogatePairs() {
        val token = "[IMG:/illustration/example.png|824|612]"
        val original = "段落甲\r\n第二行😀甲乙\n$token\n书名🙂𠮷\r\n".repeat(6)
        for (width in 1..85) {
            val chunks = chunkForScroll(original, width)
            assertEquals(original, chunks.joinToString(""))
            assertTrue(chunks.all { it.isNotEmpty() && !it.first().isLowSurrogate() && !it.last().isHighSurrogate() })
            assertTrue(chunks.zipWithNext().none { (a, b) -> a.endsWith('\r') && b.startsWith('\n') })
            assertEquals(6, chunks.sumOf { NovelInlineImages.TOKEN_REGEX.findAll(it).count() })
        }
    }

    @Test fun cancelledPreparationNeverPublishesHalfAChapter() {
        val raw = "首行\n正文内容𠮷\n".repeat(15000)
        val chapter = Chapter(bookId = 1, chapterOrder = 0, title = "长章", content = raw)
        var calls = 0
        try {
            prepareChapterLayout(chapter, true, false) { if (++calls == 4) throw CancellationException() }
            fail("Cancelled layout was accepted")
        } catch (_: CancellationException) {
            assertEquals(4, calls)
        }
        for (indent in listOf(true, false)) {
            val layout = prepareChapterLayout(chapter, indent, false)
            assertEquals(formatForReader(raw, indent), layout.chunks.joinToString(""))
            assertTrue(layout.chunks.size >= 3)
            for (position in listOf(0, 3, 100, raw.length - 1))
                assertEquals(position, layout.coordinates.raw(layout.coordinates.display(position)))
            val prefetch = prepareChapterLayout(chapter, indent, true)
            assertEquals(layout.formatted, prefetch.formatted)
            assertTrue(prefetch.chunks.isEmpty())
        }
    }

    @Test fun measurementMemoReusesExactPageTextAndBoundsBothBytesAndCount() {
        val memo = PageHeightMemo()
        var calls = 0
        repeat(120) { i ->
            val text = "page ${i % 4}"
            assertEquals(100 + i % 4, memo.measured(text) { calls++; 100 + i % 4 })
        }
        assertEquals(4, calls)
        repeat(40) { memo.record("unique $it", 100) }
        assertEquals(205, memo.measured("page 0") { 205 })
        repeat(5) { memo.record(('a' + it).toString().repeat(4000), 10) }
        assertEquals(30, memo.measured("a".repeat(4000)) { 30 })
        val large = "大".repeat(4097)
        assertEquals(20, memo.measured(large) { 20 })
        assertEquals(22, memo.measured(large) { 22 })
    }

    @Test fun timerAndBufferingDoNotRecomposeTheReadingSurfaceButAVisibleParagraphDoes() {
        val spoken = listOf(SpokenParagraph("甲", 0, 1), SpokenParagraph("乙", 1, 2))
        val chapter = ListeningChapter("a", "c1", "title", "one", spoken)
        val state = MutableStateFlow(ListeningState(chapter = chapter, playing = true))
        var updates = 0
        var paragraph = -1
        compose.setContent {
            val body by rememberBodyPlayback(state, "a", "c1", true)
            val current = body.paragraph
            SideEffect { updates++; paragraph = current }
        }
        compose.waitForIdle()
        val initial = updates
        repeat(60) { i ->
            compose.runOnIdle { state.value = state.value.copy(timer = i + 1, buffering = "buffer $i") }
            compose.waitForIdle()
        }
        assertEquals(initial, updates)
        assertEquals(0, paragraph)
        compose.runOnIdle { state.value = state.value.copy(paragraph = 1) }
        compose.waitForIdle()
        assertEquals(initial + 1, updates)
        assertEquals(1, paragraph)
        assertEquals(-1, state.value.bodyPlayback("a", "c1", false).paragraph)
        assertNull(state.value.bodyPlayback("other", "c1", true).chapter)
        assertEquals(-1, state.value.bodyPlayback("a", "elsewhere", true).paragraph)
    }
}
