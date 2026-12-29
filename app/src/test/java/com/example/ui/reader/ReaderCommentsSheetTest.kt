package com.example.ui.reader

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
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

    @Test fun tabsSwitchAmongChapterHighlightsAndBookReviewsWithMotionEnabled() {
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
                    ReaderCommentsSheet(repository, book, CommentSheetTarget.Chapter(), load, {}, {}, {}, {})
                }
            }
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

    @Test fun guestQuoteFocusShowsOneHighlightWithItsCountAndOffersWeReadLogin() {
        val quote = "深夜下起了雨"
        val highlight = NovelCommentItem("mark", "", content = quote, quoteText = quote,
            likes = 68882, isHot = true, providerId = "weread", highlightAvatars = listOf(
                "android.resource://android/drawable/ic_menu_gallery",
                "android.resource://android/drawable/ic_menu_camera",
                "android.resource://android/drawable/ic_menu_myplaces",
            ))
        val summary = ChapterCommentSummary("weread", "微信读书", "book", "12",
            paragraphSummaries = listOf(ParagraphCommentSummary(null, quote, 68882, "mark")),
            highlights = listOf(highlight))
        val anchors = CommentMatcher.anchorParagraphs(listOf(quote), summary, false)
        val binding = CommentSourceBinding("local", "weread", "微信读书", "book", "测试书")
        val load = ReaderCommentLoad(false).apply {
            comments = ReaderChapterComments(chapterCommentParagraphs(quote), ChapterCommentUiBundle(summary, anchors, binding))
        }
        val repository = NovelCommentRepository(CommentBindingStore(directory.root.resolve("bindings.json")),
            CommentCacheStore(directory.root.resolve("cache.json")), emptyList())
        val book = ReaderCommentBook("local", "测试书", "", null, null)
        var loginProvider: String? = null
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuReduceMotion provides true) {
                    ReaderCommentsSheet(repository, book, CommentSheetTarget.Paragraph(0, quote, focusQuoteText = quote), load,
                        {}, {}, {}, {}, onLoginProvider = { loginProvider = it })
                }
            }
        }
        waitForResult("登录")
        compose.onNodeWithTag("comment-quote-focus").assertIsDisplayed()
        compose.onAllNodesWithText(quote).assertCountEquals(1)
        compose.onAllNodesWithTag("comment-highlight-avatars", useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodesWithText("6w+").assertCountEquals(1)
        compose.onNodeWithText("6w+").assertIsDisplayed()
        compose.onNodeWithText("登录").performClick()
        assertEquals("weread", loginProvider)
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

    private fun waitForResult(title: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(title).assertIsDisplayed()
    }

}
