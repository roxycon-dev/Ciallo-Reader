package com.example.ui.reader

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import com.example.comments.*
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.LocalWenkuDecorativeMotion
import com.example.ui.wenku.LocalWenkuReduceMotion
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN-w360dp-h780dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderCommentsSheetTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val directory = TemporaryFolder()

    @Test fun bookEntryDoesNotExposeChapterComments() = verifyEntry(ChapterCommentTab.Book)

    @Test fun chapterEntryDoesNotExposeBookReviews() = verifyEntry(ChapterCommentTab.Chapter)

    @Test fun tabsSwitchAmongChapterHighlightsAndBookReviewsWithMotionEnabled() = verifyEntry(null)

    private fun verifyEntry(initialTab: ChapterCommentTab?) {
        val provider = object : NovelCommentProvider {
            override val id = "weread"
            override val name = "微信读书"
            override val supportsAutoMatch = true
            override suspend fun searchBooks(keyword: String) = SourceResult.Success(emptyList<CommentRemoteBook>())
            override suspend fun getChapters(bookId: String) = SourceResult.Success(emptyList<CommentRemoteChapter>())
            override suspend fun getChapterComments(bookId: String, chapterId: String, cursor: String?) =
                SourceResult.Success(NovelCommentPage(listOf(NovelCommentItem("chapter", "甲", content = "章节留言", providerId = id))))
            override suspend fun getBookReviews(bookId: String, cursor: String?) =
                SourceResult.Success(NovelCommentPage(listOf(NovelCommentItem("review", "乙", content = "全书评论", providerId = id))))
        }
        val repository = NovelCommentRepository(CommentBindingStore(directory.root.resolve("bindings.json")),
            CommentCacheStore(directory.root.resolve("cache.json")), listOf(provider))
        val summary = ChapterCommentSummary(provider.id, provider.name, "book", "chapter",
            chapterCommentCount = 1, bookReviewCount = 1, highlights = listOf(
                NovelCommentItem("highlight", "", content = "这句值得划线", quoteText = "这句值得划线",
                    isHot = true, likes = 2669, providerId = provider.id),
            ))
        val binding = CommentSourceBinding("local", provider.id, provider.name, "book", "测试书")
        val load = ReaderCommentLoad(false).apply {
            comments = ReaderChapterComments(chapterCommentParagraphs("第一段"), ChapterCommentUiBundle(summary, binding = binding))
        }
        val book = ReaderCommentBook("local", "测试书", "", null, null)
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuDecorativeMotion provides true, LocalWenkuReduceMotion provides false) {
                    ReaderCommentsSheet(repository, book, CommentSheetTarget.Chapter(initialTab), load, {}, {}, {}, {})
                }
            }
        }
        if (initialTab != null) {
            val bookEntry = initialTab == ChapterCommentTab.Book
            waitForResult(if (bookEntry) "全书评论" else "章节留言")
            compose.onNodeWithText(if (bookEntry) "章节留言" else "全书评论").assertDoesNotExist()
            compose.onNodeWithText(if (bookEntry) "章评" else "书评", substring = true).assertDoesNotExist()
            return
        }
        waitForResult("章节留言")
        compose.onNodeWithText("章评").assertIsSelected()
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithText("划线").performClick()
            compose.mainClock.advanceTimeBy(64)
            val enteringLeft = compose.onNodeWithText("这句值得划线").getUnclippedBoundsInRoot().left
            compose.mainClock.advanceTimeBy(400)
            val settledLeft = compose.onNodeWithText("这句值得划线").getUnclippedBoundsInRoot().left
            assertTrue(enteringLeft > settledLeft)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.onNodeWithText("划线").assertIsSelected()
        waitForResult("这句值得划线")
        compose.onNodeWithText("2k+").assertIsDisplayed()
        compose.onNodeWithText("微信读书热门划线").assertDoesNotExist()
        compose.onNodeWithText("评论来自微信读书公开接口，仅作只读展示").assertDoesNotExist()
        compose.onNodeWithText("章节留言").assertDoesNotExist()
        compose.onNodeWithText("书评").performClick().assertIsSelected()
        waitForResult("全书评论")
        compose.onNodeWithText("这句值得划线").assertDoesNotExist()
        compose.onNodeWithText("章评").performClick().assertIsSelected()
        waitForResult("章节留言")
        compose.onNodeWithText("微信读书").performClick()
        compose.onNodeWithText("搜索匹配").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "zh-rCN-w360dp-h640dp-160dpi")
    fun guestParagraphShowsLoginWithoutBookReviews() {
        val quote = (1..8).joinToString("\n") { "窗边亮起了一盏灯 $it" }
        val login = CopyOnWriteArrayList<String>()
        val provider = WeReadSheetProvider()
        showParagraph(provider, quote, focusQuote = quote, login = { login += it })
        waitForResult("登录查看想法")
        compose.onNodeWithText("公开书评正文").assertDoesNotExist()
        compose.onNodeWithTag("comment-quote-focus").assertIsDisplayed()
        assertEquals(3, quoteLayout().lineCount)
        compose.onNodeWithTag("comment-quote-toggle", useUnmergedTree = true).assertIsDisplayed()
        compose.onAllNodesWithText(quote).assertCountEquals(1)
        compose.onAllNodesWithTag("comment-highlight-avatars", useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithText("划线 6w+").assertIsDisplayed()
        compose.onNodeWithText("书评").assertDoesNotExist()
        compose.onNodeWithText("登录查看想法").performClick()
        assertEquals(listOf("weread"), login.toList())
        compose.onNodeWithText("全部书评").assertDoesNotExist()
    }

    @Test fun longQuoteClampsToThreeLinesAndTogglesAtMostTwelve() {
        val quote = (1..14).joinToString("\n") { "雨夜第 $it 行。" }
        showParagraph(WeReadSheetProvider(), quote, focusQuote = quote)
        assertEquals(3, quoteLayout().lineCount)
        assertTrue(quoteLayout().hasVisualOverflow)
        compose.onNode(hasText("展开") and hasClickAction()).performClick()
        assertEquals(12, quoteLayout().lineCount)
        compose.onNode(hasText("收起") and hasClickAction()).performClick()
        assertEquals(3, quoteLayout().lineCount)
    }

    @Test fun shortQuoteDoesNotHaveAnExpandToggle() {
        val quote = "晚安。"
        showParagraph(WeReadSheetProvider(), quote)
        assertEquals(1, quoteLayout().lineCount)
        compose.onNodeWithTag("comment-quote-toggle", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("comment-quote-text", useUnmergedTree = true).assertHasNoClickAction()
    }

    @Test
    @Config(qualifiers = "zh-rCN-w360dp-h640dp-160dpi")
    fun loggedInPeekShowsOnlySentenceAndParagraph() {
        val provider = WeReadSheetProvider().apply { loggedIn = true }
        val quote = provider.sentence + "。" + provider.otherSentence
        showParagraph(provider, quote, focusQuote = provider.sentence)
        waitForResult("本句想法")
        compose.onNodeWithText("本句 1").assertIsSelected()
        compose.onNodeWithText("本段 2").assertIsDisplayed()
        compose.onNodeWithText("本章 3").assertDoesNotExist()
        compose.onNodeWithText("本句想法").assertIsDisplayed()
        compose.onNodeWithText("本段 2").performClick().assertIsSelected()
        compose.onNodeWithText("本句 1").assertIsDisplayed()
        compose.onNodeWithText("全章想法").assertDoesNotExist()
        compose.onNodeWithContentDescription("清除划线筛选").performClick()
        compose.onNodeWithText("本句 1").assertDoesNotExist()
        compose.onNodeWithText("本段 2").assertIsSelected()
        waitForResult("本句想法")
    }

    @Test fun emptySentenceScopeSelectsOnlyTheParagraph() {
        val provider = WeReadSheetProvider().apply { loggedIn = true }
        val paragraph = provider.otherSentence
        showParagraph(provider, paragraph, focusQuote = "原句还有没有评论")
        waitForResult("别句想法")
        compose.onNodeWithText("本句 1").assertDoesNotExist()
        compose.onNodeWithText("本段 1").assertIsSelected()
        compose.onNodeWithText("全章想法").assertDoesNotExist()
    }

    @Test fun emptyParagraphNeverFallsBackToChapter() {
        val provider = WeReadSheetProvider().apply { loggedIn = true }
        showParagraph(provider, "山峰正在积雪覆盖", focusQuote = "山峰正在积雪覆盖")
        waitForResult("暂无想法")
        compose.onNodeWithText("全章想法").assertDoesNotExist()
        compose.onNodeWithText("本段 1").assertDoesNotExist()
    }

    @Test fun noThoughtsShowsTheEmptyLabelAndKeepsTheHighlightCount() {
        val provider = WeReadSheetProvider().apply { loggedIn = true; hasThoughts = false }
        showParagraph(provider, provider.sentence)
        waitForResult("暂无想法")
        compose.onNodeWithContentDescription("划线").assertIsDisplayed()
        compose.onNodeWithText("划线 6w+").assertIsDisplayed()
        compose.onNodeWithText("书评").assertDoesNotExist()
    }

    @Test fun expiredWeReadShowsReloginWithoutPublicReviews() {
        val provider = WeReadSheetProvider().apply { loggedIn = true; expired = true }
        val logins = CopyOnWriteArrayList<String>()
        showParagraph(provider, provider.sentence, login = { logins += it })
        waitForResult("重新登录")
        compose.onNodeWithText("公开书评正文").assertDoesNotExist()
        compose.onNodeWithText("登录查看想法").assertDoesNotExist()
        compose.onNodeWithText("重新登录").performClick()
        assertEquals(listOf("weread"), logins.toList())
    }

    @Test fun loginRevisionReloadsTheSameOpenSheetWithThoughts() {
        val provider = WeReadSheetProvider()
        val secrets = sheetSecrets()
        val repo = showParagraph(provider, provider.sentence, focusQuote = provider.sentence, secrets = secrets)
        waitForResult("登录查看想法")
        provider.loggedIn = true
        runBlocking {
            secrets.saveCookies("weread", "wr_vid=7; wr_skey=session")
            repo.invalidateProviderCache("weread")
        }
        waitForResult("本句想法")
        compose.onNodeWithTag("comment-quote-focus").assertIsDisplayed()
        compose.onNodeWithText("本句 1").assertIsSelected()
        compose.onNodeWithText("公开书评正文").assertDoesNotExist()
        compose.onNodeWithText("登录查看想法").assertDoesNotExist()
    }

    @Test fun comicSheetUsesCompactTabsAndOffersOnlyComicProvidersForQuickSwitch() {
        val bangumi = object : NovelCommentProvider {
            override val id = "bangumi"
            override val name = "Bangumi"
            override val supportsAutoMatch = true
            override suspend fun searchBooks(keyword: String) = SourceResult.Success(emptyList<CommentRemoteBook>())
            override suspend fun getChapters(bookId: String) = SourceResult.Success(emptyList<CommentRemoteChapter>())
            override suspend fun getChapterComments(bookId: String, chapterId: String, cursor: String?) =
                SourceResult.Success(NovelCommentPage(listOf(NovelCommentItem("chapter", "甲", content = "漫画章评", providerId = id))))
            override suspend fun getBookReviews(bookId: String, cursor: String?) =
                SourceResult.Success(NovelCommentPage(listOf(NovelCommentItem("work", "乙", content = "漫画作品评论", providerId = id))))
        }
        val repository = NovelCommentRepository(CommentBindingStore(directory.root.resolve("bindings.json")),
            CommentCacheStore(directory.root.resolve("cache.json")), listOf(
                ReviewProvider("weread", "微信读书", "", 0), bangumi, ReviewProvider("douban", "豆瓣读书", "", 0),
            ))
        val summary = ChapterCommentSummary(bangumi.id, bangumi.name, "comic", "chapter", chapterCommentCount = 1,
            bookReviewCount = 1, highlights = listOf(NovelCommentItem("highlight", "", content = "划线", providerId = bangumi.id)))
        val binding = CommentSourceBinding("local", bangumi.id, bangumi.name, "comic", "漫画")
        val load = ReaderCommentLoad(false).apply {
            comments = ReaderChapterComments(ChapterCommentParagraphs(emptyList()), ChapterCommentUiBundle(summary, binding = binding))
        }
        val book = ReaderCommentBook("local", "漫画", "", null, null)
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuDecorativeMotion provides false) {
                    ReaderCommentsSheet(repository, book, CommentSheetTarget.Chapter(), load, {}, {}, {}, {}, isComic = true)
                }
            }
        }
        waitForResult("漫画章评")
        compose.onNodeWithText("章评").assertIsSelected()
        compose.onNodeWithText("评论").performClick().assertIsSelected()
        waitForResult("漫画作品评论")
        compose.onNodeWithText("想法与书评").assertDoesNotExist()
        compose.onNodeWithText("划线").assertDoesNotExist()
        compose.onNodeWithText("书评").assertDoesNotExist()
        compose.onNodeWithText("Bangumi").performClick()
        compose.onNodeWithText("豆瓣读书").assertIsDisplayed()
        compose.onNodeWithText("微信读书").assertDoesNotExist()
        compose.onNodeWithText("搜索匹配").assertIsDisplayed()
    }

    @Test fun comicSheetOffersWebLoginWhenTheBoundSourceRequiresIt() {
        val douban = ReviewProvider("douban", "豆瓣读书", "", 0)
        val repository = NovelCommentRepository(CommentBindingStore(directory.root.resolve("bindings.json")),
            CommentCacheStore(directory.root.resolve("cache.json")), listOf(douban))
        val book = ReaderCommentBook("local", "漫画", "", null, null)
        val binding = CommentSourceBinding(book.localBookKey, douban.id, douban.name, "comic", book.title)
        val load = ReaderCommentLoad(false).apply {
            comments = ReaderChapterComments(ChapterCommentParagraphs(emptyList()),
                ChapterCommentUiBundle(binding = binding, notice = "授权已过期", requiresLogin = true))
        }
        val logins = CopyOnWriteArrayList<String>()
        compose.setContent {
            MyApplicationTheme {
                ReaderCommentsSheet(repository, book, CommentSheetTarget.Chapter(), load, {}, {}, {}, {},
                    onLoginProvider = { logins += it }, isComic = true)
            }
        }
        compose.onNodeWithText("登录").performClick()
        assertEquals(listOf(douban.id), logins.toList())
    }

    @Test fun qidianChapterCommentsShowTheirReaderQuote() {
        assertChapterQuote("qidian", "起点", failFirst = true)
    }

    @Test fun jjwxcChapterCommentsShowTheirReaderQuote() {
        assertChapterQuote("jjwxc", "晋江文学城")
    }

    private fun assertChapterQuote(providerId: String, providerName: String, failFirst: Boolean = false) {
        val quote = "被引用的留言第一行\n被引用的留言第二行\n被引用的留言第三行"
        val upstreamError = "upstream fixture detail"
        val provider = object : NovelCommentProvider {
            override val id = providerId
            override val name = providerName
            override val supportsAutoMatch = true
            override suspend fun searchBooks(keyword: String) = SourceResult.Success(emptyList<CommentRemoteBook>())
            override suspend fun getChapters(bookId: String) = SourceResult.Success(emptyList<CommentRemoteChapter>())
            private var fail = failFirst
            override suspend fun getChapterComments(bookId: String, chapterId: String, cursor: String?): SourceResult<NovelCommentPage> {
                if (fail) {
                    fail = false
                    return SourceResult.Error(SourceException.ParseError(upstreamError))
                }
                return SourceResult.Success(NovelCommentPage(listOf(
                    NovelCommentItem("chapter", "读者", content = "这是我的回复", quoteText = quote, providerId = id),
                )))
            }
        }
        val repository = NovelCommentRepository(CommentBindingStore(directory.root.resolve("bindings.json")),
            CommentCacheStore(directory.root.resolve("cache.json")), listOf(provider))
        val book = ReaderCommentBook("local", "测试书", "", null, null)
        val summary = ChapterCommentSummary(providerId, providerName, "book", "chapter", chapterCommentCount = 1)
        val binding = CommentSourceBinding(book.localBookKey, providerId, providerName, "book", book.title)
        val load = ReaderCommentLoad(false).apply {
            comments = ReaderChapterComments(chapterCommentParagraphs("第一段"), ChapterCommentUiBundle(summary, binding = binding))
        }
        compose.setContent {
            MyApplicationTheme(darkTheme = true) {
                CompositionLocalProvider(LocalWenkuDecorativeMotion provides true, LocalReduceMotion provides true) {
                    ReaderCommentsSheet(repository, book, CommentSheetTarget.Chapter(), load, {}, {}, {}, {})
                }
            }
        }
        if (failFirst) {
            waitForResult("↻")
            compose.onNodeWithText(upstreamError).assertDoesNotExist()
            compose.onNodeWithText("↻").performClick()
        }
        waitForResult("这是我的回复")
        compose.onNodeWithText("章评").assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        val excerpt = compose.onNodeWithText(quote).assertIsDisplayed()
        excerpt.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(2, layouts.single().lineCount)
        assertTrue(excerpt.getUnclippedBoundsInRoot().bottom <= compose.onNodeWithText("这是我的回复").getUnclippedBoundsInRoot().top)
    }

    @Test fun anOverflowingReviewAndItsRepliesExpandAndCollapseWithReducedMotion() {
        val body = (1..8).joinToString("\n") { "书评第 $it 行。" }
        val review = NovelCommentItem("1", "读者", content = body, providerId = "wenku8",
            replies = listOf(NovelCommentReply("reply", "另一位读者", content = "同感")))
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuReduceMotion provides true) {
                    NovelCommentRow(review) { SourceResult.Success(NovelCommentReplyPage(emptyList())) }
                }
            }
        }
        fun lines(): Int {
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(body).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            return layouts.single().lineCount
        }
        assertEquals(5, lines())
        compose.onNodeWithText("展开").performClick()
        assertEquals(8, lines())
        compose.onNodeWithText("收起").performClick()
        assertEquals(5, lines())
        compose.onNodeWithContentDescription("查看回复（1）").performClick()
        compose.onNodeWithText("同感").assertIsDisplayed()
        compose.onNodeWithContentDescription("收起回复").performClick()
        compose.onNodeWithText("同感").assertDoesNotExist()
    }

    @Test fun inlineSourceTapReloadsTheOpenSheetAndMissOpensManualMatchingForThatSource() {
        val pending = CompletableDeferred<Unit>()
        val book = ReaderCommentBook("local", "测试书", "作者", null, null)
        val first = ReviewProvider("weread", "微信读书", "首条书评", 1)
        val second = ReviewProvider("douban", "豆瓣读书", "豆瓣长评", 26693, pending = pending)
        val unmatched = ReviewProvider("bangumi", "Bangumi", "", 0, match = false)
        val bindings = CommentBindingStore(directory.root.resolve("bindings.json"))
        val repository = NovelCommentRepository(bindings, CommentCacheStore(directory.root.resolve("cache.json")),
            listOf(first, second, unmatched))
        runBlocking { repository.saveBinding(CommentSourceBinding(book.localBookKey, first.id, first.name, "book", book.title)) }
        val manual = CopyOnWriteArrayList<String>()
        val state = ReaderCommentState()
        val chapter = ReaderCommentChapter(0, "第一章", "第一段", null)
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuDecorativeMotion provides false) {
                    val load = rememberReaderChapterComments(repository, book, chapter, state, emptyMap())
                    ReaderCommentsSheet(repository, book, CommentSheetTarget.Chapter(), load, {}, state::bindingChanged,
                        { provider -> provider?.let { manual += it } }, {})
                }
            }
        }
        waitForResult("首条书评")
        compose.onNodeWithText("豆瓣读书").assertDoesNotExist()
        val sourcePill = compose.onNode(hasText("微信读书") and hasClickAction() and
            SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
        sourcePill.performClick()
        compose.onNodeWithText("搜索匹配").assertIsDisplayed()
        sourcePill.performClick()
        compose.onNodeWithText("搜索匹配").assertDoesNotExist()
        sourcePill.performClick()
        compose.onNodeWithText("豆瓣读书").performClick()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate),
            useUnmergedTree = true).assertIsDisplayed()
        pending.complete(Unit)
        waitForResult("豆瓣长评")
        compose.onNodeWithText("豆瓣读书").assertIsDisplayed()
        compose.onNodeWithText("2w+").assertIsDisplayed()
        compose.onNodeWithText("书评").assertIsSelected()
        compose.onNodeWithText("搜索匹配").assertDoesNotExist()
        assertTrue(manual.isEmpty())
        assertEquals(second.id, runBlocking { bindings.get(book.localBookKey) }?.providerId)

        compose.onNodeWithText("豆瓣读书").performClick()
        compose.onNodeWithText("Bangumi").performClick()
        compose.waitUntil(5_000) { manual.isNotEmpty() }
        assertEquals(listOf(unmatched.id), manual.toList())
        assertEquals(second.id, runBlocking { bindings.get(book.localBookKey) }?.providerId)
    }

    @Test fun aggregateHeaderAndDetentsShowFiltersAndFilterHidesSourceBadges() {
        val fixture = aggregateSheet(listOf("qidian", "zongheng"))
        waitForResult("qidian 评论 0")
        compose.onNodeWithText("聚合").assertIsDisplayed()
        compose.onAllNodesWithTag("comment-dot-qidian", useUnmergedTree = true).fetchSemanticsNodes().let {
            assertTrue(it.isNotEmpty())
        }
        compose.onNodeWithTag("comment-provider-dropdown").assertIsDisplayed().performClick()
        compose.onNodeWithTag("comment-filter-zongheng").assertIsDisplayed()
        compose.onNodeWithTag("comment-filter-all").performClick()
        compose.onNodeWithTag("comment-detent").performClick()
        compose.onNodeWithTag("comment-provider-filters").assertIsDisplayed()
        compose.onAllNodesWithTag("comment-source-badge-qidian", useUnmergedTree = true).fetchSemanticsNodes().let {
            assertTrue(it.isNotEmpty())
        }
        compose.onNodeWithTag("comment-filter-zongheng").performClick()
        waitForResult("zongheng 评论 0")
        compose.onNodeWithTag("comment-source-badge-zongheng", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("聚合").performClick()
        compose.onNode(hasText("起点") and hasClickAction()).performClick()
        compose.waitUntil(5_000) { runBlocking { fixture.repository.getBindingSet("book")?.mode } == CommentBindingMode.SINGLE }
        waitForResult("起点")
        compose.onNodeWithTag("comment-provider-filters").assertDoesNotExist()
        compose.onNodeWithTag("comment-source-badge-qidian", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun aggregateGuestSeesRealParagraphCommentsAndWeReadLoginChip() {
        val logins = CopyOnWriteArrayList<String>()
        aggregateSheet(listOf("qidian", "weread"), focusQuote = true, login = { logins += it })
        waitForResult("qidian 评论 0")
        compose.onNodeWithTag("login_wall").assertDoesNotExist()
        compose.onNodeWithText("8k+").assertIsDisplayed()
        compose.onAllNodesWithText("8k+").assertCountEquals(1)
        compose.onNodeWithTag("comment-provider-dropdown").performClick()
        compose.onNode(hasContentDescription("登录") and hasAnyAncestor(hasTestTag("comment-filter-weread")),
            useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("comment-filter-weread").performClick()
        assertEquals(listOf("weread"), logins.toList())
    }

    @Test fun aggregateGuestWithOnlyHighlightsNeverSeesBookReviews() {
        val logins = CopyOnWriteArrayList<String>()
        aggregateSheet(listOf("weread", "douban"), login = { logins += it })
        waitForResult("登录查看想法")
        assertEquals(3, quoteLayout().lineCount)
        compose.onNodeWithTag("login_wall").assertIsDisplayed()
        compose.onNodeWithTag("comment-detent").performClick()
        compose.onNodeWithText("weread 书评").assertDoesNotExist()
        compose.onNodeWithText("douban 书评").assertDoesNotExist()
        compose.onNodeWithText("书评").assertDoesNotExist()
        assertTrue(logins.isEmpty())
    }

    @Test fun sourceDrawerLeavesSixDpBetweenWrappedRows() {
        val ids = listOf("qidian", "zongheng", "jjwxc", "ihuaben", "17k", "wenku8", "weread", "douban")
        aggregateSheet(ids)
        compose.onNodeWithText("聚合").performClick()

        val rows = ids.map { id ->
            compose.onNode(hasText(shortCommentProvider(id)) and hasClickAction() and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).getUnclippedBoundsInRoot()
        }.groupBy { it.top }.toSortedMap().values.toList()
        assertTrue(rows.size >= 2)
        for ((upper, lower) in rows.zipWithNext()) {
            val gap = lower.minOf { it.top } - upper.maxOf { it.bottom }
            assertEquals(6f, gap.value, 0.1f)
        }
    }

    @Test fun lateProviderKeepsExpandedQuoteAndVisibleCommentStable() {
        val fixture = aggregateSheet(listOf("qidian", "zongheng"), initial = listOf("qidian"), count = 15)
        waitForResult("qidian 评论 0")
        compose.onNodeWithTag("comment-detent").performClick()
        compose.onNode(hasText("展开") and hasClickAction()).performClick()
        val lines = quoteLayout().lineCount
        assertTrue(lines > 3)
        val list = compose.onNodeWithTag("comment-list")
        list.performScrollToNode(hasText("qidian 评论 11"))
        val top = compose.onNodeWithText("qidian 评论 11").getUnclippedBoundsInRoot().top
        compose.runOnIdle { fixture.update(listOf("qidian", "zongheng")) }
        compose.waitForIdle()
        assertEquals(top.value, compose.onNodeWithText("qidian 评论 11").getUnclippedBoundsInRoot().top.value, 2f)
        list.performScrollToIndex(0)
        assertEquals(lines, quoteLayout().lineCount)
        compose.onNodeWithTag("comment-provider-filters").assertIsDisplayed()
    }

    @Test fun aggregatedBookReviewsMergeSourcesShowBadgesAndUpdateTotal() {
        val ids = listOf("qidian", "douban")
        val sources = ids.map { testBinding(it).copy(providerName = shortCommentProvider(it)) }
        val set = CommentBindingSet(localBookKey = "book", sources = sources, activeProviderId = "qidian", discoveredAt = 1)
        val repository = NovelCommentRepository(
            CommentBindingStore(directory.root.resolve("book-agg-bindings")),
            CommentCacheStore(directory.root.resolve("book-agg-cache")),
            ids.map { id ->
                object : NovelCommentProvider {
                    override val id = id
                    override val name = shortCommentProvider(id)
                    override val supportsAutoMatch = true
                    override suspend fun searchBooks(keyword: String) = SourceResult.Success(emptyList<CommentRemoteBook>())
                    override suspend fun getChapters(bookId: String) = SourceResult.Success(emptyList<CommentRemoteChapter>())
                    override suspend fun getBookReviews(bookId: String, cursor: String?) = SourceResult.Success(
                        NovelCommentPage(
                            listOf(NovelCommentItem("rev-$id", "读者", content = "来自 $id 的书评", providerId = id, likes = 20)),
                            totalCount = if (id == "qidian") 12 else 30,
                        ),
                    )
                }
            },
            aggregateEnabled = { true },
        )
        val summaries = ids.associateWith { ChapterCommentSummary(it, shortCommentProvider(it), "$it-book", "$it-ch", bookReviewCount = 1) }
        val bundle = ChapterCommentUiBundle(summary = summaries["qidian"], binding = set.primaryBinding(),
            bindingSet = set, sourceSummaries = summaries, isAggregated = true)
        val load = ReaderCommentLoad(false).apply { comments = ReaderChapterComments(chapterCommentParagraphs("正文"), bundle) }
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuReduceMotion provides true) {
                    ReaderCommentsSheet(repository, ReaderCommentBook("book", "测试书", "作者", null, null),
                        CommentSheetTarget.Chapter(ChapterCommentTab.Book), load, {}, {}, {}, {})
                }
            }
        }
        waitForResult("来自 qidian 的书评")
        waitForResult("来自 douban 的书评")
        compose.onNodeWithTag("comment-source-badge-qidian", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("comment-source-badge-douban", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("书评 42").assertIsDisplayed()
    }

    @Test fun aggregatedHighlightsMergeAllSourcesSortHotApplyThresholdAndKeepBookHiddenInChapterEntry() {
        val ids = listOf("qidian", "weread")
        val set = CommentBindingSet(localBookKey = "book", sources = ids.map(::testBinding), activeProviderId = "qidian", discoveredAt = 1)
        val qidianSummary = ChapterCommentSummary("qidian", "起点", "qb", "qc", chapterCommentCount = 1,
            highlights = listOf(NovelCommentItem("h-low", "", content = "低热度划线", quoteText = "低热度划线",
                likes = 40, isHot = true, providerId = "qidian")))
        val weReadSummary = ChapterCommentSummary("weread", "微读", "wb", "wc", chapterCommentCount = 0,
            highlights = listOf(NovelCommentItem("h-high", "", content = "高热度划线", quoteText = "高热度划线",
                likes = 600, isHot = true, providerId = "weread")))
        val bundle = ChapterCommentUiBundle(summary = qidianSummary, binding = set.primaryBinding(), bindingSet = set,
            sourceSummaries = mapOf("qidian" to qidianSummary, "weread" to weReadSummary), isAggregated = true)
        val load = ReaderCommentLoad(false).apply { comments = ReaderChapterComments(chapterCommentParagraphs("正文"), bundle) }
        val repository = NovelCommentRepository(CommentBindingStore(directory.root.resolve("hl-bindings")),
            CommentCacheStore(directory.root.resolve("hl-cache")), emptyList(), aggregateEnabled = { true })

        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuReduceMotion provides true) {
                    ReaderCommentsSheet(repository, ReaderCommentBook("book", "测试书", "作者", null, null),
                        CommentSheetTarget.Chapter(ChapterCommentTab.Chapter), load, {}, {}, {}, {}, highlightMinCount = 100)
                }
            }
        }
        compose.onNodeWithText("书评", substring = true).assertDoesNotExist()
        compose.onNodeWithText("划线").performClick().assertIsSelected()
        waitForResult("高热度划线")
        compose.onNodeWithText("低热度划线").assertDoesNotExist()
        compose.onNodeWithTag("comment-quote-source-weread", useUnmergedTree = true).assertIsDisplayed()
    }

    private data class AggregateSheetFixture(
        val repository: NovelCommentRepository, val update: (List<String>) -> Unit,
    )

    private fun aggregateSheet(
        ids: List<String>, initial: List<String> = ids, count: Int = 1, focusQuote: Boolean = false,
        login: (String) -> Unit = {},
    ): AggregateSheetFixture {
        val excerpt = (1..8).joinToString("\n") { "窗边亮起了一盏灯 " + it }
        val sources = ids.map { testBinding(it).copy(providerName = shortCommentProvider(it)) }
        var set = CommentBindingSet(localBookKey = "book", sources = sources, activeProviderId = ids.first(), discoveredAt = 1)
        val repository = NovelCommentRepository(CommentBindingStore(directory.root.resolve("aggregate-bindings")),
            CommentCacheStore(directory.root.resolve("aggregate-cache")),
            ids.map { provider -> object : NovelCommentProvider {
                override val id = provider
                override val name = shortCommentProvider(provider)
                override val supportsAutoMatch = true
                override suspend fun searchBooks(keyword: String) = SourceResult.Success(emptyList<CommentRemoteBook>())
                override suspend fun getChapters(bookId: String) = SourceResult.Success(emptyList<CommentRemoteChapter>())
                override suspend fun getParagraphComments(bookId: String, chapterId: String, paragraphIndex: Int,
                    anchorId: String?, cursor: String?) = SourceResult.Success(NovelCommentPage(List(count) { index ->
                    NovelCommentItem(index.toString(), "读者", content = id + " 评论 " + index, providerId = id,
                        likes = count - index)
                }))
                override suspend fun getBookReviews(bookId: String, cursor: String?) = SourceResult.Success(
                    NovelCommentPage(listOf(NovelCommentItem("review", "读者", content = id + " 书评", providerId = id)),
                        totalCount = if (id == "weread") 5_000 else 1))
            } }, aggregateEnabled = { true })
        val book = ReaderCommentBook("book", "测试书", "作者", null, null)
        val index = chapterCommentParagraphs(excerpt.replace("\n", " "))
        val load = ReaderCommentLoad(false)
        val update: (List<String>) -> Unit = { active ->
            val partials = active.filterNot { it == "douban" }.associateWith { id ->
                val pill = if (id == "weread") PillKind.HIGHLIGHT else PillKind.COMMENT
                val entries = listOf(ParagraphCommentSummary(0, excerpt, if (id == "weread") 8000 else count,
                    anchorId = "1", pillKind = pill))
                val summary = ChapterCommentSummary(id, shortCommentProvider(id), id + "-book", id + "-chapter",
                    chapterCommentCount = if (id == "weread") 0 else count, paragraphSummaries = entries)
                ChapterCommentUiBundle(summary, CommentMatcher.anchorParagraphs(index.paragraphs, summary, false))
            }
            val statuses = ids.associateWith { id ->
                when {
                    id == "weread" -> ProviderStatus.LOGIN
                    id !in active -> ProviderStatus.LOADING
                    else -> ProviderStatus.OK
                }
            }
            load.comments = ReaderChapterComments(index, CommentAggregator.merge(partials, statuses, set, active.size))
        }
        update(initial)
        val target = CommentSheetTarget.Paragraph(0, excerpt, focusQuoteText = excerpt.takeIf { focusQuote })
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuReduceMotion provides true) {
                    val scope = rememberCoroutineScope()
                    ReaderCommentsSheet(repository, book, target, load, {}, onBindingChanged = {
                        scope.launch {
                            set = repository.getBindingSet("book") ?: set
                            update(set.effective(true).map { it.providerId })
                        }
                    }, onMatch = {}, onClose = {}, onLoginProvider = login)
                }
            }
        }
        return AggregateSheetFixture(repository, update)
    }

    private fun quoteLayout(): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag("comment-quote-text", useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single()
    }

    private fun sheetSecrets(): CommentSecretStore {
        val credentials = java.util.concurrent.ConcurrentHashMap<String, String>()
        return CommentSecretStore(credentials::get, { key, value -> credentials[key] = value }, { credentials.remove(it) })
    }

    private fun showParagraph(
        provider: WeReadSheetProvider,
        excerpt: String,
        focusQuote: String? = null,
        secrets: CommentSecretStore = sheetSecrets(),
        login: (String) -> Unit = {},
    ): NovelCommentRepository {
        val book = ReaderCommentBook("local", "测试书", "", null, null)
        val repo = NovelCommentRepository(CommentBindingStore(directory.root.resolve("bindings.json")),
            CommentCacheStore(directory.root.resolve("cache.json")), listOf(provider), secretStore = secrets)
        provider.excerpt = excerpt
        runBlocking {
            repo.saveBinding(CommentSourceBinding(book.localBookKey, provider.id, provider.name, "book", book.title))
            if (provider.loggedIn) secrets.saveCookies("weread", "wr_vid=7; wr_skey=session")
        }
        val state = ReaderCommentState()
        val target = CommentSheetTarget.Paragraph(0, excerpt, focusQuoteText = focusQuote)
        // Keep the fixture's line breaks in the quote card while supplying one local paragraph to anchoring.
        val chapter = ReaderCommentChapter(0, "第一章", excerpt.replace("\n", " "), null)
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuReduceMotion provides true) {
                    val revisions by repo.providerRevisions.collectAsStateWithLifecycle()
                    val load = rememberReaderChapterComments(repo, book, chapter, state, revisions)
                    ReaderCommentsSheet(repo, book, target, load, {}, state::bindingChanged, {}, {}, onLoginProvider = login)
                }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("comment-highlight-avatars", useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty() || provider.loggedIn && !provider.expired && provider.hasThoughts &&
                compose.onAllNodesWithTag("comment-quote-text", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        return repo
    }

    private class WeReadSheetProvider : NovelCommentProvider {
        override val id = "weread"
        override val name = "微信读书"
        @Volatile var loggedIn = false
        var expired = false
        var hasThoughts = true
        var excerpt = ""
        val sentence = "窗边亮起了一盏灯"
        val otherSentence = "深夜忽然下起了大雨"

        override suspend fun searchBooks(keyword: String) = SourceResult.Success(emptyList<CommentRemoteBook>())
        override suspend fun getChapters(bookId: String) =
            SourceResult.Success(listOf(CommentRemoteChapter("12", "第一章", 0)))

        override suspend fun getChapterCommentSummary(bookId: String, chapterId: String): SourceResult<ChapterCommentSummary> {
            val thoughts = if (loggedIn && hasThoughts && !expired) listOf(
                NovelCommentItem("sentence", "甲", content = "本句想法", quoteText = sentence, likes = 6, providerId = id, chapterUid = 12),
                NovelCommentItem("other", "乙", content = "别句想法", quoteText = otherSentence, likes = 2, providerId = id, chapterUid = 12),
                NovelCommentItem("chapter", "丙", content = "全章想法", quoteText = "这句话来自别的段落", likes = 19, providerId = id, chapterUid = 12),
            ) else emptyList()
            val avatars = listOf("android.resource://android/drawable/ic_menu_gallery",
                "android.resource://android/drawable/ic_menu_camera")
            val highlight = NovelCommentItem("book_12_0-40", "", content = excerpt, quoteText = excerpt, likes = 68882,
                isHot = true, providerId = id, highlightAvatars = avatars)
            return SourceResult.Success(ChapterCommentSummary(id, name, bookId, chapterId,
                paragraphSummaries = listOf(ParagraphCommentSummary(null, excerpt, highlight.likes, highlight.id,
                    quotes = listOf(QuoteHeat(excerpt, highlight.likes, avatars)), pillKind = PillKind.HIGHLIGHT, chapterUid = 12)),
                highlights = listOf(highlight), quotedComments = thoughts, bookReviewCount = 6, sessionStale = expired))
        }

        override suspend fun getParagraphComments(bookId: String, chapterId: String, paragraphIndex: Int, anchorId: String?, cursor: String?) =
            SourceResult.Success(NovelCommentPage(emptyList()))

        override suspend fun getBookReviews(bookId: String, cursor: String?) =
            SourceResult.Success(NovelCommentPage(List(6) { index ->
                NovelCommentItem("review-$index", "书评读者 $index",
                    content = if (index == 0) "公开书评正文" else "公开书评 $index", providerId = id)
            }))
    }

    private class ReviewProvider(
        override val id: String, override val name: String, private val review: String, private val count: Int,
        private val pending: CompletableDeferred<Unit>? = null, private val match: Boolean = true,
    ) : NovelCommentProvider {
        override val supportsAutoMatch = true
        override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> {
            pending?.await()
            return SourceResult.Success(if (match) listOf(CommentRemoteBook(id, name, "book", keyword, "作者")) else emptyList())
        }

        override suspend fun getChapters(bookId: String) = SourceResult.Success(listOf(CommentRemoteChapter("chapter", "第一章", 0)))
        override suspend fun getChapterCommentSummary(bookId: String, chapterId: String) =
            SourceResult.Success(ChapterCommentSummary(id, name, bookId, chapterId, bookReviewCount = count))

        override suspend fun getBookReviews(bookId: String, cursor: String?) =
            SourceResult.Success(NovelCommentPage(listOf(NovelCommentItem("review", "读者", content = review, providerId = id))))
    }

    @Test fun identicalSentenceAndParagraphScopesShowOnlyOneChip() {
        val provider = WeReadSheetProvider().apply { loggedIn = true }
        val paragraph = provider.sentence
        showParagraph(provider, paragraph, focusQuote = provider.sentence)
        waitForResult("本句想法")
        compose.onNodeWithText("本句 1").assertIsSelected()
        compose.onNodeWithText("本段 1").assertDoesNotExist()
    }

    @Test fun wholeParagraphQuoteDoesNotLeakIntoFocusedSentenceScope() {
        val para = "清晨的雾气漫过石板路，远处的钟声缓缓敲响了七下，街角的面包店刚刚推开木门。"
        val sentence = "远处的钟声缓缓敲响了七下"
        val provider = object : NovelCommentProvider {
            override val id = "weread"
            override val name = "微信读书"
            override suspend fun searchBooks(keyword: String) = SourceResult.Success(emptyList<CommentRemoteBook>())
            override suspend fun getChapters(bookId: String) = SourceResult.Success(listOf(CommentRemoteChapter("12", "第一章", 0)))
            override suspend fun getChapterCommentSummary(bookId: String, chapterId: String): SourceResult<ChapterCommentSummary> {
                val thoughts = listOf(
                    NovelCommentItem("s1", "甲", content = "精准句评", quoteText = sentence, likes = 8, providerId = id, chapterUid = 12),
                    NovelCommentItem("p1", "乙", content = "整段评论", quoteText = para, likes = 5, providerId = id, chapterUid = 12),
                )
                return SourceResult.Success(ChapterCommentSummary(
                    id, name, bookId, chapterId,
                    paragraphSummaries = listOf(ParagraphCommentSummary(null, sentence, 2, "book_12_10-22",
                        quotes = listOf(QuoteHeat(sentence, 2)), pillKind = PillKind.COMMENT, chapterUid = 12)),
                    quotedComments = thoughts,
                ))
            }
        }
        val secrets = sheetSecrets()
        val repo = NovelCommentRepository(CommentBindingStore(directory.root.resolve("leak-b.json")),
            CommentCacheStore(directory.root.resolve("leak-c.json")), listOf(provider), secretStore = secrets)
        val book = ReaderCommentBook("local", "测试书", "作者", null, null)
        runBlocking {
            secrets.saveCookies("weread", "wr_vid=7; wr_skey=session")
            repo.saveBinding(CommentSourceBinding(book.localBookKey, provider.id, provider.name, "book", book.title))
        }
        val state = ReaderCommentState()
        val target = CommentSheetTarget.Paragraph(0, para, focusQuoteText = sentence)
        val chapter = ReaderCommentChapter(0, "第一章", para, null)
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuReduceMotion provides true) {
                    val revisions by repo.providerRevisions.collectAsStateWithLifecycle()
                    val load = rememberReaderChapterComments(repo, book, chapter, state, revisions)
                    ReaderCommentsSheet(repo, book, target, load, {}, state::bindingChanged, {}, {}, {})
                }
            }
        }
        waitForResult("精准句评")
        compose.onNodeWithText("本句 1").assertIsSelected()
        compose.onNodeWithText("本段 2").assertIsDisplayed()
        compose.onNodeWithText("整段评论").assertDoesNotExist()
        compose.onNodeWithText("本段 2").performClick().assertIsSelected()
        waitForResult("整段评论")
    }

    @Test fun highlightsTabLocatesBothCurrentAndOtherChaptersWithChapterTitlePill() {
        val calls = mutableListOf<Triple<String, String?, Int?>>()
        val provider = object : NovelCommentProvider {
            override val id = "weread"
            override val name = "微信读书"
            override suspend fun searchBooks(keyword: String) = SourceResult.Success(emptyList<CommentRemoteBook>())
            override suspend fun getChapters(bookId: String) = SourceResult.Success(listOf(CommentRemoteChapter("12", "第一章", 0)))
            override suspend fun getChapterCommentSummary(bookId: String, chapterId: String) = SourceResult.Success(
                ChapterCommentSummary(
                    id, name, bookId, chapterId,
                    paragraphSummaries = listOf(
                        ParagraphCommentSummary(null, "本章中出现的这句热门划线内容足够长", 500, "h1",
                            pillKind = PillKind.HIGHLIGHT, chapterUid = 12),
                        ParagraphCommentSummary(null, "另一章出现的这句热门划线内容足够长", 900, "h2",
                            exactQuoteOnly = true, pillKind = PillKind.HIGHLIGHT, chapterUid = 99),
                    ),
                    highlights = listOf(
                        NovelCommentItem("h1", "", content = "本章中出现的这句热门划线内容足够长", quoteText = "本章中出现的这句热门划线内容足够长",
                            likes = 500, isHot = true, providerId = id, chapterUid = 12, chapterTitle = "东山宴 · 一"),
                        NovelCommentItem("h2", "", content = "另一章出现的这句热门划线内容足够长", quoteText = "另一章出现的这句热门划线内容足够长",
                            likes = 900, isHot = true, providerId = id, chapterUid = 99, chapterTitle = "第7章 白莲洞"),
                    ),
                ),
            )
        }
        val repo = NovelCommentRepository(CommentBindingStore(directory.root.resolve("hl-b.json")),
            CommentCacheStore(directory.root.resolve("hl-c.json")), listOf(provider), secretStore = sheetSecrets())
        val book = ReaderCommentBook("local", "盐", "孙频", null, null)
        runBlocking {
            repo.saveBinding(CommentSourceBinding(book.localBookKey, provider.id, provider.name, "book", book.title))
        }
        val state = ReaderCommentState()
        val chapter = ReaderCommentChapter(0, "第一章", "开头一段。本章中出现的这句热门划线内容足够长。", null)
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuReduceMotion provides true) {
                    val revisions by repo.providerRevisions.collectAsStateWithLifecycle()
                    val load = rememberReaderChapterComments(repo, book, chapter, state, revisions)
                    ReaderCommentsSheet(repo, book, CommentSheetTarget.Chapter(ChapterCommentTab.Highlights),
                        load, {}, state::bindingChanged, {}, {}, {}, onLocateQuote = { text, title, paragraph ->
                            calls += Triple(text, title, paragraph)
                        })
                }
            }
        }
        waitForResult("本章热门划线 · 1")
        compose.onNodeWithText("其他章节热门划线 · 1").assertIsDisplayed()
        compose.onNodeWithText("第7章 白莲洞").assertIsDisplayed()
        compose.onNodeWithText("本章中出现的这句热门划线内容足够长").assertIsDisplayed()
        compose.onNodeWithText("仅当前章节支持定位原文").assertDoesNotExist()
        val buttons = compose.onAllNodesWithText("定位").assertCountEquals(2)
        buttons[0].assertIsDisplayed().assertHasClickAction().performClick()
        buttons[1].assertIsDisplayed().assertHasClickAction().performClick()
        compose.runOnIdle {
            assertEquals(listOf(
                Triple("本章中出现的这句热门划线内容足够长", "东山宴 · 一", 0),
                Triple("另一章出现的这句热门划线内容足够长", "第7章 白莲洞", null),
            ), calls)
        }
    }

    private fun waitForResult(title: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(title).assertIsDisplayed()
    }

}
