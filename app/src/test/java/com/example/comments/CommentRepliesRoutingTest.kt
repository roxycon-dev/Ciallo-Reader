package com.example.comments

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
class CommentRepliesRoutingTest {
    @get:Rule val directory = TemporaryFolder()

    @Test fun usesRemoteItemRoutesAfterSourceIsDisabled() = runBlocking {
        var routed: List<String?>? = null
        val qidian = TestAggregateProvider("qidian", replies = { book, chapter, id, anchor, cursor ->
            routed = listOf(book, chapter, id, anchor, cursor)
            SourceResult.Success(NovelCommentReplyPage(listOf(NovelCommentReply("reply", "A", content = "Reply"))))
        })
        val repo = NovelCommentRepository(CommentBindingStore(directory.root.resolve("bindings")),
            CommentCacheStore(directory.root.resolve("cache")), listOf(qidian), providerEnabled = { it != "qidian" })
        val bundle = ChapterCommentUiBundle(summary = ChapterCommentSummary("weread", "WeRead", "otherBook", "otherChapter"))
        val item = NovelCommentItem("comment", "A", content = "Comment", providerId = "qidian",
            paragraphAnchorId = "anchor", remoteBookId = "book", remoteChapterId = "chapter")
        assertEquals("reply", repo.loadCommentReplies(bundle, item, "2").commentValue().items.single().id)
        assertEquals(listOf("book", "chapter", "comment", "anchor", "2"), routed)
        val unknown = item.copy(providerId = "unknown")
        assertEquals(ProviderStatus.UNAVAILABLE, repo.loadCommentReplies(bundle, unknown).commentValue().status)
    }

    @Test fun legacyItemsFallBackToTheirSourceSummary() = runBlocking {
        var routed: Pair<String, String>? = null
        val source = TestAggregateProvider("qidian", replies = { book, chapter, _, _, _ ->
            routed = book to chapter
            SourceResult.Success(NovelCommentReplyPage(emptyList()))
        })
        val repo = NovelCommentRepository(CommentBindingStore(directory.root.resolve("bindings")),
            CommentCacheStore(directory.root.resolve("cache")), listOf(source))
        val bundle = ChapterCommentUiBundle(sourceSummaries = mapOf("qidian" to ChapterCommentSummary("qidian", "Q", "7", "42")))
        repo.loadCommentReplies(bundle, NovelCommentItem("i", "A", content = "Comment", providerId = "qidian")).commentValue()
        assertEquals("7" to "42", routed)
    }
}
