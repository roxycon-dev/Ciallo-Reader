package com.example.comments

import com.example.source.js.JsComicSource
import com.example.source.js.JsNovelCommentBridge
import com.example.source.js.JsSourceKind
import kotlinx.coroutines.runBlocking
import org.robolectric.RuntimeEnvironment
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class JsNovelCommentBridgeTest {
    @Test fun summaryMapsAllAnchorsAndOverridesSourceIdentity() {
        val json = JSONObject("""
            {"providerId":"ignored","chapterCommentCount":23,"bookReviewCount":7,"fetchedAtMs":100,"notice":"提示",
             "paragraphSummaries":[{"paragraphIndex":0,"quoteText":null,"count":4,"anchorId":"0","hotPreview":"热评"},
               {"quoteText":"摘录","count":9},{"count":12}],
             "highlights":[{"id":"hi","author":"读者","content":"正文","quoteText":"摘录","isHot":true,"chapterTitle":"第7章 白莲洞"}]}
        """.trimIndent())
        val summary = JsNovelCommentBridge.summary(json, "js_test", "Test", "book", "compound")
        assertEquals("js_test", summary.providerId)
        assertEquals("compound", summary.remoteChapterId)
        assertEquals(100L, summary.fetchedAtMs)
        assertEquals(23, summary.chapterCommentCount)
        assertEquals(7, summary.bookReviewCount)
        assertEquals("提示", summary.notice)
        assertEquals(listOf(ParagraphCommentSummary(0, null, 4, "0", "热评"),
            ParagraphCommentSummary(null, "摘录", 9)), summary.paragraphSummaries)
        assertEquals("js_test", summary.highlights.single().providerId)
        assertTrue(summary.highlights.single().isHot)
        val cached = CommentJson.summary(CommentJson.summary(summary), "js_test", "Test", "book", "compound")
        assertEquals("第7章 白莲洞", cached.highlights.single().chapterTitle)
    }

    @Test fun pageParsesRepliesAndRejectsMissingItems() {
        val page = JsNovelCommentBridge.page(JSONObject("""
            {"items":[{"id":"one","author":"甲","avatarUrl":"https://example.test/avatar",
             "content":"甲的评论","likes":3,"replyCount":2,"createdAtText":"昨天","isAuthor":1,
             "replies":[{"id":"r","author":"乙","replyToAuthor":"甲","content":"回复","likes":1}]}],
             "hasMore":1,"nextCursor":"opaque","totalCount":"10"}
        """.trimIndent()), "js_test")
        val item = page.items.single()
        assertEquals("js_test", item.providerId)
        assertEquals(3, item.likes)
        assertEquals(2, item.replyCount)
        assertEquals("昨天", item.createdAtText)
        assertTrue(item.isAuthor)
        assertEquals(NovelCommentReply("r", "乙", "甲", "回复", 1), item.replies.single())
        assertTrue(page.hasMore)
        assertEquals("opaque", page.nextCursor)
        assertEquals(10, page.totalCount)
        assertThrows(org.json.JSONException::class.java) { JsNovelCommentBridge.page(JSONObject(), "p") }
        assertFalse(JsNovelCommentBridge.page(JSONObject("""{"items":[],"hasMore":true}"""), "p").hasMore)
    }

    @Test fun bookReviewHookTakesOnlyBookAndCursor() = runBlocking {
        val source = JsComicSource(RuntimeEnvironment.getApplication(), JsSourceKind.NOVEL, "fanqie") { call ->
            if ("hasNovelComments:" in call) {
                assertTrue(call.contains("src.novel?.loadBookReviews"))
                """{"ok":true,"data":{"hasNovelComments":true}}"""
            } else {
                assertTrue(call.contains("src.novel?.loadBookReviews"))
                assertTrue(call.contains("""fn.call(src, "book", "20")"""))
                """{"ok":true,"data":{"items":[{"id":"7410004521599910718","author":"甲","content":"好看",
                    "ratingOutOfTen":8,"hasReplies":true}],"totalCount":27144,"nextCursor":"40","hasMore":true}}"""
            }
        }
        val page = source.getBookReviews("book", "20").commentValue()
        val binding = CommentSourceBinding("local", source.id, source.name, "book", "书")
        assertEquals(listOf(binding), listOf(binding).reviewScoped())
        assertEquals(source.id, page.items.single().providerId)
        assertEquals(8, page.items.single().ratingOutOfTen)
        assertTrue(page.items.single().hasReplies)
        assertEquals("40", page.nextCursor)
        assertEquals(27144, page.totalCount)
    }

    @Test fun invocationQuotesIdsAndUsesNullForAbsentParameters() {
        val book = "book\\\"\n1"
        val args = listOf(book, "ch", 0, null, "a\u0001b")
        val call = JsNovelCommentBridge.invocation("loadParagraphComments", args)
        assertTrue(call.contains("src.novel?.loadParagraphComments"))
        assertTrue(call.contains("fn.call(src, ${JSONObject.quote(book)}, \"ch\", 0, null, ${JSONObject.quote("a\u0001b")})"))
        assertTrue(JsNovelCommentBridge.hooks.all { JsNovelCommentBridge.probe.contains(it) })
        assertThrows(IllegalArgumentException::class.java) { JsNovelCommentBridge.invocation("delete", emptyList()) }
    }
}
