package com.example.comments

import org.junit.Assert.*
import org.junit.Test

class CommentMatcherTest {
    @Test fun stripsComicStatusSuffixesAndPreservesTheSearchTitleScript() {
        val clean = "被追放的转生重骑士用游戏知识开无双"
        val tagged = "$clean 連載中"
        assertEquals(clean, CommentMatcher.normalizeBookTitle(tagged))
        assertEquals(clean, CommentMatcher.cleanSearchTitle(tagged))
        assertEquals("轉生  重騎士", CommentMatcher.cleanSearchTitle("  轉生  重騎士（漫畫） / 連載中 · 無修  "))
        assertEquals("骑士", CommentMatcher.normalizeBookTitle("騎士 已完結精校版 全彩"))
        assertEquals("連載中", CommentMatcher.cleanSearchTitle(" 連載中 "))
        assertEquals("连载中", CommentMatcher.normalizeBookTitle("連載中"))
    }

    @Test fun parsesChapterFormatsAndTraditionalNumerals() {
        val examples = mapOf("第十二章 再会" to 12, "第12章" to 12, "Chapter 12" to 12, "１２．再会" to 12,
            "第一百零二回" to 102, "第二〇三話" to 203, "第一萬二千三百四十五章" to 12345, "序章" to 0, "Prologue" to 0)
        examples.forEach { (title, expected) -> assertEquals(title, expected, CommentMatcher.chapterNumber(title)) }
        assertNull(CommentMatcher.chapterNumber("番外三"))
        assertNull(CommentMatcher.chapterNumber("无编号"))
    }

    @Test fun alignsExactThenNumberThenOffsetsForPrologue() {
        val chapters = listOf(
            CommentRemoteChapter("two", "第2章 開門", 3),
            CommentRemoteChapter("zero", "楔子", 1),
            CommentRemoteChapter("one", "第一章 雨夜", 2),
            CommentRemoteChapter("extra", "番外：归家", 4),
        )
        assertEquals("one", CommentMatcher.alignChapter(0, "Chapter 1 雨夜", chapters)?.chapterId)
        assertEquals("two", CommentMatcher.alignChapter(0, "第２章 夜裡開門", chapters)?.chapterId)
        assertEquals("extra", CommentMatcher.alignChapter(0, "番外 归家", chapters)?.chapterId)
        assertEquals("zero", CommentMatcher.alignChapter(1, "序章", chapters)?.chapterId)
        assertEquals("one", CommentMatcher.alignChapter(0, "未命名", chapters, 1)?.chapterId)
        assertEquals("two", CommentMatcher.alignChapter(0, "Chapter 1 雨夜", chapters, 1)?.chapterId)
        assertEquals("zero", CommentMatcher.alignChapter(1, "", chapters, -1)?.chapterId)
        assertNull(CommentMatcher.alignChapter(0, "", chapters, -1))
        assertNull(CommentMatcher.alignChapter(Int.MAX_VALUE, "", chapters, Int.MAX_VALUE))
    }

    @Test fun alignsMirrorChapterTitlesAfterAnExtraWithAnOuterIndex() {
        val first = CommentRemoteChapter("one", "第一章 八百年后", 1)
        val chapters = listOf(
            CommentRemoteChapter("extra", "直播番外", 0),
            first,
            CommentRemoteChapter("other", "第一章 第1章 八百年后", 2),
        )
        for (title in listOf("1.第1章 八百年后", "2、第一章 八百年后", "2. Chapter 1 八百年后")) {
            assertEquals(title, first, CommentMatcher.alignChapter(0, title, chapters, allowPositionFallback = false))
        }
    }

    @Test fun ranksBookTitleAndAuthorConservatively() {
        val expected = CommentRemoteBook("p", "来源", "1", "風起長安【精校版】", "張三")
        val different = expected.copy(bookId = "2", author = "李四")
        assertEquals("abc", CommentMatcher.normalizeBookTitle("《ＡＢＣ》 全本 精校版"))
        assertEquals(expected, CommentMatcher.chooseBook("风起长安", "张三 著", listOf(different, expected)))
        assertNull(CommentMatcher.chooseBook("风起长安", "", listOf(different, expected)))
        assertNull(CommentMatcher.chooseBook("风起长安", "张三", listOf(different)))
        assertNull(CommentMatcher.chooseBook("风起长安", "张三", listOf(expected.copy(author = ""))))
    }

