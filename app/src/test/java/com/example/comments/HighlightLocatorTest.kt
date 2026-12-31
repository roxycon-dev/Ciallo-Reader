package com.example.comments

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HighlightLocatorTest {
    @Test fun chapterNamesWinOverDifferentNumberingAndFrontMatter() {
        val chapters = listOf("封面", "第二章 别处", "道士塔", "正文 第七章：白蓮洞", "東山宴（一）")
        assertEquals(2, HighlightLocator.matchChapterIndex(chapters, "第2章 道士塔"))
        assertEquals(3, HighlightLocator.matchChapterIndex(chapters, "第7章 白莲洞"))
        assertEquals(4, HighlightLocator.matchChapterIndex(chapters, "东山宴 · 一"))
        assertEquals(2, HighlightLocator.matchChapterIndex(chapters, "第十五章 道士塔"))
        assertNull(HighlightLocator.matchChapterIndex(chapters, "第2章 不存在"))
        assertNull(HighlightLocator.matchChapterIndex(chapters, null))
    }

    @Test fun rejectsAmbiguityAndMatchesMinorTitleVariants() {
        val chapters = listOf("第一章 回家", "第二章 回家", "古老的西域传说")
        assertNull(HighlightLocator.matchChapterIndex(chapters, "回家"))
        assertEquals(1, HighlightLocator.matchChapterIndex(chapters, "第2章 回家"))
        assertEquals(2, HighlightLocator.matchChapterIndex(chapters, "古老的西域傳奇"))
    }

    @Test fun exactMatchPreservesRawOffsetsAcrossMarkupFootnotesAndUtf16() {
        val text = "序🌈　ﬃ\n「遠方」①的[12]天，\n 空。"
        val range = HighlightLocator.findQuoteRange(text, "远方的天空")
        assertEquals(text.indexOf("遠")..text.indexOf("空"), range)
        assertEquals(text.indexOf("天"), HighlightLocator.findQuoteOffset(text, "天空"))
    }

    @Test fun exactMatchWinsBeforeFuzzyAndFuzzyPointsAtOriginalStart() {
        val quote = "一位年轻诗人写道那天傍晚他回头看了一眼"
        val text = "前言……\n　一位年輕詩人寫道，那天傍晚他回首看了一眼。"
        assertEquals(text.indexOf("一位"), HighlightLocator.findQuoteOffset(text, quote))
        assertEquals(text.length, HighlightLocator.findQuoteOffset(text + quote, quote))
    }

    @Test fun distinctivePrefixSurvivesChangedEndingAndShortNoiseDoesNotMatch() {
        val text = "前文。那天傍晚，当冒险家装满箱子的一队牛车，开始远行。"
        assertEquals(3, HighlightLocator.findQuoteOffset(text, "那天傍晚当冒险家装满箱子的一队牛车正要启程了"))
        assertNull(HighlightLocator.findQuoteOffset(text, "那天早上"))
        assertNull(HighlightLocator.findQuoteOffset(text, "……①"))
        assertNull(HighlightLocator.findQuoteOffset(text, "那天傍晚我们去了没有人见过的地方"))
    }
}
