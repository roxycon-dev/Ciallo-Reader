package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TtsCheckpointAndSentenceTest {

    @Test
    fun spokenParagraphsTrimsIndentationAndPreservesExactOffsets() {
        val text = "　　林凡缩了缩脖子，把破烂的亚麻外套裹紧。\n　　下一段。"
        val paragraphs = spokenParagraphs(text)
        assertEquals(2, paragraphs.size)
        val first = paragraphs[0]
        assertEquals("林凡缩了缩脖子，把破烂的亚麻外套裹紧。", first.text)
        assertEquals(first.text, text.substring(first.start, first.end))
        val second = paragraphs[1]
        assertEquals("下一段。", second.text)
        assertEquals(second.text, text.substring(second.start, second.end))
    }

    @Test
    fun spokenSentenceEndSplitsNaturalChineseAndEnglishSentences() {
        val text = "第一句稍微长一点的话。第二句也很清晰！第三句是什么呢？"
        val end1 = spokenSentenceEnd(text, 0, 480)
        assertEquals("第一句稍微长一点的话。", text.substring(0, end1))

        val end2 = spokenSentenceEnd(text, end1, 480)
        assertEquals("第二句也很清晰！", text.substring(end1, end2))

        val end3 = spokenSentenceEnd(text, end2, 480)
        assertEquals("第三句是什么呢？", text.substring(end2, end3))
    }

    @Test
    fun spokenSentenceEndKeepsClosingQuoteAndMergesTinyFragments() {
        val quoted = "她轻轻叹息道：“走吧，天要黑了。”然后转身离开了。"
        val end1 = spokenSentenceEnd(quoted, 0, 480)
        assertEquals("她轻轻叹息道：“走吧，天要黑了。”", quoted.substring(0, end1))

        val tiny = "嗯。他点点头，随后推开了那扇厚重的木门。"
        val tinyEnd = spokenSentenceEnd(tiny, 0, 480)
        // "嗯。" is shorter than MIN_SENTENCE_CHUNK (6), so it merges with the next sentence.
        assertEquals(tiny, tiny.substring(0, tinyEnd))
    }

    @Test
    fun spokenSentenceRangeAndParagraphSpanMapToDocumentCoordinates() {
        val text = "　　外面风很大。林凡缩了缩脖子，把破烂的亚麻外套裹紧。远处传来脚步声。"
        val paragraph = spokenParagraphs(text).single()
        val range = spokenSentenceRange(paragraph.text, paragraph.text.indexOf("把破烂"))
        val span = spokenParagraphSpan(paragraph, range.first, range.last + 1)
        assertEquals("林凡缩了缩脖子，把破烂的亚麻外套裹紧。", span.text)
        assertEquals(span.text, text.substring(span.start, span.end))
        assertTrue(span.start > paragraph.start)
    }

    @Test
    fun spokenSentenceEndFallsBackForLongUnpunctuatedText() {
        val longText = "一".repeat(120)
        val end = spokenSentenceEnd(longText, 0, 50)
        assertEquals(50, end)
    }
}
