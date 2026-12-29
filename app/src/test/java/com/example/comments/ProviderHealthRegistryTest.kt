package com.example.comments

import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class ProviderHealthRegistryTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun opensAfterThreeFailuresAndClosesAfterTenMinutesOrSuccess() {
        var now = 0L
        val registry = ProviderHealthRegistry { now }
        repeat(2) { registry.recordFailure("test") }
        assertFalse(registry.isCircuitOpen("test"))
        registry.recordSuccess("test")
        repeat(2) { registry.recordFailure("test") }
        assertFalse(registry.isCircuitOpen("test"))
        registry.recordFailure("test")
        assertEquals(setOf("test"), registry.openProviders.value)
        now = 10 * 60_000 - 1L
        assertTrue(registry.isCircuitOpen("test"))
        now++
        assertFalse(registry.isCircuitOpen("test"))
        assertTrue(registry.openProviders.value.isEmpty())
        repeat(3) { registry.recordFailure("test") }
        registry.recordSuccess("test")
        assertFalse(registry.isCircuitOpen("test"))
        assertTrue(registry.openProviders.value.isEmpty())
    }

    @Test fun manualRefreshBypassesTheCircuitAndSuccessClosesIt() = runBlocking {
        var calls = 0
        val provider = object : NovelCommentProvider {
            override val id = "test"
            override val name = "Test"
            override suspend fun searchBooks(keyword: String) =
                if (++calls <= 3) SourceResult.Error(SourceException.NetworkError("offline"))
                else SourceResult.Success(listOf(CommentRemoteBook(id, name, "42", keyword)))

            override suspend fun getChapters(bookId: String) = SourceResult.Success(emptyList<CommentRemoteChapter>())
        }
        val repo = NovelCommentRepository(CommentBindingStore(directory.root.resolve("bindings.json")),
            CommentCacheStore(directory.root.resolve("comments.json")), listOf(provider))
        repeat(3) { assertTrue(repo.searchRemoteBooks(provider.id, "Book $it") is SourceResult.Error) }
        assertTrue(repo.searchRemoteBooks(provider.id, "Blocked") is SourceResult.Error)
        assertEquals(3, calls)
        assertEquals(setOf(provider.id), repo.openCircuitProviders.value)
        assertEquals("42", repo.searchRemoteBooks(provider.id, "Blocked", forceRefresh = true).commentValue().single().bookId)
        assertEquals(4, calls)
        assertTrue(repo.openCircuitProviders.value.isEmpty())
    }
}
