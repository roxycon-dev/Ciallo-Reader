package com.example.comments

import org.junit.Assert.*
import org.junit.Test

class CommentMatcherTest {
    @Test fun metadataSeparatesFileTagsAuthorAndScriptAwareQueries() {
        val raw = "【玄幻】[精校]《詭秘之主：小丑》 作者：愛潛水的烏賊.EPUB"
        val meta = CommentMatcher.extractBookMetadata(raw, "未知作者")
        assertEquals("詭秘之主：小丑", meta.cleanTitle)
        assertEquals("诡秘之主", meta.coreTitle)
        assertEquals("小丑", meta.subtitle)
        assertFalse(meta.isBracketed)
        assertEquals("愛潛水的烏賊", meta.author)
        assertEquals(listOf("诡秘之主：小丑", "詭秘之主：小丑", "诡秘之主"), CommentMatcher.searchQueries(raw))
        val book = CommentRemoteBook("qidian", "起点", "1", "诡秘之主：小丑", "爱潜水的乌贼")
        val match = CommentMatcher.rankBooks(raw, "未知", listOf(book)).single()
        assertEquals(setOf(CommentMatcher.MatchSignal.TITLE_EXACT, CommentMatcher.MatchSignal.AUTHOR_EXACT), match.signals)
        assertEquals(1.0, match.score, 0.0)
    }

    @Test fun embeddedNamesDoNotConsumeVolumeOrSubtitleText() {
        for (suffix in listOf(" 作者：刘慈欣", "_刘慈欣", " - 刘慈欣 著", "（刘慈欣著）", " by 刘慈欣", " - 刘慈欣")) {
            val meta = CommentMatcher.extractBookMetadata("三体$suffix.AZW3", "佚名")
            assertEquals(suffix, "刘慈欣", meta.author)
            assertEquals(suffix, "三体", meta.cleanTitle)
        }
        for (ext in listOf("txt", "EPUB", "mobi", "pdf", "FB2", "umd", "cbz", "cbr")) {
            assertEquals("三体", CommentMatcher.cleanSearchTitle("【完结】《三体》无删减（1-1648章）.$ext"))
        }
        for (title in listOf("三体 - 黑暗森林", "三体_第二部", "三体_精校版", "三体 - 死神永生")) {
            assertEquals(title, "", CommentMatcher.extractBookMetadata(title).author)
        }
    }

    @Test fun authorTokensHandleAliasesRolesAndNationalities() {
        assertEquals(1.0, CommentMatcher.authorSimilarity("作者：劉慈欣（大刘）", "〔法〕雨果、刘慈欣 著")!!, 0.0)
        assertEquals(1.0, CommentMatcher.authorSimilarity("大刘", "刘慈欣（大劉）")!!, 0.0)
        assertEquals(1.0, CommentMatcher.authorSimilarity("日·东野圭吾", "[日] 東野圭吾 / 张三译")!!, 0.0)
        assertEquals(1.0, CommentMatcher.authorSimilarity("【英】J·K 罗琳", "(美)J K 罗琳 编著")!!, 0.0)
        assertEquals(.90, CommentMatcher.authorSimilarity("刘慈欣", "刘慈欣甲")!!, 0.0)
        assertNull(CommentMatcher.authorSimilarity("不詳", "甲"))
        assertNull(CommentMatcher.authorSimilarity("乙", "N/A"))
    }

    @Test fun coreMatchesAreConservativeAboutSeriesAndDerivatives() {
        fun match(local: String, title: String) = CommentMatcher.rankBooks(local, "",
            listOf(CommentRemoteBook("p", "P", "1", title))).single()
        val core = match("三体：黑暗森林", "三体")
        assertEquals(.94, core.titleScore, 0.0)
        assertTrue(CommentMatcher.MatchSignal.TITLE_CORE_EXACT in core.signals)
        for (suffix in listOf("2", "二", " II", "Ⅲ", "第二部", "第2部", "续", "续集", "前传", "外传", "后传", "之仙界篇")) {
            val other = match("凡人修仙传", "凡人修仙传$suffix")
            assertTrue(suffix, CommentMatcher.MatchSignal.SEQUEL_MISMATCH in other.signals)
            assertTrue(other.score <= .55)
        }
        for (title in listOf("1984", "零")) assertNull(CommentMatcher.extractBookMetadata(title).sequelToken)
        for (title in listOf("[诡秘之主]", "从诡秘之主开始冒险", "诡秘之主（同人）")) {
            val other = match("诡秘之主", title)
            assertTrue(title, CommentMatcher.MatchSignal.FANFIC_PENALTY in other.signals)
            assertTrue(other.score <= .70)
        }
        for (marker in listOf("导读", "解读", "漫画版", "有声", "设定集", "剧本", "攻略")) {
            val other = match("诡秘之主", "诡秘之主（$marker）")
            assertTrue(marker, CommentMatcher.MatchSignal.EDITION_PENALTY in other.signals)
            assertEquals(.60, other.score, .0001)
        }
    }

