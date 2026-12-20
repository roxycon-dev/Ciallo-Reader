package com.example.library

import com.example.source.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ComicAggregateSearchTest {
    @Test fun sourceJumpIncludesKeywordItemAndExpandedOrLoadingGroups() {
        val groups = listOf(
            LibraryUiState.AggregateGroup("a", "A", (1..9).map { book("$it", "book") }, null, false),
            LibraryUiState.AggregateGroup("b", "B", emptyList(), null, true),
            LibraryUiState.AggregateGroup("c", "C", emptyList(), "failed", false),
        )
        assertEquals(1, groupHeaderIndex(groups, 0, leadingItems = 1))
        assertEquals(9, groupHeaderIndex(groups, 1, leadingItems = 1))
        assertEquals(14, groupHeaderIndex(groups, 2, leadingItems = 1))
        assertEquals(16, groupHeaderIndex(groups, 2, mapOf("a" to true), leadingItems = 1))
        assertEquals(13, groupHeaderIndex(groups, 2, leadingItems = 0))
    }

    @Test
    fun localBatchIsSearchedWithoutWaitingForOnlineBatchAndSlowSourcesReplayBoth() = runTest {
        val starts = mutableListOf<Triple<Long, String, String>>()
        val finals = mutableMapOf<String, LibraryUiState.AggregateGroup>()
        val sources = listOf("fast", "slow").map { id -> FakeSource(id) { word ->
            starts += Triple(currentTime, id, word)
            delay(if (id == "slow" && word == "眼镜") 4_000 else 10)
            // Deliberately unrelated title: it must still be honestly displayed.
            SourceResult.Success(listOf(book(word, "A source-provided unrelated title")))
        } }
        runner().searchExpanded(sources, "眼镜", flow {
            emit(listOf("glasses")); delay(3_000); emit(listOf("眼鏡", "glasses"))
        }) { finals[it.sourceId] = it }
        assertTrue(starts.contains(Triple(10, "fast", "glasses")))
        for (id in listOf("fast", "slow")) {
            assertEquals(listOf("眼镜", "glasses", "眼鏡"), finals.getValue(id).books.map { it.id })
            assertFalse(finals.getValue(id).loading)
        }
    }

    @Test
    fun expansionFailureAfterFirstBatchRetainsOriginalAndQueuedHits() = runTest {
        val calls = mutableListOf<String>()
        var final: LibraryUiState.AggregateGroup? = null
        val source = FakeSource("a") { word -> calls += word; SourceResult.Success(listOf(book(word))) }
        runner().searchExpanded(listOf(source), "原词", flow {
            emit(listOf("English")); error("metadata unavailable")
        }) { final = it }
        assertEquals(listOf("原词", "English"), calls)
        assertEquals(2, final!!.books.size)
        assertFalse(final!!.loading)
    }

    @Test
    fun authenticationFailureStopsAliasRequestsAndPreservesTypedError() = runTest {
        val calls = mutableListOf<String>()
        var final: LibraryUiState.AggregateGroup? = null
        val source = FakeSource("a") { word ->
            calls += word
            SourceResult.Error(SourceException.LoginRequired)
        }
        runner().searchExpanded(listOf(source), "原词", flow { emit((1..20).map { "word$it" }) }) { final = it }
        assertEquals(listOf("原词"), calls)
        assertEquals(SourceException.LoginRequired, final!!.failure)
    }

    @Test fun networkRefusalStopsOnlyThatSiteWhileEmptyPeersStillReceiveAliases() = runTest {
        val calls = mutableListOf<Pair<String, String>>()
        val groups = mutableMapOf<String, LibraryUiState.AggregateGroup>()
        val blocked = FakeSource("blocked") {
            calls += "blocked" to it
            SourceResult.Error(SourceException.NetworkError("HTTP 403"))
        }
        val alias = FakeSource("alias") {
            calls += "alias" to it
            SourceResult.Success(if (it == "alias") listOf(book("1")) else emptyList())
        }
        runner().search(listOf(blocked, alias), "original", { listOf("original", "alias") }) { groups[it.sourceId] = it }
        assertEquals(listOf("blocked" to "original"), calls.filter { it.first == "blocked" })
        assertEquals("HTTP 403", groups.getValue("blocked").error)
        assertEquals("1", groups.getValue("alias").books.single().id)
        assertTrue(groups.values.none { it.loading })
    }

    @Test fun novelTimeoutDoesNotReplayAliasesButEmptyPeersCanUseThem() = runTest {
        val calls = mutableListOf<Pair<String, String>>()
        val done = mutableMapOf<String, Pair<Long, LibraryUiState.AggregateGroup>>()
        val blocked = FakeSource("dead", comic = false) { word ->
            calls += "dead" to word
            delay(60_000)
            SourceResult.Success(emptyList())
        }
        val fast = FakeSource("fast", comic = false) { word ->
            calls += "fast" to word
            delay(50)
            SourceResult.Success(if (word == "alias") listOf(book("match")) else emptyList())
        }
        runner(requestTimeoutMs = 1000).search(listOf(blocked, fast), "original", { listOf(it,"alias","alias2") }) {
            done[it.sourceId] = currentTime to it
        }
        assertEquals(listOf("dead" to "original"), calls.filter { it.first == "dead" })
        assertEquals(listOf("original","alias","alias2"), calls.filter { it.first == "fast" }.map { it.second })
        assertEquals(150L, done.getValue("fast").first)
        assertEquals(1_000L, done.getValue("dead").first)
        assertEquals("match", done.getValue("fast").second.books.single().id)
        assertTrue(done.getValue("dead").second.failure is SourceException.NetworkError)
    }

    @Test fun sixNovelSlotsLetFastSourcesThroughFourStalledSources() = runTest {
        suspend fun profile(size: Int): Pair<Long, Long> {
            var first = -1L
            val start = currentTime
            val sources = (0 until 8).map { index -> FakeSource("site$index", comic = false) {
                delay(if (index < 4) 20_000 else 100)
                SourceResult.Success(listOf(book("hit$index")))
            } }
            runner(Semaphore(size)).search(sources, "original", { listOf(it) }) {
                if (first < 0 && it.books.isNotEmpty()) first = currentTime - start
            }
            return first to (currentTime-start)
        }
        assertEquals(20_100L to 20_100L, profile(4))
        assertEquals(100L to 20_000L, profile(6))
    }

    private class FakeSource(
        override val id: String,
        comic: Boolean = true,
        private val searchBlock: suspend (String) -> SourceResult<List<SearchBook>>,
    ) : BookSource {
        override val name = id
        override val capabilities = SourceCapabilities(supportComic = comic)
        override suspend fun search(keyword: String) = searchBlock(keyword)
        override suspend fun getDetail(bookId: String) = SourceResult.Error(SourceException.BookNotFound)
        override suspend fun getDownloadInfo(bookId: String) = SourceResult.Error(SourceException.BookNotFound)
        override suspend fun login(credential: LoginCredential) = SourceResult.Success(false)
        override suspend fun logout() = Unit
        override suspend fun isLoggedIn() = false
    }

    private fun TestScope.runner(slots: Semaphore = Semaphore(8), requestTimeoutMs: Long = 20_000) =
        ComicAggregateSearch(StandardTestDispatcher(testScheduler), slots, requestTimeoutMs,
            SourceSearchCoordinator(spacingMs = 0, now = { currentTime }))

    private fun book(id: String, title: String = id) = SearchBook(id, "adapter", title, "")
    private fun group(id: String, books: List<SearchBook> = emptyList(), loading: Boolean = true) =
        LibraryUiState.AggregateGroup(id, id, books, null, loading)

    @Test
    fun originalHitIsPublishedBeforeSlowTitleLookupAndAliasFinish() = runTest {
        val updates = mutableListOf<Pair<Long, LibraryUiState.AggregateGroup>>()
        val source = FakeSource("fast") { keyword ->
            delay(if (keyword == "original") 100 else 5_000)
            SourceResult.Success(listOf(book(keyword)))
        }
        val job = launch {
            runner().search(
                listOf(source), "original", { delay(3_000); listOf(it, "alias") },
            ) { updates += currentTime to it }
        }
        advanceTimeBy(101)
        runCurrent()
        assertEquals(100L, updates.first().first)
        assertEquals(listOf("original"), updates.first().second.books.map { it.id })
        assertTrue(updates.first().second.loading)
        assertTrue(job.isActive)
        advanceUntilIdle()
        assertEquals(listOf("original", "alias"), updates.last().second.books.map { it.id })
        assertFalse(updates.last().second.loading)
    }

    @Test
    fun fourSlowSourcesDoNotDelayTheFifthFastSource() = runTest {
        var active = 0
        var peak = 0
        val sources = (0 until 10).map { index ->
            FakeSource("source$index") {
                active++
                peak = maxOf(peak, active)
                try {
                    delay(if (index < 4) 20_000 else 100)
                    SourceResult.Success(listOf(book("hit$index")))
                } finally {
                    active--
                }
            }
        }
        val hits = mutableListOf<Pair<Long, String>>()
        launch {
            runner().search(sources, "query", { listOf(it) }) {
                if (it.books.isNotEmpty()) hits += currentTime to it.sourceId
            }
        }
        advanceTimeBy(101)
        runCurrent()
        assertTrue(hits.contains(100L to "source4"))
        assertEquals(8, peak)
        advanceUntilIdle()
        assertEquals(0, active)
    }

    @Test
    fun allOriginalsGetPermitsBeforeAliasesAndEachSourceStaysSequential() = runTest {
        val started = mutableListOf<String>()
        val activeSources = mutableSetOf<String>()
        var peak = 0
        val sources = (0 until 6).map { index ->
            val id = "source$index"
            FakeSource(id) { keyword ->
                assertTrue("Same source called concurrently", activeSources.add(id))
                peak = maxOf(peak, activeSources.size)
                started += keyword
                try {
                    delay(100)
                    SourceResult.Success(listOf(book(keyword)))
                } finally {
                    activeSources.remove(id)
                }
            }
        }
        runner( Semaphore(2)).search(
            sources, "original", { listOf(it, "alias", "alias", "") }, {},
        )
        assertEquals(List(6) { "original" } + List(6) { "alias" }, started)
        assertEquals(2, peak)
    }

    @Test
    fun aliasResultsAreCompleteAndDeduplicatedOnlyWithinTheirOwnSource() = runTest {
        val final = mutableMapOf<String, LibraryUiState.AggregateGroup>()
        val sources = listOf("a", "b").map { id ->
            FakeSource(id) { keyword ->
                SourceResult.Success(listOf(book("shared", keyword), book(keyword)))
            }
        }
        runner().search(
            sources, "original", { listOf(it, "english", "native") },
        ) { final[it.sourceId] = it }
        for (id in listOf("a", "b")) {
            assertEquals(listOf("shared", "original", "english", "native"), final.getValue(id).books.map { it.id })
            assertTrue(final.getValue(id).books.all { it.sourceId == id })
            assertEquals("original", final.getValue(id).books.first().title)
            assertFalse(final.getValue(id).loading)
        }
    }

    @Test
    fun cancellationReleasesSharedSlotsAndStopsOldQueryUpdates() = runTest {
        val updates = mutableListOf<LibraryUiState.AggregateGroup>()
        var oldRequestCancelled = false
        val source = FakeSource("same") { keyword ->
            if (keyword == "old") {
                try {
                    delay(20_000)
                } finally {
                    oldRequestCancelled = true
                }
            } else delay(10)
            SourceResult.Success(listOf(book(keyword)))
        }
        val runner = runner( Semaphore(1))
        val old = launch { runner.search(listOf(source), "old", { delay(30_000); listOf(it) }, updates::add) }
        runCurrent()
        old.cancelAndJoin()
        assertTrue(oldRequestCancelled)
        assertTrue(updates.isEmpty())
        runner.search(listOf(source), "new", { listOf(it) }, updates::add)
        assertEquals(10L, currentTime)
        assertTrue(updates.all { it.books.single().id == "new" })
        assertFalse(updates.last().loading)
    }

    @Test
    fun timeoutExceptionAndEmptySuccessAreIndependentAndFinish() = runTest {
        val updates = mutableMapOf<String, LibraryUiState.AggregateGroup>()
        val sources = listOf(
            FakeSource("timeout") { delay(1_000); SourceResult.Success(emptyList()) },
            FakeSource("exception") { throw IllegalStateException("broken") },
            FakeSource("empty") { SourceResult.Success(emptyList()) },
            FakeSource("hit") { delay(10); SourceResult.Success(listOf(book("hit"))) },
        )
        runner( requestTimeoutMs = 100).search(
            sources, "original", { listOf(it) },
        ) { updates[it.sourceId] = it }
        assertEquals("搜索超时", updates.getValue("timeout").error)
        assertEquals("broken", updates.getValue("exception").error)
        assertNull(updates.getValue("empty").error)
        assertEquals("hit", updates.getValue("hit").books.single().id)
        assertTrue(updates.values.none { it.loading })
    }

    @Test
    fun failingTitleLookupFallsBackToOriginalSearch() = runTest {
        val calls = mutableListOf<String>()
        val updates = mutableListOf<LibraryUiState.AggregateGroup>()
        val source = FakeSource("a") {
            calls += it
            SourceResult.Success(listOf(book(it)))
        }
        runner().search(
            listOf(source), "original", { throw IllegalStateException("title database unavailable") }, updates::add,
        )
        assertEquals(listOf("original"), calls)
        assertFalse(updates.last().loading)
        assertNull(updates.last().error)
    }

    @Test
    fun aliasErrorCannotEraseAnAlreadyPublishedHit() = runTest {
        val updates = mutableListOf<LibraryUiState.AggregateGroup>()
        val source = FakeSource("a") {
            if (it == "original") SourceResult.Success(listOf(book("hit")))
            else SourceResult.Error(SourceException.NetworkError("offline"))
        }
        runner().search(
            listOf(source), "original", { listOf(it, "alias") }, updates::add,
        )
        assertEquals("hit", updates.last().books.single().id)
        assertNull(updates.last().error)
        assertFalse(updates.last().loading)
    }

    @Test
    fun emptyAliasDoesNotHideAnIncompleteOriginalSearch() = runTest {
        var final: LibraryUiState.AggregateGroup? = null
        val source = FakeSource("a") {
            if (it == "original") SourceResult.Error(SourceException.NetworkError("offline"))
            else SourceResult.Success(emptyList())
        }
        runner().search(listOf(source), "original", { listOf(it, "alias") }) { final = it }
        assertTrue(final!!.books.isEmpty())
        assertEquals("offline", final!!.error)
        assertTrue(final!!.failure is SourceException.NetworkError)
        assertFalse(final!!.loading)
    }

    @Test
    fun resultGroupsStayInFirstHitOrderAheadOfPendingSources() {
        var state = LibraryUiState.AggregateResults(listOf(group("a"), group("b"), group("c")), true)
        state = state.withComicSearchGroup(group("c", listOf(book("c"))))
        assertEquals(listOf("c", "a", "b"), state.groups.map { it.sourceId })
        state = state.withComicSearchGroup(group("a", listOf(book("a"))))
        state = state.withComicSearchGroup(group("c", listOf(book("c"), book("alias")), false))
        assertEquals(listOf("c", "a", "b"), state.groups.map { it.sourceId })
        assertTrue(state.running)
        state = state.withComicSearchGroup(group("a", listOf(book("a")), false))
        state = state.withComicSearchGroup(group("b", loading = false))
        assertFalse(state.running)
    }

    @Test
    fun jumpIndexCountsVisibleBooksWhileAliasesAreStillLoading() {
        assertEquals(4, aggregateGroupItemCount(group("pending")))
        assertEquals(1, aggregateGroupItemCount(group("partial", listOf(book("1")))))
        val many = group("many", (1..10).map { book(it.toString()) })
        assertEquals(7, aggregateGroupItemCount(many)) // Six preview cards plus expand button.
        assertEquals(10, aggregateGroupItemCount(many, expanded = true))
        assertEquals(1, aggregateGroupItemCount(group("empty", loading = false)))
    }
    @Test fun onlineSupplementIsSubmittedToEachSourceAndDispatchLedgerMatchesQueries() = runTest {
        val calls = mutableListOf<Pair<String, String>>()
        val submitted = mutableListOf<Pair<String, String>>()
        val groups = mutableMapOf<String, LibraryUiState.AggregateGroup>()
        val sources = listOf("eh", "other").map { id -> FakeSource(id) { word ->
            calls += id to word
            SourceResult.Success(listOf(book(word)))
        } }
        val runner = ComicAggregateSearch(StandardTestDispatcher(testScheduler),
            searches = SourceSearchCoordinator(spacingMs = 0, now = { currentTime }),
            onDispatched = { source, word -> submitted += source.id to word })
        runner.searchExpanded(sources, "中文名字", flow {
            delay(100)
            emit(listOf("Japanese Name", "Romanized Name"))
        }) { groups[it.sourceId] = it }
        assertEquals(calls, submitted)
        assertEquals(6, submitted.size)
        assertEquals(setOf("中文名字", "Japanese Name", "Romanized Name"), calls.filter { it.first == "eh" }.map { it.second }.toSet())
        assertEquals(3, groups.getValue("eh").books.size)
        assertEquals(3, groups.getValue("other").books.size)
    }

    @Test fun aggregateSearchFiltersOutPixivArtistCardsAndKeepsArtworks() = runTest {
        var final: LibraryUiState.AggregateGroup? = null
        val pixiv = FakeSource("pixiv") {
            SourceResult.Success(
                listOf(
                    SearchBook("pixiv-user:12345", "pixiv", "Artist Name", "Artist Name"),
                    SearchBook("999001", "pixiv", "Artwork One", "Artist Name"),
                    SearchBook("pixiv-user:67890", "", "Unnormalized Artist", "Other"),
                    SearchBook("999002", "pixiv", "Artwork Two", "Other"),
                )
            )
        }
        runner().search(listOf(pixiv), "雨", { listOf(it) }) { final = it }
        assertEquals(listOf("999001", "999002"), final!!.books.map { it.id })
        assertTrue(final!!.books.all { it.sourceId == "pixiv" })
        assertFalse(final!!.loading)
    }

}
