package com.example.comments

import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class ProgressiveChapterLoadTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun fastProviderPaintsBeforeSlowAndFailuresAreCoalesced() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = CommentBindingStore(directory.root.resolve("bindings"), dispatcher)
        val sources = listOf("qidian", "zongheng", "jjwxc", "douban").map { testBinding(it) }
        store.saveSet(CommentBindingSet(localBookKey = "book", sources = sources, discoveredAt = 1L))
        val updates = mutableListOf<Pair<Long, ChapterCommentUiBundle>>()
        fun source(id: String, delayMs: Long, fail: Boolean = false) = TestAggregateProvider(id, chapter = { book, chapter ->
            delay(delayMs)
            if (fail) SourceResult.Error(SourceException.NetworkError("offline")) else
                SourceResult.Success(ChapterCommentSummary(id, id, book, chapter, paragraphSummaries =
                    listOf(ParagraphCommentSummary(0, "正文", 8))))
        })
        val repo = NovelCommentRepository(store, CommentCacheStore(directory.root.resolve("cache"), dispatcher = dispatcher),
            listOf(source("qidian", 50), source("jjwxc", 65, true), source("zongheng", 3_000),
                TestAggregateProvider("douban", chapter = { _, _ -> error("review in chapter fan-out") })),
            aggregateEnabled = { true }, networkDispatcher = dispatcher, anchorDispatcher = dispatcher)
        val final = repo.loadChapterSummary("book", "Book", "Author", 0, "Chapter 1 Rain", listOf("正文")) {
            updates += testScheduler.currentTime to it
        }
        assertEquals(50L, updates.first().first)
        assertEquals(setOf("qidian"), updates.first().second.sourceSummaries.keys)
        assertEquals(ProviderStatus.FAILED, final.providerStatus["jjwxc"])
        assertEquals(16, final.paragraphs[0]?.commentCount)
        assertTrue(updates.zipWithNext().all { (a, b) -> b.first - a.first >= 120 })
        assertEquals(updates.map { it.second.revision }.distinct(), updates.map { it.second.revision })
        val warm = mutableListOf<ChapterCommentUiBundle>()
        repo.loadChapterSummary("book", "Book", "Author", 0, "Chapter 1 Rain", listOf("正文")) { warm += it }
        assertEquals(setOf("qidian", "zongheng"), warm.first().sourceSummaries.keys)
        assertEquals(ProviderStatus.LOADING, warm.first().providerStatus["qidian"])
    }

    @Test fun legacyBindingPaintsWhileDiscoveryFindsASiblingAndSkipsReviewNetwork() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = CommentBindingStore(directory.root.resolve("bindings"), dispatcher)
        store.save(testBinding("qidian"))
        val updates = mutableListOf<Pair<Long, ChapterCommentUiBundle>>()
        val qidian = TestAggregateProvider("qidian", chapter = { book, id ->
            delay(50)
            SourceResult.Success(ChapterCommentSummary("qidian", "Qidian", book, id, chapterCommentCount = 1))
        })
        val zongheng = TestAggregateProvider("zongheng", search = { keyword ->
            delay(3_000)
            SourceResult.Success(listOf(CommentRemoteBook("zongheng", "ZH", "2", keyword, "Author")))
        })
        val douban = TestAggregateProvider("douban", chapter = { _, _ -> error("review fetched during chapter") })
        val repo = NovelCommentRepository(store, CommentCacheStore(directory.root.resolve("cache"), dispatcher = dispatcher),
            listOf(qidian, zongheng, douban), autoMatch = { true }, aggregateEnabled = { true },
            networkDispatcher = dispatcher, anchorDispatcher = dispatcher)
        val result = repo.loadChapterSummary("book", "Book", "Author", 0, "Chapter 1 Rain", emptyList()) {
            updates += testScheduler.currentTime to it
        }
        assertEquals(50L, updates.first().first)
        assertEquals(setOf("qidian"), updates.first().second.sourceSummaries.keys)
        assertEquals(setOf("qidian", "zongheng"), result.sourceSummaries.keys)
        assertEquals(setOf("qidian", "zongheng", "douban"), result.bindingSet?.sources?.map { it.providerId }?.toSet())
        assertTrue(checkNotNull(store.getSet("book")).discoveredAt > 0L)
    }

    @Test fun earlyFailureDoesNotThrottleTheFirstUsableSummary() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = CommentBindingStore(directory.root.resolve("bindings"), dispatcher)
        store.saveSet(CommentBindingSet(localBookKey = "book", sources = listOf(testBinding("qidian"), testBinding("zongheng"))))
        val repo = NovelCommentRepository(store, CommentCacheStore(directory.root.resolve("cache"), dispatcher = dispatcher),
            listOf(TestAggregateProvider("qidian", chapter = { _, _ ->
                delay(10)
                SourceResult.Error(SourceException.NetworkError("offline"))
            }), TestAggregateProvider("zongheng", chapter = { book, id ->
                delay(50)
                SourceResult.Success(ChapterCommentSummary("zongheng", "ZH", book, id, chapterCommentCount = 1))
            })), aggregateEnabled = { true }, networkDispatcher = dispatcher, anchorDispatcher = dispatcher)
        val updates = mutableListOf<Pair<Long, ChapterCommentUiBundle>>()
        repo.loadChapterSummary("book", "Book", "Author", 0, "Chapter 1 Rain", emptyList()) {
            updates += testScheduler.currentTime to it
        }
        assertEquals(10L, updates.first().first)
        assertEquals(ProviderStatus.FAILED, updates.first().second.providerStatus["qidian"])
        assertEquals(50L, updates.first { it.second.summary != null }.first)
    }

    @Test fun hardTimeoutDoesNotSuppressFastResult() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = CommentBindingStore(directory.root.resolve("bindings"), dispatcher)
        store.saveSet(CommentBindingSet(localBookKey = "book", sources = listOf(testBinding("qidian"), testBinding("zongheng"))))
        val repo = NovelCommentRepository(store, CommentCacheStore(directory.root.resolve("cache"), dispatcher = dispatcher),
            listOf(TestAggregateProvider("qidian"), TestAggregateProvider("zongheng", chapter = { _, _ ->
                delay(10_000); error("timed out")
            })), aggregateEnabled = { true }, networkDispatcher = dispatcher, anchorDispatcher = dispatcher)
        val result = repo.loadChapterSummary("book", "Book", "Author", 0, "Chapter 1 Rain", emptyList())
        assertEquals(ProviderStatus.TIMEOUT, result.providerStatus["zongheng"])
        assertEquals(ProviderStatus.OK, result.providerStatus["qidian"])
        assertEquals(8_000L, testScheduler.currentTime)
    }
}

