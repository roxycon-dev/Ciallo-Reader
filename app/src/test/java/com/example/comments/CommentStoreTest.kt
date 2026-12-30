package com.example.comments

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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

    @Test fun legacyJsonDefaultsAndNewFieldsRoundTripOnDisk() = runBlocking {
        val file = directory.root.resolve("legacy-bindings.json")
        file.writeText("""[{"localBookKey":"local","providerId":"weread","providerName":"微信读书",
            "remoteBookId":"123","remoteBookTitle":"书名","updatedAtMs":9}]""")
        val store = CommentBindingStore(file)
        val auto = requireNotNull(store.get("local"))
        assertFalse(auto.manual)
        assertTrue(store.saveMatch(auto).manual)
        assertTrue(requireNotNull(CommentBindingStore(file).get("local")).manual)

        val old = JSONObject().put("paragraphSummaries", JSONArray("""[{"quoteText":"引用","count":1}]"""))
            .put("quotedComments", JSONArray("""[{"id":"old","content":"想法"}]"""))
        val summary = CommentJson.summary(old, "weread", "微信读书", "123", "12")
        assertEquals(PillKind.COMMENT, summary.paragraphSummaries.single().pillKind)
        assertNull(summary.paragraphSummaries.single().chapterUid)
        assertNull(summary.quotedComments.single().quoteRange)

        val cacheFile = directory.root.resolve("pill-cache.json")
        val current = summary.copy(
            paragraphSummaries = listOf(summary.paragraphSummaries.single().copy(
                pillKind = PillKind.HIGHLIGHT, quoteRange = "5-15", chapterUid = 12)),
            quotedComments = listOf(summary.quotedComments.single().copy(quoteRange = "6-12", chapterUid = 12)),
        )
        CommentCacheStore(cacheFile).putSummary("new", current)
        assertEquals(current, CommentCacheStore(cacheFile).getSummary("new"))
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
