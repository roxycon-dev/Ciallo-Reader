package com.example.data.listening

import org.junit.Assert.*
import org.junit.Test

class SegmentPlannerTest {
    @Test fun coldStartsWithOneFullSentence() {
        val first = "窗前的藤蔓在清晨的风里轻轻摇晃。"
        val segment = planSegment(first + "然后天亮了。", 3, 0, 160, 480, cold = true)
        assertEquals(SpeechSegment(3, 0, first.length, listOf(first.indices)), segment)
    }

    @Test fun coldMergesDialogueAndWarmUsesTheTarget() {
        val text = "好。真的？嗯，我们今天就一起去看看。明天再回家。"
        val cold = planSegment(text, 0, 0, 160, 480, cold = true)
        assertEquals(3, cold.sentences.size)
        assertTrue(countSpeakable(text, cold.start, cold.end) >= 12)
        val warmText = "First. Second. Third."
        val warm = planSegment(warmText, 0, 0, 15, 24, cold = false)
        assertEquals(2, warm.sentences.size)
        assertTrue(warm.end <= 15)
    }

    @Test fun leadingLineBreaksCannotProduceAStuckEmptySegment() {
        val text = "\r\n\nA new scene."
        val segment = planSegment(text, 0, 0, 160, 480, cold = true)
        assertEquals(3, segment.start)
        assertEquals("A new scene.", text.substring(segment.start, segment.end))
        assertEquals(64, com.example.data.spokenSentenceEnd("a".repeat(200), 0, 64))
    }

    @Test fun hardLimitAndParagraphBoundariesPreserveSurrogates() {
        val text = "abcdef😀abcdefghijklmnop\nnext paragraph."
        val segment = planSegment(text, 0, 0, 320, 7, cold = false)
        assertEquals(6, segment.end)
        val emoji = planSegment(text, 0, 7, 320, 8, cold = false)
        assertEquals(6, emoji.start)
        assertFalse(text[emoji.end - 1].isHighSurrogate())
        assertEquals(text.indexOf('\n'), planSegment(text, 0, 0, 320, 64, false).end)
        assertTrue(planSegment(text, 0, text.length, 160, 480, true).sentences.isEmpty())
    }
}