internal fun testBinding(id: String) =
    CommentSourceBinding("book", id, id, id + "-book", "Book", "Author", scope = commentSourceScope(id))

internal class TestAggregateProvider(
    override val id: String,
    val search: suspend (String) -> SourceResult<List<CommentRemoteBook>> = { title ->
        SourceResult.Success(emptyList())
    },
    val chapter: suspend (String, String) -> SourceResult<ChapterCommentSummary> = { book, chapterId ->
        SourceResult.Success(ChapterCommentSummary(id, id, book, chapterId, chapterCommentCount = 1))
    },
    val replies: suspend (String, String, String, String?, String?) -> SourceResult<NovelCommentReplyPage> = { _, _, _, _, _ ->
        SourceResult.Success(NovelCommentReplyPage(emptyList()))
    },
) : NovelCommentProvider {
    override val name = id
    override val supportsAutoMatch = true
    override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> =
        search(keyword).let { result ->
            if (result is SourceResult.Success && result.data.isEmpty() && id in setOf("douban", "anilist", "kitsu"))
                SourceResult.Success(listOf(CommentRemoteBook(id, id, id, keyword, "Author")))
            else result
        }
    override suspend fun getChapters(bookId: String) =
        SourceResult.Success(listOf(CommentRemoteChapter(id + "-chapter", "Chapter 1 Rain", 0)))
    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String) = chapter(bookId, chapterId)
    override suspend fun getCommentReplies(bookId: String, chapterId: String, commentId: String,
        paragraphAnchorId: String?, cursor: String?) = replies(bookId, chapterId, commentId, paragraphAnchorId, cursor)
}
