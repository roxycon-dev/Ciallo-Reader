package com.example.comments

import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.CoroutineDispatcher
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class CommentAutoMatcherDiscoveryTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun discoveryIsParallelBoundedAndPreservesManualAndExcludedSources() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = CommentBindingStore(directory.root.resolve("bindings"), dispatcher)
        val manual = testBinding("qidian").copy(remoteBookId = "manual", chapterOffset = 3, manual = true)
        store.saveSet(CommentBindingSet(localBookKey = "book", sources = listOf(manual), excludedProviderIds = setOf("ihuaben")))
        val called = mutableListOf<String>()
        var inFlight = 0
        var peak = 0
        val providers = listOf("qidian", "zongheng", "jjwxc", "ihuaben", "17k", "wenku8", "weread", "douban").map { id ->
            TestAggregateProvider(id, search = { title ->
                called += id
                inFlight++
                peak = maxOf(peak, inFlight)
                try {
                    delay(if (id == "zongheng") 5_000L else 100L)
                    if (id == "jjwxc") SourceResult.Error(SourceException.NetworkError("offline"))
                    else SourceResult.Success(listOf(CommentRemoteBook(id, id, id, title, "Author")))
                } finally { inFlight-- }
            })
        }
        val repo = NovelCommentRepository(store, CommentCacheStore(directory.root.resolve("cache"), dispatcher = dispatcher), providers,
            autoMatch = { true }, aggregateEnabled = { true }, networkDispatcher = dispatcher, anchorDispatcher = dispatcher,
            now = { 1 + testScheduler.currentTime })
        val set = repo.discoverAll("book", "Book", "Author")
        assertEquals(setOf("qidian", "17k", "wenku8"), set.chapterScoped().map { it.providerId }.toSet())
        assertEquals("douban", set.sources.single { it.scope == SourceScope.BOOK_REVIEW }.providerId)
        assertEquals(manual, set.sources.first())
        assertFalse(called.contains("qidian"))
        assertFalse(called.contains("ihuaben"))
        assertEquals(4, peak)
        assertEquals(4_000L, testScheduler.currentTime)
        val prior = called.toList()
        assertEquals(set, repo.discoverAll("book", "Book", "Author"))
        assertEquals(prior, called)
    }

    @Test fun legacyComicDiscoveryReturnsOnlyTheNativeBindingWithoutSavingAnAggregate() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = CommentBindingStore(directory.root.resolve("bindings"), dispatcher)
        val repo = NovelCommentRepository(store, CommentCacheStore(directory.root.resolve("cache"), dispatcher = dispatcher),
            listOf("tencentcomic", "anilist", "kitsu", "douban").map(::TestAggregateProvider),
            autoMatch = { true }, aggregateEnabled = { true }, networkDispatcher = dispatcher, anchorDispatcher = dispatcher)
        val native = testBinding("tencentcomic").copy(remoteBookId = "native")
        val set = repo.discoverAll("book", "Book", "Author", isComic = true, native = native)
        assertEquals(listOf(native), set.chapterScoped())
        assertEquals(CommentBindingMode.SINGLE, set.mode)
        assertEquals(listOf(native), set.sources)
        assertNull(store.getSet("book"))
    }

    @Test fun parallelNovelSearchDeduplicatesRanksAndSurvivesTimeoutsAndErrors() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var running = 0
        var peak = 0
        val called = mutableListOf<String>()
        val ids = listOf("qidian", "zongheng", "jjwxc", "ihuaben", "weread", "wenku8", "douban", "bangumi")
        val providers = ids.map { id ->
            TestAggregateProvider(id, search = { query ->
                called += id
                peak = maxOf(++running, peak)
                try {
                    delay(if (id == "qidian") 7000L else 100L)
                    val book = CommentRemoteBook(id, id, "same", if (id == "weread") query else "无关", "刘慈欣")
                    if (id == "jjwxc") SourceResult.Error(SourceException.NetworkError("offline"))
                    else SourceResult.Success(listOf(book, book))
                } finally { running-- }
            })
        }
        fun repo(sources: List<NovelCommentProvider>) = NovelCommentRepository(
            CommentBindingStore(directory.root.resolve("bindings"), dispatcher),
            CommentCacheStore(directory.root.resolve("cache"), dispatcher = dispatcher), sources,
            providerEnabled = { it != "douban" }, networkDispatcher = dispatcher, anchorDispatcher = dispatcher)
        val result = repo(providers).searchAllNovelProviders("三体", "", "刘慈欣").commentValue()
        assertEquals(4, peak)
        assertEquals(6000L, testScheduler.currentTime)
        assertEquals(ids.take(6).toSet(), called.toSet())
        assertEquals(4, result.size)
        assertEquals("weread", result.first().book.providerId)
        assertEquals(1.0, result.first().score, 0.0)
        assertTrue(repo(providers.take(1)).searchAllNovelProviders("三体", "", "") is SourceResult.Error)
        assertTrue(repo(listOf(TestAggregateProvider("qidian"))).searchAllNovelProviders("三体", "", "")
            .commentValue().isEmpty())
    }

    @Test fun bothDiscoveryAndStandaloneRetryCoreAndVerifyOnlyTwoCatalogues() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val local = (1..12).map { "第${it}章 雨夜$it" }
        val queries = mutableListOf<String>()
        val fetched = mutableListOf<String>()
        val provider = object : NovelCommentProvider by TestAggregateProvider("qidian") {
            override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> {
                queries += keyword
                val books = if (keyword == "长夜") (1..6).map {
                    CommentRemoteBook(id, name, it.toString(), keyword, "阿青")
                } else listOf(CommentRemoteBook(id, name, "x", "无关", "阿青"))
                return SourceResult.Success(books)
            }
            override suspend fun getChapters(bookId: String): SourceResult<List<CommentRemoteChapter>> {
                fetched += bookId
                return SourceResult.Success(local.mapIndexed { i, chapter ->
                    CommentRemoteChapter(i.toString(), if (bookId == "2") chapter else "第${i + 1}章 花火$i", i)
                })
            }
        }
        for (aggregate in listOf(true, false)) {
            queries.clear()
            fetched.clear()
            val repo = NovelCommentRepository(CommentBindingStore(directory.root.resolve("bindings$aggregate"), dispatcher),
                CommentCacheStore(directory.root.resolve("cache$aggregate"), dispatcher = dispatcher),
                listOf(provider), autoMatch = { true }, aggregateEnabled = { aggregate },
                networkDispatcher = dispatcher, anchorDispatcher = dispatcher)
            val result = if (aggregate) repo.discoverAll("book", "長夜：归途", "阿青", localChapters = local).primaryBinding()
                else repo.loadChapterSummary("book", "長夜：归途", "阿青", 0, local.first(), emptyList(),
                    localChapters = local).binding
            assertEquals(listOf("长夜：归途", "長夜：归途", "长夜"), queries)
            assertEquals(listOf("1", "2"), fetched)
            assertEquals("2", result?.remoteBookId)
        }
    }

    @Test fun authorlessDiscoveryRejectsARivalAuthorWhenThreeProvidersAgree() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = CommentBindingStore(directory.root.resolve("bindings"), dispatcher)
        val authors = mapOf("qidian" to "蝴蝶蓝", "weread" to "蝴蝶藍 著", "douban" to "蝴蝶蓝", "jjwxc" to "阿青")
        val repo = authorDiscoveryRepository(store, dispatcher, authors)

        val set = repo.discoverAll("book", "全职高手", "未知作者")

        assertEquals(setOf("qidian", "weread", "douban"), set.sources.map { it.providerId }.toSet())
    }

    @Test fun savedAndNativeSourcesCanEstablishConsensusAndKeepCandidatesWithoutAnAuthor() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = CommentBindingStore(directory.root.resolve("bindings"), dispatcher)
        val saved = testBinding("qidian").copy(manual = true)
        val native = testBinding("zongheng")
        store.saveSet(CommentBindingSet(localBookKey = "book", sources = listOf(saved)))
        val repo = authorDiscoveryRepository(store, dispatcher, mapOf("weread" to "", "jjwxc" to "Other Author"))

        val set = repo.discoverAll("book", "Book", "", native = native)

        assertEquals(listOf(saved, native), set.sources.take(2))
        assertEquals(setOf("qidian", "zongheng", "weread"), set.sources.map { it.providerId }.toSet())
    }

    @Test fun tiedAuthorsStayTiedWhenOneProviderIsBothSavedAndDiscovered() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = CommentBindingStore(directory.root.resolve("bindings"), dispatcher)
        store.saveSet(CommentBindingSet(localBookKey = "book", sources = listOf(testBinding("qidian")), discoveredAt = 1))
        val authors = mapOf("qidian" to "Author", "weread" to "Author", "zongheng" to "Other Author", "jjwxc" to "Other Author")
        val repo = authorDiscoveryRepository(store, dispatcher, authors)

        val set = repo.discoverAll("book", "Book", "", forceRefresh = true)

        assertEquals(setOf("qidian", "zongheng", "jjwxc"), set.sources.map { it.providerId }.toSet())
    }

    @Test fun scoringSeparatesTitleOnlySuggestionsFromConfirmedAuthorship() {
        val exact = CommentRemoteBook("qidian", "Qidian", "1", "The Mirror", "Author")
        val catalogue = listOf(CommentRemoteChapter("1", "Chapter 1 Rain", 0))
        assertEquals(1.0, CommentMatcher.discoveryScore("The Mirror", "Author", exact,
            listOf("Chapter 1 Rain"), catalogue), .001)
        assertTrue(CommentMatcher.discoveryScore("The Mirrors", "Author", exact,
            listOf("An unrelated first chapter", "Epilogue"), catalogue) in .70..<.85)
        assertTrue(CommentMatcher.discoveryScore("The Mirror", "Someone else", exact) < .70)
    }

    private fun authorDiscoveryRepository(
        store: CommentBindingStore, dispatcher: CoroutineDispatcher, authors: Map<String, String>,
    ) = NovelCommentRepository(store, CommentCacheStore(directory.root.resolve("cache"), dispatcher = dispatcher),
        authors.map { (id, author) -> TestAggregateProvider(id, search = { title ->
            SourceResult.Success(listOf(CommentRemoteBook(id, id, id, title, author)))
        }) }, autoMatch = { true }, aggregateEnabled = { true }, networkDispatcher = dispatcher, anchorDispatcher = dispatcher)
}