    @Test fun stripsTrailingPromotionsAndEditionsWhilePreservingBracketedTitles() {
        val examples = mapOf(
            "诡秘之主（同名动画原著）" to "诡秘之主",
            "三体全集（全三册）" to "三体",
            "大奉打更人（王鹤棣、田曦薇主演同名电视剧原著）" to "大奉打更人",
            "道诡异仙（动画《火旺》原著）" to "道诡异仙",
            "剑来（1-54 完结精校版）" to "剑来",
            "敗北女角太多了！(敗犬女主太多了！)" to "败北女角太多了",
            "三體套裝［附錄（上）］【精裝】 (附錄)" to "三体",
            "【三體】 (附錄)" to "三体",
            "【三體（全三冊）】" to "三体全三册",
            "(序章) 三体" to "序章三体",
        )
        examples.forEach { (title, expected) -> assertEquals(title, expected, CommentMatcher.normalizeBookTitle(title)) }
    }

    @Test fun matchingEditionsUseProviderPriorityThenShorterTitleThenSearchRank() {
        val clean = CommentRemoteBook("weread", "微信读书", "1", "剑来", "烽火戏诸侯")
        val edition = clean.copy(bookId = "2", title = "剑来（1-54 完结精校版）", author = "烽火戲諸侯 著")
        val anotherClean = clean.copy(bookId = "3")
        val jjwxc = clean.copy(providerId = "jjwxc")
        val bangumi = clean.copy(providerId = "bangumi")
        val other = clean.copy(providerId = "other")
        val candidates = listOf(other, bangumi, jjwxc, edition, clean, anotherClean)
        assertEquals(clean, CommentMatcher.chooseBook("剑来", "烽火戏诸侯", candidates))
        assertEquals(anotherClean, CommentMatcher.chooseBook("剑来", "烽火戏诸侯", candidates.reversed()))
        assertEquals(edition, CommentMatcher.chooseBook("剑来", "烽火戏诸侯", listOf(jjwxc, edition)))
        assertEquals(jjwxc, CommentMatcher.chooseBook("剑来", "烽火戏诸侯", listOf(other, bangumi, jjwxc)))
        assertEquals(bangumi, CommentMatcher.chooseBook("剑来", "烽火戏诸侯", listOf(other, bangumi)))
        assertNull(CommentMatcher.chooseBook("剑来", "", candidates))
    }

    @Test fun prioritizesAllPublicProvidersForEquallyConfidentMatches() {
        val priority = listOf("weread", "qidian", "jjwxc", "zongheng", "douban", "wenku8", "ihuaben", "17k",
            "bangumi", "tencentcomic", "anilist", "kitsu", "other")
        val candidates = priority.map { CommentRemoteBook(it, it, "1", "测试书", "作者") }
        for (index in priority.indices) {
            val remaining = candidates.drop(index).reversed()
            assertEquals(priority[index], CommentMatcher.chooseBook("测试书", "作者", remaining)?.providerId)
        }
    }

    @Test fun rejectsDisagreementInCloseMatchesAndKeepsFanficBelowThreshold() {
        val original = CommentRemoteBook("weread", "微信读书", "1", "三体全集（全三册）", "刘慈欣")
        val fanfic = original.copy(providerId = "jjwxc", bookId = "2", title = "三体", author = "另一位作者")
        val similarAuthor = fanfic.copy(author = "刘慈欣甲")
        assertEquals(0.78, CommentMatcher.rankBooks("三体", "刘慈欣", listOf(fanfic)).single().score, 0.0)
        assertNull(CommentMatcher.chooseBook("三体", "刘慈欣", listOf(fanfic)))
        assertEquals(original, CommentMatcher.chooseBook("三体", "刘慈欣", listOf(fanfic, original)))
        assertNull(CommentMatcher.chooseBook("三体", "刘慈欣", listOf(original, similarAuthor)))

        val longTitle = "这是一本用于匹配测试的较长的小说标题"
        val exact = original.copy(title = longTitle)
        val nearTitle = original.copy(bookId = "3", title = longTitle + "甲")
        assertNull(CommentMatcher.chooseBook(longTitle, "刘慈欣", listOf(exact, nearTitle)))
    }

    @Test fun paragraphHashMatchesTrimmedTextBeforeIndexAndFallsBackOnMissingHash() {
        val hash = ParagraphCommentSummary(paragraphIndex = 0, quoteText = null, count = 2, paragraphHash = "5d41402a")
        val missing = hash.copy(count = 3, paragraphHash = "00000000")
        val summary = chapter(hash, missing)
        val paragraphs = listOf("序言", "", "  hello\t")
        val result = CommentMatcher.anchorParagraphs(paragraphs, summary, false)
        assertEquals(2, result.getValue(2).totalCount)
        assertEquals(3, result.getValue(0).totalCount)
        val ambiguous = CommentMatcher.anchorParagraphs(listOf("序言", "hello", "hello"), chapter(hash), false)
        assertTrue(ambiguous.isEmpty())
    }

