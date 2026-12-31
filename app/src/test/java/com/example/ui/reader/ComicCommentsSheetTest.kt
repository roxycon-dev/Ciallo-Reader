package com.example.ui.reader

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.comments.ChapterCommentSummary
import com.example.comments.ChapterCommentUiBundle
import com.example.comments.CommentBindingStore
import com.example.comments.CommentCacheStore
import com.example.comments.CommentRemoteBook
import com.example.comments.CommentRemoteChapter
import com.example.comments.CommentSourceBinding
import com.example.comments.NovelCommentItem
import com.example.comments.NovelCommentPage
import com.example.comments.NovelCommentProvider
import com.example.comments.NovelCommentRepository
import com.example.source.SourceResult
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.wenku.LocalWenkuDecorativeMotion
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN-w360dp-h640dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComicCommentsSheetTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val directory = TemporaryFolder()

    @Test fun rendersStandaloneSingleSourceWithoutAggregationAndSwitchesTabs() {
        val bindings = CommentBindingStore(directory.root.resolve("bindings.json"))
        val bangumi = FakeComicProvider("bangumi", "Bangumi")
        val douban = FakeComicProvider("douban", "豆瓣读书")
        val repository = NovelCommentRepository(
            bindings,
            CommentCacheStore(directory.root.resolve("cache.json")),
            listOf(bangumi, douban),
            aggregateEnabled = { true },
        )
        val book = ReaderCommentBook("comic_1", "电锯人", "藤本树", null, null)
        val chapter = ReaderCommentChapter(0, "第1话", "", "ep1")
        val binding = CommentSourceBinding(book.localBookKey, "bangumi", "Bangumi", "b1", "电锯人", "藤本树")
        val summary = ChapterCommentSummary("bangumi", "Bangumi", "b1", "ep1", chapterCommentCount = 2, bookReviewCount = 3)
        val load = ReaderCommentLoad(false).apply {
            comments = ReaderChapterComments(
                ChapterCommentParagraphs(emptyList()),
                ChapterCommentUiBundle(summary = summary, binding = binding, isComic = true),
            )
        }

        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuDecorativeMotion provides false) {
                    ComicCommentsSheet(
                        repository = repository,
                        book = book,
                        chapter = chapter,
                        load = load,
                        onRefresh = {},
                        onBindingChanged = {},
                        onClose = {},
                    )
                }
            }
        }

        compose.onNodeWithText("漫评").assertIsDisplayed()
        compose.onNodeWithText("聚合").assertDoesNotExist()
        compose.onNodeWithText("本话评论").assertIsDisplayed()
        compose.onNodeWithText("全部漫评").assertIsDisplayed()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("本话精彩吐槽").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("本话精彩吐槽").assertIsDisplayed()

        compose.onNodeWithText("全部漫评").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("整部漫画神作").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("整部漫画神作").assertIsDisplayed()
    }

    @Test fun singleSourceSwitcherAndInlineSearchBindOneSource() {
        val bindings = CommentBindingStore(directory.root.resolve("bindings-switch.json"))
        val bangumi = FakeComicProvider("bangumi", "Bangumi")
        val repository = NovelCommentRepository(
            bindings,
            CommentCacheStore(directory.root.resolve("cache-switch.json")),
            listOf(bangumi),
            aggregateEnabled = { true },
        )
        val book = ReaderCommentBook("comic_2", "电锯人", "藤本树", null, null)
        val chapter = ReaderCommentChapter(0, "第1话", "", "ep1")
        val load = ReaderCommentLoad(false).apply {
            comments = ReaderChapterComments(
                ChapterCommentParagraphs(emptyList()),
                ChapterCommentUiBundle(isComic = true),
            )
        }
        var changed = 0

        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuDecorativeMotion provides false) {
                    ComicCommentsSheet(
                        repository = repository,
                        book = book,
                        chapter = chapter,
                        load = load,
                        onRefresh = {},
                        onBindingChanged = { changed++ },
                        onClose = {},
                    )
                }
            }
        }

        compose.waitUntil(5_000) { compose.onAllNodesWithText("搜索绑定").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("搜索绑定").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("电锯人（Bangumi）").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("电锯人（Bangumi）").performClick()
        compose.waitUntil(5_000) { changed == 1 }
        val saved = runBlocking { bindings.getSet(book.localBookKey) }
        assertEquals("bangumi", saved?.activeProviderId)
        assertEquals(1, saved?.sources?.size)
        assertEquals(com.example.comments.CommentBindingMode.SINGLE, saved?.mode)
    }

    @Test fun searchHidesDuplicateProviderRowUsesSimplifiedQueryAndComicEmptyLabel() {
        val bindings = CommentBindingStore(directory.root.resolve("bindings-dup.json"))
        val queries = mutableListOf<String>()
        val bangumi = object : NovelCommentProvider {
            override val id = "bangumi"
            override val name = "Bangumi"
            override val supportsAutoMatch = true
            override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> {
                queries += keyword
                return SourceResult.Success(emptyList())
            }
            override suspend fun getChapters(bookId: String) = SourceResult.Success(emptyList<CommentRemoteChapter>())
        }
        val douban = FakeComicProvider("douban", "豆瓣读书")
        val repository = NovelCommentRepository(
            bindings,
            CommentCacheStore(directory.root.resolve("cache-dup.json")),
            listOf(bangumi, douban),
        )
        val book = ReaderCommentBook("comic_3", "別當歐尼醬了！", "ねことうふ", null, null)
        val chapter = ReaderCommentChapter(0, "第35话", "", "ep35")
        val load = ReaderCommentLoad(false).apply {
            comments = ReaderChapterComments(
                ChapterCommentParagraphs(emptyList()),
                ChapterCommentUiBundle(isComic = true),
            )
        }
        compose.setContent {
            MyApplicationTheme {
                CompositionLocalProvider(LocalWenkuDecorativeMotion provides false) {
                    ComicCommentsSheet(repository, book, chapter, load, {}, {}, {})
                }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("搜索绑定").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("搜索绑定").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("未找到匹配的漫画").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, compose.onAllNodesWithText("Bgm").fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodesWithText("豆瓣").fetchSemanticsNodes().size)
        assertEquals("别当欧尼酱了！", queries.firstOrNull())
    }

    private class FakeComicProvider(
        override val id: String,
        override val name: String,
    ) : NovelCommentProvider {
        override val supportsAutoMatch = true

        override suspend fun searchBooks(keyword: String) = SourceResult.Success(
            listOf(CommentRemoteBook(id, name, "b1", "$keyword（$name）", "藤本树")),
        )

        override suspend fun getChapters(bookId: String) = SourceResult.Success(
            listOf(CommentRemoteChapter("ep1", "第1话", 0)),
        )

        override suspend fun getChapterComments(bookId: String, chapterId: String, cursor: String?) =
            SourceResult.Success(
                NovelCommentPage(
                    items = listOf(
                        NovelCommentItem(
                            id = "c1",
                            author = "读者甲",
                            content = "<b>本话精彩吐槽</b>",
                            likes = 12,
                            providerId = id,
                        ),
                    ),
                    totalCount = 1,
                ),
            )

        override suspend fun getBookReviews(bookId: String, cursor: String?) =
            SourceResult.Success(
                NovelCommentPage(
                    items = listOf(
                        NovelCommentItem(
                            id = "r1",
                            author = "漫迷乙",
                            content = "整部漫画神作",
                            ratingOutOfTen = 9,
                            likes = 88,
                            providerId = id,
                        ),
                    ),
                    totalCount = 1,
                ),
            )
    }
}