    @Test fun catalogueSamplingIgnoresFrontMatterAndConflictingNumberedNames() {
        fun remote(names: List<String>) = names.mapIndexed { i, name -> CommentRemoteChapter(i.toString(), name, i) }
        val intro = listOf("封面", "版权信息", "目录", "序", "楔子", "引子", "作者的话", "作品相关")
        val local = intro + (1..20).map { "第${it}章 夜雨$it" }
        val shifted = remote(listOf("序章", "简介") + (1..20).map { "第${it + 2}章 夜雨$it" })
        val conflict = remote((1..20).map { "第${it}章 晨光$it" })
        assertNull(CommentMatcher.tocSimilarity(intro, emptyList()))
        assertEquals(0.0, CommentMatcher.tocSimilarity(local, emptyList())!!, 0.0)
        assertTrue(CommentMatcher.tocSimilarity(local, shifted)!! >= .90)
        assertEquals(0.0, CommentMatcher.tocSimilarity(local, conflict)!!, 0.0)
        val base = CommentMatcher.BookMatch(CommentRemoteBook("p", "P", "1", "三体"), .95)
        val verified = CommentMatcher.run { base.withCatalogue(local, shifted) }
        val rejected = CommentMatcher.run { base.withCatalogue(local, conflict) }
        assertTrue(CommentMatcher.MatchSignal.TOC_VERIFIED in verified.signals)
        assertTrue(CommentMatcher.MatchSignal.TOC_CONFLICT in rejected.signals)
        assertTrue(verified.score > base.score && rejected.score < .70)
    }

