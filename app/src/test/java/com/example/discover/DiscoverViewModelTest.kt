package com.example.discover

import android.content.Context
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.example.source.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DiscoverViewModelTest {
    @Test fun pixivBackKeepsRowsUntilSessionChanges() = runBlocking {
        val manager = SourceManager()
        var requests = 0
        manager.registerSource(object : DiscoverUiTest.FixtureSource("pixiv") {
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> {
                requests++
                return SourceResult.Success(DiscoverPage(listOf(DiscoverEntry(SearchBook("$requests", id, "作品", "")))))
            }
        })
        val model = DiscoverViewModel(manager, DiscoverStore(ApplicationProvider.getApplicationContext<Context>())).also(models::add)
        suspend fun open() {
            model.configure("pixiv", DiscoverDimension.RANKING, "热门")
            model.viewModelScope.coroutineContext[Job]!!.children.toList().joinAll()
        }
        open()
        open()
        assertEquals(1, requests)
        com.example.source.impl.PixivStateStore.setSession(null, invalidate = true)
        open()
        assertEquals(2, requests)
    }

    @Test fun truncatedDiskEntriesNeverResumePastUncachedBooks() = runBlocking {
        checkCacheNeedsRestart(truncated = true)
    }
    @Test fun aTodayCacheWithPastDatesNeedsRevalidation() = runBlocking {
        checkCacheNeedsRestart(truncated = false)
    }
    private suspend fun checkCacheNeedsRestart(truncated: Boolean) {
        val store = DiscoverStore(ApplicationProvider.getApplicationContext<Context>())
        store.prefs.edit().clear().putBoolean("cache", true).apply(); store.clearCache()
        val manager = SourceManager()
        val dimension = if (truncated) DiscoverDimension.RANKING else DiscoverDimension.UPDATES
        val range = if (truncated) "热门" else "今日"
        manager.registerSource(object : DiscoverUiTest.FixtureSource("guard") {
            override suspend fun discover(query: DiscoverQuery) = SourceResult.Success(DiscoverPage(
                (1..if (truncated) 301 else 1).map { DiscoverEntry(SearchBook("$it", id, "缓存作品 $it", ""), updatedAt = System.currentTimeMillis() - 2 * 86_400_000L) },
                hasMore = true, nextCursor = "must-not-resume"))
        })
        val first = DiscoverViewModel(manager, store).also(models::add)
        first.configure("guard", dimension, range)
        first.viewModelScope.coroutineContext[Job]!!.children.toList().joinAll()
        val requested = CompletableDeferred<DiscoverQuery>(); val ready = CompletableDeferred<Unit>()
        val restoredManager = SourceManager()
        restoredManager.registerSource(object : DiscoverUiTest.FixtureSource("guard") {
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> {
                requested.complete(query); ready.await()
                val book = SearchBook("fresh", id, "fresh", "")
                return SourceResult.Success(DiscoverPage(listOf(DiscoverEntry(book, updatedAt = System.currentTimeMillis()))))
            }
        })
        val restored = DiscoverViewModel(restoredManager, store).also(models::add)
        restored.configure("guard", dimension, range)
        val query = requested.await()
        assertEquals(1, query.page); assertNull(query.cursor)
        if (!truncated) assertTrue(restored.state.value.entries.isEmpty())
        ready.complete(Unit); restored.viewModelScope.coroutineContext[Job]!!.children.toList().joinAll()
        val completed = restored.state.first { !it.loading }
        assertTrue(completed.errors.toString(), completed.errors.isEmpty())
        assertEquals("fresh", completed.entries.single().book.id)
    }
    @Test fun declaredCatalogCannotVetoAProbeButUnsupportedResultsRemainEmpty() = runTest(dispatcher) {
        var calls = 0; val manager = SourceManager()
        manager.registerSource(object : DiscoverUiTest.FixtureSource("source") {
            override suspend fun discoverCatalog(resolveDynamic: Boolean) = SourceResult.Success(DiscoverCatalog(declared = true,
                categories = listOf(DiscoverNativeCategory("genre:adventure", "冒险")), capabilities = mapOf("ranking" to listOf("热门"))))
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> { calls++; return SourceResult.Success(DiscoverPage(supported = false)) }
        })
        model(manager).configure("source", DiscoverDimension.CLICKS, "周", standardCategories = setOf("adventure"))
        assertEquals(1, calls)
    }
    @Test fun metadataPublishesProgressivelyAndSurvivesAnotherSourceCompleting() = runTest(dispatcher) {
        val detailReady = CompletableDeferred<Unit>(); val slowReady = CompletableDeferred<Unit>()
        val manager = SourceManager()
        manager.registerSource(object : DiscoverUiTest.FixtureSource("metadata") {
            override val supportsDiscoverMetadata = true
            override suspend fun discover(query: DiscoverQuery) = page(id, "book")
            override suspend fun getDiscoverMetadata(bookId: String): SourceResult<SearchBook> {
                detailReady.await()
                return SourceResult.Success(SearchBook(bookId, id, "book", "真实作者", comicInfo = ComicInfo(
                    status = "完结", tags = listOf("爆笑"), updatedAt = "2026-10-14")))
            }
        })
        manager.registerSource(object : DiscoverUiTest.FixtureSource("slow") {
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> { slowReady.await(); return page(id, "other") }
        })
        val model = model(manager)
        model.configure("aggregate", DiscoverDimension.UPDATES, "最新", "native")
        assertEquals("book", model.state.value.entries.single().book.id)
        detailReady.complete(Unit)
        assertEquals("完结", model.state.value.entries.single().book.comicInfo?.status)
        slowReady.complete(Unit)
        val enriched = model.state.value.entries.first { it.book.id == "book" }
        assertEquals("真实作者", enriched.book.author)
        assertEquals("完结", enriched.book.comicInfo?.status)
        assertNotNull(enriched.updatedAt)
    }
    @Test fun metadataWaitsForTheVisiblePaneAndCannotSaturateThePageQueue() = runTest(dispatcher) {
        val manager = SourceManager()
        val ready = CompletableDeferred<Unit>()
        var started = 0
        repeat(9) { index ->
            manager.registerSource(object : DiscoverUiTest.FixtureSource("source$index") {
                override val supportsDiscoverMetadata = true
                override suspend fun discover(query: DiscoverQuery) = page(id, "book")
                override suspend fun getDiscoverMetadata(bookId: String): SourceResult<SearchBook> {
                    started++
                    ready.await()
                    if (index == 0) throw java.io.IOException("missing author")
                    return SourceResult.Success(SearchBook(bookId, id, "book", "补全作者"))
                }
            })
        }
        val model = model(manager)
        model.configure("aggregate", DiscoverDimension.UPDATES, "最新", "native")
        assertEquals(9, model.state.value.entries.size)
        assertFalse(model.state.value.loading)
        assertEquals(4, started)
        model.setMetadataActive(false)
        ready.complete(Unit)
        advanceTimeBy(30_000)
        assertEquals(4, started)
        model.setMetadataActive(true)
        advanceUntilIdle()
        assertEquals(9, started)
        assertEquals(8, model.state.value.entries.count { it.book.author == "补全作者" })
        assertTrue(model.state.value.errors.isEmpty())
    }

    @Test fun switchingQueryCancelsMetadataWithoutPublishingAnOldBook() = runTest(dispatcher) {
        val wait = CompletableDeferred<Unit>(); val manager = SourceManager()
        manager.registerSource(object : DiscoverUiTest.FixtureSource("metadata") {
            override val supportsDiscoverMetadata = true
            override suspend fun discover(query: DiscoverQuery) = page(id, query.dimension.name)
            override suspend fun getDiscoverMetadata(bookId: String): SourceResult<SearchBook> { wait.await(); return SourceResult.Success(SearchBook(bookId, id, bookId, "metadata")) }
        })
        val model = model(manager)
        model.configure("metadata", DiscoverDimension.UPDATES, "最新", "native")
        model.configure("metadata", DiscoverDimension.RANKING, "热门", "native")
        wait.complete(Unit)
        assertEquals("RANKING", model.state.value.entries.single().book.id)
    }
    @Test fun slowDirectoriesDoNotPreventTheNextSourcePublishing() = runTest(dispatcher) {
        val wait = CompletableDeferred<Unit>()
        val manager = SourceManager()
        repeat(8) { n -> manager.registerSource(object : DiscoverUiTest.FixtureSource("slow$n") {
            override suspend fun discoverCatalog(resolveDynamic: Boolean): SourceResult<DiscoverCatalog> { wait.await(); return SourceResult.Success(DiscoverCatalog()) }
        }) }
        manager.registerSource(object : DiscoverUiTest.FixtureSource("fast") {
            override suspend fun discover(query: DiscoverQuery) = page(id, "visible-immediately")
        })
        val model = model(manager)
        model.configure("aggregate", DiscoverDimension.UPDATES, "最新", "native")
        assertEquals("visible-immediately", model.state.value.entries.single().book.id)
        wait.complete(Unit)
    }
    @Test fun replacingSameSourceInstanceAndRefreshEventsReuseTheSession() = runTest(dispatcher) {
        val manager = SourceManager(); var calls = 0
        fun replacement() = object : DiscoverUiTest.FixtureSource("same") {
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> { calls++; return page(id, "book") }
        }
        manager.registerSource(replacement())
        val model = model(manager)
        model.configure("same", DiscoverDimension.UPDATES, "最新", "native")
        manager.registerSource(replacement())
        model.configure("same", DiscoverDimension.UPDATES, "最新", "native")
        assertEquals(1, calls)
        assertFalse(model.consumeRefreshRequest(0))
        assertTrue(model.consumeRefreshRequest(1))
        assertFalse(model.consumeRefreshRequest(1))
        assertTrue(model.consumeRefreshRequest(2))
    }
    @Test fun unmanagedProviderReplacementAcceptsAnEquivalentInFlightPageWithoutRestartingIt() = runTest(dispatcher) {
        val manager = SourceManager()
        val releaseFirstPage = CompletableDeferred<Unit>()
        val received = mutableListOf<String>()
        manager.registerSource(object : DiscoverUiTest.FixtureSource("same") {
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> {
                received += "prior:${query.page}"
                releaseFirstPage.await()
                return page(id, "first", more = true)
            }
        })
        val model = model(manager)
        model.configure("same", DiscoverDimension.UPDATES, "最新", "native")
        assertTrue(model.state.value.loading)
        manager.registerSource(object : DiscoverUiTest.FixtureSource("same") {
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> {
                received += "current:${query.page}"
                return page(id, "second")
            }
        })
        model.configure("same", DiscoverDimension.UPDATES, "最新", "native")
        assertEquals(listOf("prior:1"), received)
        releaseFirstPage.complete(Unit)
        assertEquals("first", model.state.value.entries.single().book.id)
        model.more()
        assertEquals(listOf("prior:1", "current:2"), received)
        assertEquals(setOf("first", "second"), model.state.value.entries.map { it.book.id }.toSet())
    }

    @Test fun changedOfficialSnapshotRestartsSameNativeSourceAndPauseBlocksItsNextQuery() = runTest(dispatcher) {
        val registry = com.example.source.sync.ManagedSourceCatalogRegistry
        val prior = registry.current()
        fun install(token: String, paused: Boolean = false) {
            val entry = com.example.source.sync.ManagedSourceEntry("mangadex", "comic", "Fixture", null, null, paused = paused)
            registry.install(com.example.source.sync.ManagedSourceCatalog(listOf(entry), entryDigests = mapOf(entry.id to token)))
        }
        try {
            val manager = SourceManager()
            val requests = mutableListOf<String?>()
            val oldResponse = CompletableDeferred<Unit>()
            manager.registerSource(object : DiscoverUiTest.FixtureSource("mangadex") {
                override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> {
                    val token = registry.discoveryToken(id)
                    requests += token
                    if (token == "r1") oldResponse.await()
                    return page(id, token.orEmpty())
                }
            })
            val model = model(manager)
            install("r1")
            model.configure("mangadex", DiscoverDimension.UPDATES, "最新", "native")
            assertEquals(listOf("r1"), requests)
            install("r2")
            model.configure("mangadex", DiscoverDimension.UPDATES, "最新", "native")
            oldResponse.complete(Unit)
            assertEquals(listOf("r1", "r2"), requests)
            assertEquals("r2", model.state.value.entries.single().book.id)
            // Registry has published pause, but the app's SourceManager has not
            // yet consumed its availability overlay.
            install("r3", paused = true)
            assertTrue(manager.isSourceEnabled("mangadex"))
            model.configure("mangadex", DiscoverDimension.UPDATES, "最新", "native", force = true)
            assertEquals(listOf("r1", "r2"), requests)
        } finally {
            if (prior != null) registry.install(prior)
            else {
                val active = registry::class.java.getDeclaredField("active")
                active.isAccessible = true
                @Suppress("UNCHECKED_CAST")
                (active.get(registry) as kotlinx.coroutines.flow.MutableStateFlow<com.example.source.sync.ManagedSourceCatalog?>).value = null
            }
        }
    }

    private val dispatcher = UnconfinedTestDispatcher()
    private val models = mutableListOf<DiscoverViewModel>()
    @Before fun setup() { Dispatchers.setMain(dispatcher) }
    @After fun cleanup() { models.forEach { it.viewModelScope.cancel() }; Dispatchers.resetMain() }
    private fun model(manager: SourceManager): DiscoverViewModel {
        val store = DiscoverStore(ApplicationProvider.getApplicationContext<Context>())
        store.prefs.edit().clear().putBoolean("cache", false).apply()
        return DiscoverViewModel(manager, store).also(models::add)
    }
    private fun page(source: String, id: String, more: Boolean = false) = SourceResult.Success(DiscoverPage(
        listOf(DiscoverEntry(SearchBook(id, source, id, "作者"), clicks = 42)), hasMore = more))
    @Test fun fastSourcePublishesBeforeSlowSourceFinishes() = runTest(dispatcher) {
        val wait = CompletableDeferred<Unit>()
        val manager = SourceManager()
        manager.registerSource(object : DiscoverUiTest.FixtureSource("slow") {
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> { wait.await(); return page(id, "slow-book") }
        })
        manager.registerSource(object : DiscoverUiTest.FixtureSource("fast") {
            override suspend fun discover(query: DiscoverQuery) = page(id, "fast-book")
        })
        val model = model(manager)
        model.configure("aggregate", DiscoverDimension.CLICKS, "总")
        assertTrue(model.state.value.loading)
        assertEquals("fast-book", model.state.value.entries.single().book.id)
        wait.complete(Unit)
        assertFalse(model.state.value.loading)
        assertEquals(2, model.state.value.entries.size)
    }
    @Test fun diskCacheSurvivesNewSourceInstancesAndViewModels() = runTest(dispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = DiscoverStore(context)
        store.prefs.edit().clear().putBoolean("cache", true).apply()
        store.clearCache()
        val manager1 = SourceManager()
        manager1.registerSource(object : DiscoverUiTest.FixtureSource("cached") {
            override suspend fun discover(query: DiscoverQuery) = page(id, "persistent-book")
        })
        val first = DiscoverViewModel(manager1, store).also(models::add)
        first.configure("cached", DiscoverDimension.CLICKS, "总")
        first.viewModelScope.coroutineContext[Job]!!.children.toList().joinAll()
        val wait = CompletableDeferred<Unit>()
        val manager2 = SourceManager()
        manager2.registerSource(object : DiscoverUiTest.FixtureSource("cached") {
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> { wait.await(); return page(id, "fresh-book") }
        })
        val restored = DiscoverViewModel(manager2, DiscoverStore(context)).also(models::add)
        restored.configure("cached", DiscoverDimension.CLICKS, "总")
        val cached = restored.state.first { it.cached }
        assertEquals("persistent-book", cached.entries.single().book.id)
        assertFalse("A complete unexpired session must not refetch on return", cached.loading)
        restored.refresh()
        wait.complete(Unit)
        restored.viewModelScope.coroutineContext[Job]!!.children.toList().joinAll()
        assertEquals("fresh-book", restored.state.value.entries.single().book.id)
    }
    @Test fun nativeRankingSwitchBackReusesItsLoadedPages() = runTest(dispatcher) {
        val seen = mutableListOf<String?>(); val manager = SourceManager()
        manager.registerSource(object : DiscoverUiTest.FixtureSource("ranked") {
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> {
                seen.add(query.feedId); return page(id, query.feedId.orEmpty())
            }
        })
        val model = model(manager)
        model.configure("ranked", DiscoverDimension.RANKING, "热门", feedId = "ranking:week")
        model.configure("ranked", DiscoverDimension.RANKING, "热门", feedId = "ranking:month")
        model.configure("ranked", DiscoverDimension.RANKING, "热门", feedId = "ranking:week")
        assertEquals(listOf("ranking:week", "ranking:month"), seen)
        assertEquals("ranking:week", model.state.value.entries.single().book.id)
    }
    @Test fun diskRankingCacheResumesTheSavedCursorWithoutLoadingPageOne() = runTest(dispatcher) {
        val store = DiscoverStore(ApplicationProvider.getApplicationContext<Context>())
        store.prefs.edit().clear().putBoolean("cache", true).apply(); store.clearCache()
        val firstManager = SourceManager()
        firstManager.registerSource(object : DiscoverUiTest.FixtureSource("cursor") {
            override suspend fun discover(query: DiscoverQuery) = SourceResult.Success(DiscoverPage(
                listOf(DiscoverEntry(SearchBook("one", id, "第一本", ""))), hasMore = true, nextCursor = "saved-cursor"))
        })
        val first = DiscoverViewModel(firstManager, store).also(models::add)
        first.configure("cursor", DiscoverDimension.RANKING, "热门", feedId = "ranking:week")
        first.viewModelScope.coroutineContext[Job]!!.children.toList().joinAll()
        val requests = mutableListOf<DiscoverQuery>(); val nextManager = SourceManager()
        nextManager.registerSource(object : DiscoverUiTest.FixtureSource("cursor") {
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> {
                requests.add(query); return page(id, "two")
            }
        })
        val restored = DiscoverViewModel(nextManager, store).also(models::add)
        restored.configure("cursor", DiscoverDimension.RANKING, "热门", feedId = "ranking:week")
        restored.viewModelScope.coroutineContext[Job]!!.children.toList().joinAll()
        assertTrue(requests.isEmpty()); assertEquals(setOf("cursor"), restored.state.value.more)
        restored.more(); restored.viewModelScope.coroutineContext[Job]!!.children.toList().joinAll()
        assertEquals(2, requests.single().page); assertEquals("saved-cursor", requests.single().cursor)
        assertEquals(setOf("one", "two"), restored.state.value.entries.map { it.book.id }.toSet())
    }
    @Test fun categoryWindowAndFilteredFeedShareOneDynamicCatalogLoad() = runTest(dispatcher) {
        var dynamicCalls = 0
        val ready = CompletableDeferred<Unit>()
        val manager = SourceManager()
        manager.registerSource(object : DiscoverUiTest.FixtureSource("dynamic") {
            override suspend fun discoverCatalog(resolveDynamic: Boolean): SourceResult<DiscoverCatalog> {
                if (resolveDynamic) { dynamicCalls++; ready.await() }
                return SourceResult.Success(DiscoverCatalog(dynamicCategories = true,
                    categories = if (resolveDynamic) listOf(DiscoverNativeCategory("dynamic:stable", "冒险")) else emptyList()))
            }
        })
        val model = model(manager)
        model.configure("dynamic", DiscoverDimension.UPDATES, "最新", feedId = "native")
        model.loadCategories("dynamic"); model.loadCategories("dynamic")
        model.configure("dynamic", DiscoverDimension.UPDATES, "最新", standardCategories = setOf("adventure"))
        assertEquals(1, dynamicCalls)
        ready.complete(Unit)
        assertEquals(1, dynamicCalls)
        assertFalse(model.state.value.loading)
        assertEquals("dynamic:stable", model.state.value.catalogs.getValue("dynamic").categories.single().id)
    }
    @Test fun failedCategoryCanBeRetriedWithoutReplacingTheFeedOrShowingUnfilteredResults() = runTest(dispatcher) {
        val manager = SourceManager()
        var fail = true
        val calls = mutableListOf<List<String>>()
        manager.registerSource(object : DiscoverUiTest.FixtureSource("dynamic") {
            override suspend fun discoverCatalog(resolveDynamic: Boolean): SourceResult<DiscoverCatalog> {
                if (resolveDynamic && fail) return SourceResult.Error(SourceException.NetworkError("HTTP 403"))
                return SourceResult.Success(DiscoverCatalog(dynamicCategories = true,
                    categories = if (resolveDynamic) listOf(DiscoverNativeCategory("dynamic:stable", "冒险")) else emptyList()))
            }
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> {
                calls.add(query.categoryIds)
                return page(id, "work")
            }
        })
        val model = model(manager)
        model.configure("dynamic", DiscoverDimension.UPDATES, "最新", feedId = "native")
        model.loadCategories("dynamic")
        assertEquals("HTTP 403", model.categoryStatus.value["dynamic"])
        assertEquals("work", model.state.value.entries.single().book.id)
        model.configure("dynamic", DiscoverDimension.UPDATES, "最新", standardCategories = setOf("adventure"))
        assertEquals("HTTP 403", model.state.value.errors["dynamic"])
        assertEquals(1, calls.size)
        fail = false
        model.loadCategories("dynamic")
        assertNull(model.categoryStatus.value["dynamic"])
        model.configure("dynamic", DiscoverDimension.UPDATES, "最新", standardCategories = setOf("adventure"), force = true)
        assertEquals(listOf("dynamic:stable"), calls.last())
        assertTrue(model.state.value.errors.isEmpty())
    }

    @Test fun switchingDimensionCancelsObsoleteResults() = runTest(dispatcher) {
        val wait = CompletableDeferred<Unit>()
        val manager = SourceManager()
        manager.registerSource(object : DiscoverUiTest.FixtureSource("source") {
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> {
                if (query.dimension == DiscoverDimension.CLICKS) wait.await()
                return page(id, query.dimension.name)
            }
        })
        val model = model(manager)
        model.configure("aggregate", DiscoverDimension.CLICKS, "总")
        model.configure("aggregate", DiscoverDimension.RANKING, "热门")
        wait.complete(Unit)
        assertEquals("RANKING", model.state.value.entries.single().book.id)
    }
    @Test fun failedPageDoesNotLoopOrSkipItsCursor() = runTest(dispatcher) {
        val calls = mutableListOf<Int>()
        var fail = true
        val manager = SourceManager()
        manager.registerSource(object : DiscoverUiTest.FixtureSource("source") {
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> {
                calls += query.page
                if (query.page == 2 && fail) return SourceResult.Error(SourceException.NetworkError("断网"))
                return page(id, "page-${query.page}", query.page == 1)
            }
        })
        val model = model(manager)
        model.configure("aggregate", DiscoverDimension.CLICKS, "总")
        model.more(); model.more()
        assertEquals(listOf(1,2), calls)
        assertEquals(1, model.state.value.entries.size)
        fail = false; model.retry()
        assertEquals(listOf(1,2,2), calls)
        assertEquals(2, model.state.value.entries.size)
        assertTrue(model.state.value.errors.isEmpty())
    }
    @Test fun disabledSourceCannotParticipateInAggregate() = runTest(dispatcher) {
        val manager = SourceManager()
        manager.registerSource(DiscoverUiTest.FixtureSource("a"))
        manager.registerSource(DiscoverUiTest.FixtureSource("b"), defaultEnabled = false)
        val model = model(manager)
        model.configure("aggregate", DiscoverDimension.CLICKS, "总")
        assertTrue(model.state.value.entries.all { it.book.sourceId == "a" })
    }
    @Test fun allEnabledComicSourcesParticipateWithoutASecondAdultGate() = runTest(dispatcher) {
        val manager = SourceManager()
        manager.registerSource(DiscoverUiTest.FixtureSource("a"))
        manager.registerSource(DiscoverUiTest.FixtureSource("js_jm"))
        val model = model(manager)
        model.configure("aggregate", DiscoverDimension.CLICKS, "总")
        assertTrue(model.state.value.entries.isNotEmpty())
        assertEquals(setOf("a", "js_jm"), model.state.value.entries.map { it.book.sourceId }.toSet())
    }
    @Test fun refreshFailureKeepsVisibleRowsEvenWhenDiskCacheIsOff() = runTest(dispatcher) {
        var fail = false
        val manager = SourceManager()
        manager.registerSource(object : DiscoverUiTest.FixtureSource("source") {
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> =
                if (fail) SourceResult.Error(SourceException.NetworkError("断网")) else page(id, "visible")
        })
        val model = model(manager)
        model.configure("aggregate", DiscoverDimension.CLICKS, "总")
        fail = true; model.refresh()
        assertEquals("visible", model.state.value.entries.single().book.id)
        assertTrue(model.state.value.errors.isNotEmpty())
    }
    @Test fun repeatedPagesStopWithoutAnInfiniteFetchLoop() = runTest(dispatcher) {
        var calls = 0
        val manager = SourceManager()
        manager.registerSource(object : DiscoverUiTest.FixtureSource("source") {
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> { calls++; return page(id, "same", true) }
        })
        val model = model(manager)
        model.configure("source", DiscoverDimension.CLICKS, "总")
        repeat(6) { model.more() }
        assertEquals(3, calls); assertTrue(model.state.value.more.isEmpty())
        assertTrue(model.state.value.notices.isEmpty())
    }
    @Test fun cursorAndNativeSelectionSurviveRetryAndRefresh() = runTest(dispatcher) {
        val queries = mutableListOf<DiscoverQuery>()
        var fail = true
        val manager = SourceManager()
        manager.registerSource(object : DiscoverUiTest.FixtureSource("source") {
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> {
                queries += query
                if (query.page == 2 && fail) return SourceResult.Error(SourceException.NetworkError("离线"))
                return SourceResult.Success(DiscoverPage(listOf(DiscoverEntry(SearchBook("${query.page}", id, "作品${query.page}", ""))),
                    hasMore = query.page == 1, nextCursor = if (query.page == 1) "cursor1" else null))
            }
        })
        val model = model(manager)
        model.configure("source", DiscoverDimension.UPDATES, "今日", "native")
        model.more(); fail = false; model.retry()
        assertEquals("cursor1", queries[1].cursor); assertEquals(queries[1], queries[2])
        model.refresh(); assertEquals("native", queries.last().feedId); assertNull(queries.last().cursor)
    }
    @Test fun switchingBackReusesRowsAndResumesTheNextPage() = runTest(dispatcher) {
        val calls = mutableListOf<Pair<DiscoverDimension, Int>>()
        val manager = SourceManager()
        manager.registerSource(object : DiscoverUiTest.FixtureSource("source") {
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> {
                calls += query.dimension to query.page
                return page(id, "${query.dimension}-${query.page}", true)
            }
        })
        val model = model(manager)
        model.configure("source", DiscoverDimension.CLICKS, "总"); model.more()
        model.configure("source", DiscoverDimension.RANKING, "热门")
        model.configure("source", DiscoverDimension.CLICKS, "总")
        assertEquals(3, calls.size)
        assertEquals(2, model.state.value.entries.size)
        model.more(); assertEquals(DiscoverDimension.CLICKS to 3, calls.last())
    }
    @Test fun recompositionAndRepeatedRefreshDoNotCancelAnActiveLoad() = runTest(dispatcher) {
        val wait = CompletableDeferred<Unit>(); var calls = 0
        val manager = SourceManager()
        manager.registerSource(object : DiscoverUiTest.FixtureSource("source") {
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> { calls++; wait.await(); return page(id, "book") }
        })
        val model = model(manager)
        model.configure("source", DiscoverDimension.UPDATES, "最新")
        repeat(5) { model.configure("source", DiscoverDimension.UPDATES, "最新"); model.refresh() }
        assertEquals(1, calls); wait.complete(Unit)
        assertEquals("book", model.state.value.entries.single().book.id)
    }
    @Test fun anUnsupportedWindowNeverSendsAContentRequest() = runTest(dispatcher) {
        var calls = 0
        val manager = SourceManager()
        manager.registerSource(object : DiscoverUiTest.FixtureSource("source") {
            override suspend fun discoverCatalog(resolveDynamic: Boolean) = SourceResult.Success(DiscoverCatalog(declared = true,
                capabilities = mapOf("updates" to listOf("最新"))))
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> { calls++; return page(id, "book") }
        })
        val model = model(manager)
        model.configure("source", DiscoverDimension.UPDATES, "今日")
        assertEquals(0, calls); assertTrue(model.state.value.errors.isEmpty()); assertTrue(model.state.value.notices.isNotEmpty())
        model.configure("source", DiscoverDimension.UPDATES, "最新")
        assertEquals(1, calls)
    }

    @Test fun aggregateDateRangesUseLatestAndCountUnfilteredRowsWhenPaging() = runTest(dispatcher) {
        val manager = SourceManager()
        val calls = mutableListOf<DiscoverQuery>()
        val now = System.currentTimeMillis()
        manager.registerSource(object : DiscoverUiTest.FixtureSource("latest") {
            override suspend fun discoverCatalog(resolveDynamic: Boolean) = SourceResult.Success(
                DiscoverCatalog(explicit = true, declared = true, capabilities = mapOf("updates" to listOf("最新"))))

            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> {
                calls += query
                val rows = if (query.page == 1) listOf(
                    DiscoverEntry(SearchBook("now", id, "now", ""), updatedAt = now),
                    DiscoverEntry(SearchBook("old", id, "old", ""), updatedAt = now - 8 * 86_400_000L),
                    DiscoverEntry(SearchBook("undated", id, "undated", ""))
                ) else listOf(DiscoverEntry(SearchBook("next", id, "next", ""), updatedAt = now))
                return SourceResult.Success(DiscoverPage(rows, hasMore = query.page == 1, nextCursor = "latest-next".takeIf { query.page == 1 }))
            }
        })
        val model = model(manager)
        for (range in listOf("今日", "近 3 天", "本周")) {
            calls.clear()
            model.configure("aggregate", DiscoverDimension.UPDATES, range)
            assertEquals("最新", calls.single().range)
            assertEquals(listOf("now"), model.state.value.entries.map { it.book.id })
            model.more()
            assertEquals(3, calls.last().offset)
            assertEquals("latest-next", calls.last().cursor)
            assertEquals(setOf("now", "next"), model.state.value.entries.map { it.book.id }.toSet())
        }
    }
    @Test fun standardCategoriesResolveToNativeSourceRoutes() = runTest(dispatcher) {
        var seen: DiscoverQuery? = null
        val manager = SourceManager()
        manager.registerSource(object : DiscoverUiTest.FixtureSource("source") {
            override suspend fun discoverCatalog(resolveDynamic: Boolean) = SourceResult.Success(DiscoverCatalog(
                categories = listOf(DiscoverNativeCategory("genre:42", "冒險", "题材"))))
            override suspend fun discover(query: DiscoverQuery): SourceResult<DiscoverPage> { seen = query; return page(id, "book") }
        })
        model(manager).configure("source", DiscoverDimension.UPDATES, "最新", "native", standardCategories = setOf("adventure"))
        assertEquals(listOf("genre:42"), seen?.categoryIds)
    }
}
