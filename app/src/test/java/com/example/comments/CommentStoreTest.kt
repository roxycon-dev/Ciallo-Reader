package com.example.comments

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class CommentStoreTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun bindingsPersistUpdateDisableAndClear() = runBlocking {
        val file = File(directory.root, "bindings.json")
        var now = 50L
        val first = CommentBindingStore(file) { now }
        val binding = CommentSourceBinding("local", "weread", "微信读书", "123", "书名", "作者")
        first.save(binding)
        assertEquals(binding.copy(updatedAtMs = 50L), CommentBindingStore(file).get("local"))
        now++
        val shifted = first.updateChapterOffset("local", -1)
        assertEquals(-1, shifted?.chapterOffset)
        assertEquals(51L, shifted?.updatedAtMs)
        assertTrue(first.setDisabled("local", true)?.disabled == true)
        assertTrue(CommentBindingStore(file).get("local")?.disabled == true)
        first.clear("local")
        assertNull(CommentBindingStore(file).get("local"))
        first.setDisabled("unbound", true)
        assertTrue(first.get("unbound")?.disabled == true)
        first.setDisabled("unbound", false)
        assertNull(first.get("unbound"))
    }

    @Test fun cacheUsesSeparateTtlsAndHandlesClockRollback() = runBlocking {
        val file = File(directory.root, "cache.json")
        var now = 1_000L
        fun open() = CommentCacheStore(file, summaryTtlMs = 100, pageTtlMs = 50, now = { now })
        val summary = ChapterCommentSummary("p", "source", "book", "chapter", fetchedAtMs = now)
        val page = NovelCommentPage(listOf(NovelCommentItem("1", "a", content = "content", providerId = "p",
            replies = listOf(NovelCommentReply("r", "b", "a", "reply")),
            highlightAvatars = listOf("https://example.com/reader"))), true, "next", 9)
        val original = open()
        original.putSummary("summary", summary)
        original.putPage("page", page)
        val reloaded = open()
        assertEquals(summary, reloaded.getSummary("summary"))
        assertEquals(page, reloaded.getPage("page", "p"))
        now += 50
        assertNull(reloaded.getPage("page", "p"))
        assertEquals(summary, reloaded.getSummary("summary"))
        now += 50
        assertNull(open().getSummary("summary"))
        now = 999
        assertNull(open().getSummary("summary"))
    }

    @Test fun cacheEvictsLeastRecentlyUsedAcrossTypesAndPersistsEviction() = runBlocking {
        val file = File(directory.root, "lru.json")
        val store = CommentCacheStore(file, maxEntries = 2)
        val summary = ChapterCommentSummary("p", "source", "book", "chapter")
        store.putSummary("keep", summary)
        store.putPage("old", NovelCommentPage(emptyList()))
        assertEquals(summary, store.getSummary("keep"))
        store.putPage("new", NovelCommentPage(emptyList()))
        val restored = CommentCacheStore(file, maxEntries = 2)
        assertNull(restored.getPage("old", "p"))
        assertEquals(summary, restored.getSummary("keep"))
        assertNotNull(restored.getPage("new", "p"))
    }
}
