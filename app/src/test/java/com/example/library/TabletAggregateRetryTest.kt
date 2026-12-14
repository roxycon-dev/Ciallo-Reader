package com.example.library

import com.example.source.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TabletAggregateRetryTest {
    private class FakeSource(
        override val id: String,
        override val capabilities: SourceCapabilities = SourceCapabilities(supportComic = true),
        val signedIn: Boolean = false,
        val block: suspend (String) -> SourceResult<List<SearchBook>> = { SourceResult.Success(emptyList()) },
    ) : BookSource {
        override val name = id
        var loginChecks = 0
        override suspend fun search(keyword: String) = block(keyword)
        override suspend fun getDetail(bookId: String) = SourceResult.Error(SourceException.BookNotFound)
        override suspend fun getDownloadInfo(bookId: String) = SourceResult.Error(SourceException.BookNotFound)
        override suspend fun login(credential: LoginCredential) = SourceResult.Success(false)
        override suspend fun logout() = Unit
        override suspend fun isLoggedIn() = signedIn.also { loginChecks++ }
    }
    private fun TestScope.runner() = ComicAggregateSearch(StandardTestDispatcher(testScheduler), searches =
        SourceSearchCoordinator(spacingMs = 0, now = { currentTime }))
    private fun failed(id: String) = LibraryUiState.AggregateGroup(id, id, emptyList(), "fake failure", false)
    private fun book(id: String) = SearchBook(id, "fixture", id, "")

    @Test fun onlyFailedSourceReceivesOriginalAndAliasesAndOtherGroupsStayPinned() = runTest {
        val calls = mutableListOf<String>()
        val source = FakeSource("target") { calls += it; SourceResult.Success(listOf(book(it))) }
        val good = failed("good").copy(books = listOf(book("existing")), error = null)
        val otherFailure = failed("untouched")
        var state = LibraryUiState.AggregateResults(listOf(good, otherFailure, failed("target")), false)
        retryAggregateGroup(source, "title", listOf("alias"), "comic", state.groups.last(), runner(), { true }, { source }) {
            state = state.replaceRetryGroup(it)
        }
        assertEquals(listOf("title", "alias"), calls)
        assertSame(good, state.groups[0])
        assertSame(otherFailure, state.groups[1])
        assertEquals(listOf("title", "alias"), state.groups[2].books.map { it.id })
        assertEquals("target", state.groups[2].sourceId)
        assertFalse(state.running)
    }

    @Test fun replacedQueryCancelsInFlightAdapterAndCannotPublishIntoNewResult() = runTest {
        val calls = mutableListOf<String>()
        val source = FakeSource("target") { calls += it; delay(2000); SourceResult.Success(listOf(book(it))) }
        var generation = 1
        var wouldPublishAfterReplacement = false
        val job = launch {
            retryAggregateGroup(source, "old", emptyList(), "comic", failed("target"), runner(), { generation == 1 }, { source }) {
                if (generation != 1) wouldPublishAfterReplacement = true
            }
        }
        runCurrent()
        assertEquals(listOf("old"), calls)
        generation++
        job.cancelAndJoin()
        advanceUntilIdle()
        assertFalse(wouldPublishAfterReplacement)
        assertTrue(job.isCancelled)
    }

    @Test fun removedReplacedMismatchedAndSignedOutSourcesNeverDispatch() = runTest {
        var calls = 0
        val source = FakeSource("target") { calls++; SourceResult.Success(emptyList()) }
        val replacement = FakeSource("target")
        val gated = FakeSource("gated", SourceCapabilities(supportComic = true, searchRequiresLogin = true)) {
            calls++
            SourceResult.Success(emptyList())
        }
        suspend fun retry(s: FakeSource, row: String = s.id, kind: String = "comic", active: BookSource? = s) {
            retryAggregateGroup(s, "title", listOf("alias"), kind, failed(row), runner(), { true }, { active }) {
                fail("Ineligible source unexpectedly emitted " + it.sourceId)
            }
        }
        retry(source, active = null)
        retry(source, active = replacement)
        retry(source, kind = "novel")
        retry(source, row = "different")
        retry(gated)
        assertEquals(0, calls)
        assertEquals(1, gated.loginChecks)
    }

    @Test fun deactivatedAdapterCannotPublishLateHitsAndLoadingClears() = runTest {
        val source = FakeSource("target") { delay(1000); SourceResult.Success(listOf(book(it))) }
        var active: BookSource? = source
        val original = failed(source.id)
        val events = mutableListOf<LibraryUiState.AggregateGroup>()
        launch {
            retryAggregateGroup(source, "title", emptyList(), "comic", original, runner(), { true }, { active }, { events += it })
        }
        runCurrent()
        active = null
        advanceUntilIdle()
        assertEquals(listOf(original.copy(loading = true), original), events)
    }
}
