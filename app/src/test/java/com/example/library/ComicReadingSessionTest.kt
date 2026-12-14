package com.example.library

import com.example.source.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ComicReadingSessionTest {
    private class Fixture(val label: String, val loginGated: Boolean = false) : ComicSource {
        override val id = "shared"
        override val name = "Fixture"
        override val capabilities = SourceCapabilities(supportComic = true,
            searchRequiresLogin = loginGated, downloadRequiresLogin = loginGated)
        var loggedIn = true
        var pageLoads = 0
        var searches = 0
        var headerRevision = 0
        var headerGate: CompletableDeferred<Unit>? = null
        override suspend fun search(keyword: String): SourceResult<List<SearchBook>> {
            searches++
            return if (!loggedIn) SourceResult.Error(SourceException.LoginRequired)
                else SourceResult.Success(listOf(SearchBook(label, id, keyword, "")))
        }
        override suspend fun getChapters(bookId: String) = SourceResult.Success(listOf(ComicChapter("1", "one")))
        override suspend fun getChapterImages(chapterId: String): SourceResult<List<String>> {
            pageLoads++
            return SourceResult.Success((1..3).map { "$label/$chapterId/$it" })
        }
        override suspend fun getChapterImageHeaders(chapterId: String, urls: List<String>): Map<String, Map<String, String>> {
            headerGate?.await()
            val revision = ++headerRevision
            return urls.associateWith { mapOf("X-Test-Page" to "$label-$chapterId-$revision") }
        }
        override suspend fun getDetail(bookId: String) = SourceResult.Error(SourceException.BookNotFound)
        override suspend fun getDownloadInfo(bookId: String) = SourceResult.Error(SourceException.BookNotFound)
        override suspend fun login(credential: LoginCredential) = SourceResult.Success(false)
        override suspend fun logout() { loggedIn = false }
        override suspend fun isLoggedIn() = loggedIn
    }

    @Test fun accountLogoutInvalidatesSearchAndAliasesCannotHideTheLoginRequirement() = runTest {
        val source = Fixture("private", loginGated = true)
        val searches = SourceSearchCoordinator(spacingMs = 0)
        assertNotNull(searches.search(source, "same").getOrNull())
        source.logout()
        val runner = ComicAggregateSearch(StandardTestDispatcher(testScheduler), searches = searches)
        val updates = mutableListOf<LibraryUiState.AggregateGroup>()
        runner.search(listOf(source), "same", { listOf("alias", "another") }) { updates += it }
        assertEquals(2, source.searches)
        assertSame(SourceException.LoginRequired, updates.single().failure)
        assertFalse(updates.single().loading)
        assertTrue(updates.single().books.isEmpty())
    }

    @Test fun prefetchedUrlsAndHeadersPublishTogetherAndNeverCrossAdapterInstancesOrBooks() = runTest {
        val warm = mutableListOf<String>()
        val prefetch = ComicChapterPrefetch(this, StandardTestDispatcher(testScheduler)) { url, headers ->
            warm += "$url:" + headers.getValue("X-Test-Page")
        }
        val first = Fixture("first")
        val chapter = ComicChapter("1", "one")
        prefetch.enqueue(first, "book", chapter)
        prefetch.enqueue(first, "book", chapter)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("first/1/1:first-1-1", "first/1/2:first-1-1"), warm)
        val gate = CompletableDeferred<Unit>()
        first.headerGate = gate
        val pending = async { prefetch.load(first, "book", chapter).getOrNull()!! }
        testScheduler.runCurrent()
        assertFalse(pending.isCompleted)
        gate.complete(Unit)
        val loaded = pending.await()
        assertEquals(1, first.pageLoads)
        assertEquals("first-1-2", loaded.headers.getValue(loaded.urls.first())["X-Test-Page"])
        prefetch.enqueue(first, "book", chapter)
        testScheduler.advanceUntilIdle()
        val second = Fixture("replacement")
        val replaced = prefetch.load(second, "book", chapter).getOrNull()!!
        assertEquals("replacement/1/1", replaced.urls.first())
        prefetch.load(first, "different", chapter)
        assertEquals(3, first.pageLoads)
    }

    @Test fun cancellationBeforeHeadersCannotLeaveABlockedKeyOrWarmWrongPages() = runTest {
        val warm = mutableListOf<String>()
        val prefetch = ComicChapterPrefetch(this, StandardTestDispatcher(testScheduler)) { url, _ -> warm += url }
        val source = Fixture("site")
        val chapter = ComicChapter("2", "two")
        source.headerGate = CompletableDeferred()
        prefetch.enqueue(source, "book", chapter)
        testScheduler.runCurrent()
        prefetch.clear()
        source.headerGate = null
        prefetch.enqueue(source, "book", chapter)
        testScheduler.advanceUntilIdle()
        assertEquals(2, source.pageLoads)
        assertEquals(listOf("site/2/1", "site/2/2"), warm)
    }

    @Test fun prefetchDoesNotVisitExternalOrLoginProtectedPagesAndEvictsTheOldestChapter() = runTest {
        val prefetch = ComicChapterPrefetch(this, StandardTestDispatcher(testScheduler)) { _, _ -> }
        val source = Fixture("site")
        val gated = Fixture("gated", loginGated = true)
        val one = ComicChapter("1", "one")
        prefetch.enqueue(source, "book", one.copy(external = true))
        prefetch.enqueue(gated, "book", one)
        testScheduler.advanceUntilIdle()
        assertEquals(0, source.pageLoads + gated.pageLoads)
        for (id in 1..7) prefetch.enqueue(source, "book", one.copy(id = id.toString()))
        testScheduler.advanceUntilIdle()
        prefetch.load(source, "book", one.copy(id = "7"))
        assertEquals(7, source.pageLoads)
        prefetch.load(source, "book", one)
        assertEquals(8, source.pageLoads)
    }
}
