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
    fun spokenSentenceEndKeepsClosingQuoteAndRespectsShortSentences() {
        val quoted = "她轻轻叹息道：“走吧，天要黑了。”然后转身离开了。"
        val end1 = spokenSentenceEnd(quoted, 0, 480)
        assertEquals("她轻轻叹息道：“走吧，天要黑了。”", quoted.substring(0, end1))

        val tiny = "嗯。他点点头，随后推开了那扇厚重的木门。"
        val tinyEnd = spokenSentenceEnd(tiny, 0, 480)
        assertEquals("嗯。", tiny.substring(0, tinyEnd))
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

    @Test fun sentenceBoundariesKeepPunctuationRunsAndClosingBracketsTogether() {
        val text = "她说：『还没完……』他问：〈真的！？〉 Wait... “Yes!” Next. Done"
        val parts = generateSequence(0) { start ->
            spokenSentenceEnd(text, start, 480).takeIf { it < text.length }
        }.map { start -> text.substring(start, spokenSentenceEnd(text, start, 480)).trim() }.toList()
        assertEquals(listOf("她说：『还没完……』", "他问：〈真的！？〉", "Wait...", "“Yes!”", "Next.", "Done"), parts)
        assertEquals("第一个；", "第一个；第二个\n第三个".let { it.take(spokenSentenceEnd(it, 0, 480)) })
        val quoted = "“还会继续吗！？）》”随后关上了门。"
        assertEquals("“还会继续吗！？）》”", quoted.take(spokenSentenceEnd(quoted, 0, 480)))
        val lines = "First line\n\"Second line.\""
        assertEquals("First line\n", lines.take(spokenSentenceEnd(lines, 0, 480)))
    }

    @Test fun longSentencesPreferClausePunctuationAndRespectTheHardLimit() {
        val first = "漫".repeat(54) + "——"
        val text = first + "长".repeat(38)
        assertEquals(first.length, spokenSentenceEnd(text, 0, 480))
        val supplementary = "一".repeat(71) + "𠀀" + "二".repeat(20)
        assertEquals(71, spokenSentenceEnd(supplementary, 0, 480))
        val english = "Small words before supercalifragilisticexpialidocious then continue"
        assertEquals("Small words before ", english.take(spokenSentenceEnd(english, 0, 28)))
        val longWord = "supercalifragilisticexpialidocious"
        assertEquals(longWord.length, spokenSentenceEnd(longWord, 0, 480))
        assertEquals(12, spokenSentenceEnd(longWord, 0, 12))
        assertEquals(8, spokenSentenceEnd("mother-in-law has arrived", 0, 8))
    }

    @Test fun clausesMergeShortStubsAndKeepPunctuationWithTheSpokenText() {
        fun parts(text: String) = spokenClauses(text, 0, text.length).map { text.substring(it.start, it.end) }
        assertEquals(listOf("他下意识伸手一摸，", "湿漉漉的，", "黏着指缝，", "像是一滩液体。"),
            parts("他下意识伸手一摸，湿漉漉的，黏着指缝，像是一滩液体。"))
        assertEquals(listOf("我擦，不会尿床了吧？"), parts("我擦，不会尿床了吧？"))
        assertEquals(listOf("“嗯，”她认真地点头。"), parts("“嗯，”她认真地点头。"))
        assertEquals(listOf("“Remember,”", " keep walking——", " until dawn!"), parts("“Remember,” keep walking—— until dawn!"))
        assertEquals(listOf("已经走过那座桥，到了。"), parts("已经走过那座桥，到了。"))
    }

    @Test fun clauseTimingWeightsSpeechAndPunctuation() {
        val text = "一二三四，五六七八九十甲乙！"
        val (first, second) = spokenClauses(text, 0, text.length)
        val clauses = listOf(first, second)
        assertEquals(6, first.weight)
        assertEquals(12, second.weight)
        assertEquals(first, clauses.clauseAt(-1, 1800))
        assertEquals(first, clauses.clauseAt(599, 1800))
        assertEquals(second, clauses.clauseAt(600, 1800))
        assertEquals(second, clauses.clauseAt(1800, 1800))
        assertEquals(first, clauses.clauseAt(600, 0))
    }

    @Test fun clauseOffsetsStayExactAfterAnInlineImage() {
        val text = "　　他伸出右手，[IMG:cover.jpg]然后轻轻敲门。"
        val paragraph = spokenParagraphs(text).single()
        val clause = spokenClauses(paragraph.text, 0, paragraph.text.length)[1]
        val span = spokenParagraphSpan(paragraph, clause.start, clause.end)
        assertEquals("然后轻轻敲门。", text.substring(span.start, span.end))
        assertEquals(clause.start, paragraph.speechOffset(span.start))
    }
}