    @Test fun restoresInclusiveUtf16RangesAndAggregatesAnchors() {
        val text = "　她說：「風 起，𠮷星到了！」 然後轉身。"
        val summary = chapter(
            ParagraphCommentSummary(null, "风起𠮷星到了", 3, "quote"),
            ParagraphCommentSummary(null, "然后转身", 4, "another"),
        )
        val anchored = CommentMatcher.anchorParagraphs(listOf("无关段落", text), summary, false)
        val paragraph = anchored.getValue(1)
        assertEquals(7, paragraph.totalCount)
        assertEquals(listOf("quote", "another"), paragraph.summaries.map { it.anchorId })
        assertEquals(listOf("風 起，𠮷星到了", "然後轉身"), paragraph.highlightRanges.map(text::substring))
        val compatibility = "他说 ＡＢＣ café。"
        val range = CommentMatcher.anchorParagraphs(listOf(compatibility),
            chapter(ParagraphCommentSummary(null, "abc cafe\u0301", 1)), false).getValue(0).highlightRanges.single()
        assertEquals("ＡＢＣ café", compatibility.substring(range))
    }

    @Test fun fuzzyMatchingUsesNearestWindowAndRejectsUnrelatedOrAmbiguousText() {
        val text = "前缀。后来他们在月光之下聊天直到天亮。番外"
        val summary = chapter(
            ParagraphCommentSummary(null, "后来他们在月光之下谈话直到天亮", 2),
            ParagraphCommentSummary(null, "完全无关的一段网络小说摘录", 9),
        )
        val result = CommentMatcher.anchorParagraphs(listOf("无关段落", text), summary, false).getValue(1)
        assertEquals(2, result.totalCount)
        assertEquals("后来他们在月光之下聊天直到天亮", text.substring(result.highlightRanges.single()))
        val duplicate = chapter(ParagraphCommentSummary(null, "后来他们在月光之下聊天直到天亮", 8))
        assertTrue(CommentMatcher.anchorParagraphs(listOf(text, text), duplicate, false).isEmpty())
    }

    @Test fun crossSourcePrefersTextAndSkipsDuplicateHeadingAndBlankLines() {
        val summary = chapter(
            ParagraphCommentSummary(0, null, 2),
            ParagraphCommentSummary(0, "这是第二个自然段的正文", 4),
            ParagraphCommentSummary(0, null, 3, hotPreview = "这是第二个自然段的正文"),
            ParagraphCommentSummary(99, null, 5),
        )
        val paragraphs = listOf(" ", "第一章：再会", "  ", "第一个自然段", "这是第二个自然段的正文。")
        val result = CommentMatcher.anchorParagraphs(paragraphs, summary, false, "第1章 再会")
        assertEquals(setOf(3, 4), result.keys)
        assertEquals(2, result.getValue(3).totalCount)
        assertEquals(7, result.getValue(4).totalCount)
        assertEquals(1, result.getValue(4).highlightRanges.size)
    }

    @Test fun nativeUsesItsIndicesAndDropsOutOfBoundsEntries() {
        val paragraphs = listOf("第一章", "第二段文字")
        val summary = chapter(
            ParagraphCommentSummary(-1, null, 3), ParagraphCommentSummary(2, "第二段文字", 5),
            ParagraphCommentSummary(0, "第二段文字", 1),
        )
        val anchors = CommentMatcher.anchorParagraphs(paragraphs, summary, true, "第一章")
        assertEquals(setOf(0), anchors.keys)
        assertEquals(1, anchors.getValue(0).totalCount)
        assertTrue(anchors.getValue(0).highlightRanges.isEmpty())
    }

    @Test fun qidianBodyIndicesAnchorWithOrWithoutARepeatedTitleInNativeAndLocalChapters() {
        val title = "第一章 雨"
        val paragraphs = listOf("这一章下起了雨", "窗前站着一位读者", "他翻开手中的书")
        val entries = (0..2).map { ParagraphCommentSummary(it, null, it + 2, (it + 1).toString()) }
        val summary = chapter(*entries.toTypedArray()).copy(providerId = "qidian")
        for (native in listOf(true, false)) {
            for (prefix in listOf(emptyList(), listOf(title))) {
                val result = CommentMatcher.anchorParagraphs(prefix + paragraphs, summary, native, title)
                assertEquals((prefix.size until prefix.size + 3).toList(), result.keys.toList())
                assertEquals(entries, result.values.flatMap { it.summaries })
            }
        }
    }

    private fun chapter(vararg paragraphs: ParagraphCommentSummary) =
        ChapterCommentSummary("p", "来源", "b", "c", paragraphSummaries = paragraphs.toList())
}