    @Test fun discoveryPenalizesABracketedRemoteTitleWhenTheLocalTitleIsUnbracketed() {
        for (title in listOf("[全职高手]", "［全职高手］", "【全职高手】")) {
            val fanfic = CommentRemoteBook("jjwxc", "晋江", "1", "  $title ", "阿青")
            assertTrue(CommentMatcher.discoveryScore("全职高手", "", fanfic) < .85)
            assertTrue(CommentMatcher.discoveryScore(" $title ", "", fanfic) >= .85)
        }
    }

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
        assertEquals(mapOf("第十二章 再会" to 12, "第12章" to 12, "第一节" to 1, "Chapter 12" to 12, "１２．再会" to 12,
            "第一百零二回" to 102, "第二〇三話" to 203, "第一萬二千三百四十五章" to 12345, "序章" to 0, "Prologue" to 0).also {
            it.forEach { (title, expected) -> assertEquals(title, expected, CommentMatcher.chapterNumber(title)) }
        }.size, 10)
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
        fun loggedIn(options: List<CommentRemoteBook>) = CommentMatcher.chooseBook("剑来", "烽火戏诸侯", options) {
            CommentMatcher.providerPriority(it, weReadLoggedIn = true)
        }
        assertEquals(clean, loggedIn(candidates))
        assertEquals(anotherClean, loggedIn(candidates.reversed()))
        assertEquals(edition, loggedIn(listOf(jjwxc, edition)))
        assertEquals(jjwxc, CommentMatcher.chooseBook("剑来", "烽火戏诸侯", listOf(other, bangumi, jjwxc)))
        assertEquals(bangumi, CommentMatcher.chooseBook("剑来", "烽火戏诸侯", listOf(other, bangumi)))
        assertEquals(jjwxc, CommentMatcher.chooseBook("剑来", "", candidates))
    }

    @Test fun prioritizesAllPublicProvidersForEquallyConfidentMatches() {
        val guest = listOf("qidian", "jjwxc", "zongheng", "ihuaben", "weread", "douban", "wenku8", "17k",
            "bangumi", "tencentcomic", "anilist", "kitsu", "other")
        val loggedIn = listOf("weread") + (guest - "weread")
        for ((priority, logged) in listOf(guest to false, loggedIn to true)) {
            val candidates = priority.map { CommentRemoteBook(it, it, "1", "测试书", "作者") }
            for (index in priority.indices) {
                assertEquals(index, CommentMatcher.providerPriority(priority[index], logged))
                val winner = CommentMatcher.chooseBook("测试书", "作者", candidates.drop(index).reversed()) {
                    CommentMatcher.providerPriority(it, logged)
                }
                assertEquals(priority[index], winner?.providerId)
            }
        }
        assertEquals(4, CommentMatcher.providerPriority("weread"))
    }

    @Test fun priorityOnlyBreaksTiesBetweenConfidentMatches() {
        val qidian = CommentRemoteBook("qidian", "起点", "1", "病隙碎笔", "史铁生")
        val weRead = qidian.copy(providerId = "weread", bookId = "2", author = "另一位作者")
        assertEquals(qidian, CommentMatcher.chooseBook("病隙碎笔", "史铁生", listOf(weRead, qidian)) {
            CommentMatcher.providerPriority(it, true)
        })
        assertNull(CommentMatcher.chooseBook("病隙碎笔", "史铁生", listOf(weRead)))
    }

    @Test fun quoteScoreUsesValidOverlappingRangesOnlyWithinTheSameChapter() {
        assertEquals(1f, CommentMatcher.quoteScore(null, null, "10-20", "14-30", sameChapter = true), 0f)
        assertEquals(1f, CommentMatcher.quoteScore(null, null, "10-20", "20-20", sameChapter = true), 0f)
        assertEquals(0f, CommentMatcher.quoteScore(null, null, "10-20", "14-30"), 0f)
        assertEquals(0f, CommentMatcher.quoteScore(null, null, "10-20", "20-35", sameChapter = true), 0f)
        assertEquals(0f, CommentMatcher.quoteScore(null, null, "20-10", "14-30", sameChapter = true), 0f)
        assertEquals(0f, CommentMatcher.quoteScore(null, null, "10:20", "14-30", sameChapter = true), 0f)
    }

    @Test fun quoteScoreFoldsWidthPunctuationWhitespaceAndChinese() {
        assertEquals(0.95f, CommentMatcher.quoteScore("「ＡＢＣ，長夜……」", "abc 长夜"), 0f)
        assertEquals(0.95f, CommentMatcher.quoteScore("我们", "我們。"), 0f)
        assertEquals(0f, CommentMatcher.quoteScore("……", "。"), 0f)
    }

    @Test fun quoteScoreSupportsContainmentBothWaysAndRejectsShortNoise() {
        val short = "屋外已经看不见月亮"
        val long = "他忽然发现屋外已经看不见月亮了"
        val expected = 0.8f + 0.15f * short.length / long.length
        assertEquals(expected, CommentMatcher.quoteScore(short, long), 0.0001f)
        assertEquals(expected, CommentMatcher.quoteScore(long, short), 0.0001f)
        assertEquals(0f, CommentMatcher.quoteScore("夜里下雨", "已经夜里下雨很久"), 0f)
    }

    @Test fun quoteScoreFindsACommonSubstringAcrossDifferentBoundaries() {
        val shared = "终于听见屋外的脚步声"
        val a = "夜里${shared}响起"
        val b = "刚刚${shared}停了"
        assertEquals(0.6f + 0.2f * shared.length / a.length, CommentMatcher.quoteScore(a, b), 0.0001f)
        assertEquals(0f, CommentMatcher.quoteScore("甲".repeat(401) + shared, "乙".repeat(401) + shared), 0f)
    }

    @Test fun anchoredPillsCountOnlyCommentsWheneverAParagraphHasThem() {
        val sentence = "屋外已经看不见月亮"
        val highlight = ParagraphCommentSummary(null, sentence, 8000, "mark",
            quotes = listOf(QuoteHeat(sentence, 8000)), pillKind = PillKind.HIGHLIGHT)
        val comment = ParagraphCommentSummary(null, sentence, 2, "thought")
        val otherHighlight = ParagraphCommentSummary(null, sentence, 40, "mark-2", pillKind = PillKind.HIGHLIGHT)
        val mixed = CommentMatcher.anchorParagraphs(listOf(sentence), chapter(highlight, comment), false).getValue(0)
        assertEquals(PillKind.COMMENT, mixed.pillKind)
        assertEquals(2, mixed.totalCount)
        assertEquals(listOf(2, 8000), mixed.spans.map { it.count }.sorted())
        val highlights = CommentMatcher.anchorParagraphs(listOf(sentence), chapter(highlight, otherHighlight), false).getValue(0)
        assertEquals(PillKind.HIGHLIGHT, highlights.pillKind)
        assertEquals(8040, highlights.totalCount)
    }

    @Test fun placeholderAuthorsUseTitleOnlyScoring() {
        val book = CommentRemoteBook("qidian", "起点", "1", "诡秘之主", "爱潜水的乌贼")
        val placeholders = listOf("未知作者", "未知", "佚名", "無名", "不詳", "暫無", " UNKNOWN ", "Anonymous",
            "none", "NULL", "N/A", "未知作者 著")
        for (author in placeholders) {
            assertEquals(author, 1.0, CommentMatcher.rankBooks("诡秘之主.txt", author, listOf(book)).single().score, 0.0)
            assertEquals(author, book, CommentMatcher.chooseBook("诡秘之主.txt", author, listOf(book)))
        }
    }

    @Test fun authorlessNovelsPreferExactInlineSourcesOverBookReviewsAndSequels() {
        val qidian = CommentRemoteBook("qidian", "起点", "1", "诡秘之主", "爱潜水的乌贼")
        val bangumi = qidian.copy(providerId = "bangumi", author = "")
        val sequel = qidian.copy(providerId = "weread", title = "诡秘之主2")
        assertEquals(qidian, CommentMatcher.chooseBook("诡秘之主", "未知作者", listOf(bangumi, sequel, qidian)))

        val weread = CommentRemoteBook("weread", "微信读书", "2", "三体全集（全三册）", "刘慈欣")
        val douban = weread.copy(providerId = "douban", title = "三体")
        val review = bangumi.copy(title = "三体")
        assertEquals(weread, CommentMatcher.chooseBook("三体.txt", "未知作者", listOf(review, douban, weread)))
        assertEquals(douban, CommentMatcher.chooseBook("三体.txt", "未知作者", listOf(review, douban)))
        val popularReview = review.copy(bookId = "3", title = "三体全集（全三册）")
        assertEquals(popularReview, CommentMatcher.chooseBook("三体.txt", "未知作者", listOf(popularReview, review)))
    }

    @Test fun authorlessExactTitleCollisionAtThePreferredProviderRequiresAnAuthor() {
        val first = CommentRemoteBook("weread", "微信读书", "1", "三体", "刘慈欣")
        val second = first.copy(bookId = "2", title = "三体（全本）", author = "另一位作者")
        val douban = first.copy(providerId = "douban")
        val candidates = listOf(douban, first, first, second)
        assertNull(CommentMatcher.chooseBook("三体", "未知作者", candidates))
        assertEquals(first, CommentMatcher.chooseBook("三体", "刘慈欣", candidates))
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

    @Test fun fuzzyMatchingUsesNearestWindowAndRejectsUnrelatedText() {
        val text = "前缀。后来他们在月光之下聊天直到天亮。番外"
        val summary = chapter(
            ParagraphCommentSummary(null, "后来他们在月光之下谈话直到天亮", 2),
            ParagraphCommentSummary(null, "完全无关的一段网络小说摘录", 9),
        )
        val result = CommentMatcher.anchorParagraphs(listOf("无关段落", text), summary, false).getValue(1)
        assertEquals(2, result.totalCount)
        assertEquals("后来他们在月光之下聊天直到天亮", text.substring(result.highlightRanges.single()))
        val duplicate = chapter(ParagraphCommentSummary(null, "后来他们在月光之下聊天直到天亮", 8))
        assertEquals(setOf(0), CommentMatcher.anchorParagraphs(listOf(text, text), duplicate, false).keys)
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
        // A wildly different maximum ordinal invalidates every remote index.
        assertEquals(setOf(4), result.keys)
        assertEquals(4, result.getValue(4).totalCount)
        assertEquals(1, result.getValue(4).highlightRanges.size)
    }

    @Test fun nativeUsesTextFirstAndDropsOutOfBoundsOrdinals() {
        val paragraphs = listOf("第一章", "第二段文字")
        val summary = chapter(
            ParagraphCommentSummary(-1, null, 3), ParagraphCommentSummary(2, "第二段文字", 5),
            ParagraphCommentSummary(0, "第二段文字", 1),
        )
        val anchors = CommentMatcher.anchorParagraphs(paragraphs, summary, true, "第一章")
        assertEquals(setOf(1), anchors.keys)
        assertEquals(6, anchors.getValue(1).totalCount)
        assertEquals(listOf(0..4), anchors.getValue(1).highlightRanges)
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
                assertEquals(entries.map { it.copy(anchorConfidence = AnchorConfidence.ORDINAL) }, result.values.flatMap { it.summaries })
            }
        }
    }

    @Test fun normalizesInvisiblesCompatibilityCharactersAndEllipsesAndSplitsAcrossParagraphs() {
        val body = listOf("引子……『Ａ\u200B风，𠮷』", "「明\u200D天」……回家。")
        val quote = QuoteHeat("a风𠮷「明天」...回家", 24, listOf("https://example.com/a"))
        val result = CommentMatcher.anchorParagraphsDetailed(body,
            chapter(ParagraphCommentSummary(null, count = 24, anchorId = "mark", quotes = listOf(quote))), false)
        assertTrue(result.unanchored.isEmpty())
        val first = result.anchored.getValue(0).spans.single()
        val second = result.anchored.getValue(1).spans.single()
        assertEquals("Ａ\u200B风，𠮷", body[0].substring(first.range))
        assertEquals("明\u200D天」……回家", body[1].substring(second.range))
        assertEquals(first.key, second.key)
        assertEquals(quote.avatars, first.avatars)
        assertEquals(quote.count, second.count)
    }

    @Test fun selectsNearestDuplicateAndBreaksTiesByLocalOrder() {
        val body = List(20) { if (it == 1 || it == 9 || it == 11) "重複的句子" else "无关文本" }
        val entry = ParagraphCommentSummary(10, "重复的句子", 8)
        assertEquals(setOf(9), CommentMatcher.anchorParagraphs(body, chapter(entry), false).keys)
        assertEquals(setOf(11), CommentMatcher.anchorParagraphs(body, chapter(entry.copy(paragraphIndex = 13)), false).keys)
    }

    @Test fun paragraphTextUsesFourGramSimilarityWithoutCreatingHighlights() {
        val local = "abcdefghijklmnopqrstuvwxyz"
        val entry = ParagraphCommentSummary(0, count = 7, anchorText = "abcdefghijklmnXpqrstuvwxyz")
        val result = CommentMatcher.anchorParagraphs(listOf("unrelated", local), chapter(entry), false)
        val paragraph = result.getValue(1)
        assertEquals(AnchorKind.PARAGRAPH_TEXT, paragraph.kind)
        assertTrue(paragraph.spans.isEmpty())
        assertTrue(paragraph.highlightRanges.isEmpty())
    }

    @Test fun requiresFivePercentAgreementForOrdinalAndAllowsOneParagraphInShortChapters() {
        val body = List(20) { "正文$it" }
        val a = ParagraphCommentSummary(0, count = 1)
        val b = ParagraphCommentSummary(18, count = 2)
        assertEquals(setOf(0, 18), CommentMatcher.anchorParagraphs(body, chapter(a, b), false).keys)
        val shifted = b.copy(paragraphIndex = 17)
        val rejected = CommentMatcher.anchorParagraphsDetailed(body, chapter(a, shifted), false)
        assertTrue(rejected.anchored.isEmpty())
        assertEquals(listOf(a, shifted), rejected.unanchored)
        assertEquals(AnchorKind.ORDINAL, CommentMatcher.anchorParagraphs(body.take(19), chapter(a, shifted), false)
            .getValue(0).kind)
    }

    @Test fun ranksParagraphAndQuoteHeatStablyAcrossTheChapter() {
        val body = List(20) { "独一无二的原文第${it}段" }
        val counts = listOf(30, 30, 29, 12, 12, 4) + List(14) { 1 }
        val summaries = body.mapIndexed { index, text -> ParagraphCommentSummary(index, text, counts[index]) }
        val result = CommentMatcher.anchorParagraphs(body, chapter(*summaries.reversed().toTypedArray()), false)
        val expected = listOf(CommentHeat.BLAZING, CommentHeat.BLAZING, CommentHeat.BLAZING, CommentHeat.HOT,
            CommentHeat.WARM, CommentHeat.WARM)
        assertEquals(expected, result.values.take(6).map { it.heat })
        assertEquals(expected, result.values.take(6).map { it.spans.single().heat })
    }

    @Test fun matchesSentenceQuoteRejectsWholeParagraphAndLowIouAndMatchesTruncatedLongSentence() {
        val para = "清晨的雾气漫过石板路，远处的钟声缓缓敲响了七下，街角的面包店刚刚推开木门。"
        val sentence = "远处的钟声缓缓敲响了七下"
        // Whole-paragraph comment must NOT leak into a focused sentence
        assertFalse(CommentMatcher.matchesSentenceQuote(para, sentence, paragraphText = para))
        // Different range IoU in same chapter must be rejected
        assertFalse(CommentMatcher.matchesSentenceQuote(
            "街角的面包店刚刚推开木门", sentence, itemRange = "22-34", focusRange = "10-22", sameChapter = true,
        ))
        // High IoU range in same chapter matches
        assertTrue(CommentMatcher.matchesSentenceQuote(
            "远处的钟声缓缓敲响了七下。", sentence, itemRange = "10-23", focusRange = "10-22", sameChapter = true,
        ))
        // Truncated WeRead ~95-char quote prefix matches longer quote
        val longFull = "她收起了眼里所有真真假假的风情不再说话表示成交她就这样留在了水暖村十三岁失学晚上和生母与继父睡在同一张炕上白天去镇里的饭馆端盘子洗碗直到冬天的第一场大雪落下来"
        val longTruncated = longFull.take(90)
        assertTrue(CommentMatcher.matchesSentenceQuote(longTruncated, longFull))
        assertTrue(CommentMatcher.matchesSentenceQuote(longFull, longTruncated))
    }

    @Test fun anchorsFiveParagraphSpanFootnoteSymbolsAndStrictFuzzyExactQuoteOnly() {
        val body = listOf(
            "无关的前言内容。",
            "她收起了眼里所有真真假假的风情，不再说话，表示成交。",
            "采采就这样留在了水暖村。",
            "十三岁。",
            "失学。",
            "晚上和生母与继父睡在一起。",
            "结尾还有一句带着①脚注标记的句子，让人久久难以忘怀。",
            "版本差异测试：在这密封的绿皮车厢里，人经过疲劳和饥渴的煎煮已经变成了一种没有尊严的液体。",
        )
        val fiveParaQuote = "她收起了眼里所有真真假假的风情，不再说话，表示成交。采采就这样留在了水暖村。十三岁。失学。晚上和生母与继父睡在一起。"
        val footnoteQuote = "结尾还有一句带着脚注标记的句子，让人久久难以忘怀。"
        val fuzzyExactOnly = "在这密封的绿皮车厢里，人经过疲劳与饥渴的煎煮已经变成了一种没有尊严的液体。"
        val shortExactOnly = "无关内容"
        val res = CommentMatcher.anchorParagraphsDetailed(
            body,
            chapter(
                ParagraphCommentSummary(null, fiveParaQuote, 117, anchorId = "p5", exactQuoteOnly = true),
                ParagraphCommentSummary(null, footnoteQuote, 50, anchorId = "fn", exactQuoteOnly = true),
                ParagraphCommentSummary(null, fuzzyExactOnly, 896, anchorId = "fz", exactQuoteOnly = true),
                ParagraphCommentSummary(null, shortExactOnly, 99, anchorId = "sh", exactQuoteOnly = true),
            ),
            isNativeSource = false,
        )
        assertEquals(setOf(1, 2, 3, 4, 5, 6, 7), res.anchored.keys)
        assertEquals(listOf("sh"), res.unanchored.map { it.anchorId })
    }

    private fun chapter(vararg paragraphs: ParagraphCommentSummary) =
        ChapterCommentSummary("p", "来源", "b", "c", paragraphSummaries = paragraphs.toList())
}
