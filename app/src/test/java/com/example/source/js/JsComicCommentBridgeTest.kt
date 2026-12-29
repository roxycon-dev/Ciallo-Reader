package com.example.source.js

import com.example.comments.commentValue
import com.example.source.SourceResult
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class JsComicCommentBridgeTest {
    @Test fun parsesWnacgRowsAndUsesTenItemPagination() {
        val base = "https://mirror.example"
        val empty = JsComicCommentBridge.parseWnacgHtml("""<div class="plEmpty">Empty</div>""", base, "js_wnacg", 1)
        assertTrue(empty.items.isEmpty())
        assertFalse(empty.hasMore)
        assertNull(empty.nextCursor)
        val avatars = listOf("userpic/abc.jpg", "/userpic/abc.jpg", "//cdn.example/a", "https://cdn.example/b")
        val fragment = avatars.mapIndexed { index, url -> wnacgRow(63979 + index, url) }.joinToString("") +
            """<div class="plItem"><div class="plText"> </div></div>"""
        val shortPage = JsComicCommentBridge.parseWnacgHtml(fragment, base, "js_wnacg", 3)
        assertEquals(listOf("$base/userpic/abc.jpg", "$base/userpic/abc.jpg", "https://cdn.example/a", "https://cdn.example/b"),
            shortPage.items.map { it.avatarUrl })
        val item = shortPage.items.first()
        assertEquals(listOf("63979", "Reader", "2026-12-29", "Text & more", "js_wnacg"),
            listOf(item.id, item.author, item.createdAtText, item.content, item.providerId))
        assertEquals(12, item.likes)
        assertFalse(item.hasReplies || item.canLoadMoreReplies)
        assertFalse(shortPage.hasMore)
        assertNull(shortPage.nextCursor)
        val fullPage = JsComicCommentBridge.parseWnacgHtml(
            (1..10).joinToString("") { wnacgRow(it) }, base, "js_wnacg", 3,
        )
        assertEquals(10, fullPage.items.size)
        assertTrue(fullPage.hasMore)
        assertEquals("4", fullPage.nextCursor)
    }

    @Test fun builtInWnacgWithoutScriptHookUsesFragmentForBookAndSummary() = runBlocking {
        val runtime = Fixture(book = false, chapter = false)
        val source = runtime.source("wnacg")
        assertTrue(source.probeNovelComments())
        assertTrue(source.supportsNovelComments)
        assertEquals("Text & more", source.getBookReviews("aid-123", "2").commentValue().items.single().content)
        val summary = source.getChapterCommentSummary("aid-123", "episode").commentValue()
        assertEquals(1, summary.bookReviewCount)
        assertEquals(0, summary.chapterCommentCount)
        assertTrue(source.getCommentReplies("aid-123", "episode", "63979") is SourceResult.Error)
        val request = JsComicCommentBridge.wnacgBookInvocation("aid-123", 2)
        assertTrue(request in runtime.calls)
        assertTrue(request.contains("Network.get(baseUrl + \"/?ctl=comment&act=frag&aid="))
        assertTrue(request.contains("Referer: baseUrl + \"/comment-index-aid-\""))
        assertTrue(request.contains("&sort=hot&page=2"))
        assertTrue(runtime.calls.none { it.startsWith("src.comic.loadInfo") })
    }

    @Test fun wnacgFavorsTheSyncedHookAndDoesNotGiveTheFallbackToImports() = runBlocking {
        val synced = Fixture(book = true, chapter = false)
        assertEquals("Book", synced.source("wnacg").getBookReviews("123").commentValue().items.single().content)
        assertTrue(synced.calls.contains("""src.comic.loadComments.call(src, "123", null, 1, null)"""))
        assertTrue(synced.calls.none { it.contains("ctl=comment") })
        val imported = Fixture(book = false, chapter = false)
        assertFalse(imported.source("wnacg", importedClassName = "CustomSource").probeNovelComments())
    }

    @Test fun manwabaCachedScriptFallbackLoadsWorkAndChapterWithEmbeddedReplies() = runBlocking {
        val runtime = Fixture(book = false, chapter = false)
        val source = runtime.source("manwaba")
        assertTrue(source.probeNovelComments())
        val work = source.getBookReviews("17").commentValue()
        assertEquals(125, work.totalCount)
        assertEquals("2", work.nextCursor)
        val root = work.items.single()
        assertEquals(listOf("17", "Reader", "Work", "2026-12-29", "https://example.org/avatar"),
            listOf(root.id, root.author, root.content, root.createdAtText, root.avatarUrl))
        assertEquals(3, root.likes)
        assertEquals(2, root.replyCount)
        assertTrue(root.hasReplies)
        assertFalse(root.canLoadMoreReplies)
        assertEquals(listOf("Reply", "Nested"), root.replies.map { it.content })
        assertEquals(listOf(2, 1), root.replies.map { it.likes })
        val chapter = source.getChapterComments("17", "17\u000143", "2").commentValue()
        assertEquals("Chapter", chapter.items.single().content)
        assertEquals("3", chapter.nextCursor)
        val summary = source.getChapterCommentSummary("17", "17\u000143").commentValue()
        assertEquals(125, summary.bookReviewCount)
        assertEquals(125, summary.chapterCommentCount)
        assertTrue(source.getChapterComments("17", "18\u000143") is SourceResult.Error)
        val workCall = JsComicCommentBridge.manwabaInvocation("17", null, 1)
        val chapterCall = JsComicCommentBridge.manwabaInvocation("17", "43", 2)
        assertTrue(workCall in runtime.calls && chapterCall in runtime.calls)
        assertTrue(workCall.contains("src.api || \"https://www.manwacs.cc/api\""))
        assertTrue(workCall.contains("&page=1&page_size=20"))
        assertTrue(chapterCall.contains("&page=2&page_size=20"))
        assertTrue(chapterCall.contains("\"&chapter_id=\" + encodeURIComponent(chapter) + \"&sort=time\""))
        assertTrue(runtime.calls.none { it.startsWith("src.comic.loadInfo") })
    }

    @Test fun manwabaUsesSyncedHooksIndependentlyAndDoesNotGiveTheFallbackToImports() = runBlocking {
        val runtime = Fixture(book = true, chapter = false)
        val source = runtime.source("manwaba")
        val work = source.getBookReviews("17").commentValue().items.single()
        assertEquals("Reply", work.replies.single().content)
        assertFalse(work.canLoadMoreReplies)
        assertEquals("Chapter", source.getChapterComments("17", "43").commentValue().items.single().content)
        assertTrue(runtime.calls.contains("""src.comic.loadComments.call(src, "17", null, 1, null)"""))
        assertTrue(runtime.calls.contains(JsComicCommentBridge.manwabaInvocation("17", "43", 1)))
        assertFalse(Fixture(book = false, chapter = false).source("manwaba", importedClassName = "CustomSource").probeNovelComments())

        val synced = Fixture(book = true, chapter = true)
        val chapter = synced.source("manwaba").getChapterComments("17", "43").commentValue().items.single()
        assertEquals("Reply", chapter.replies.single().content)
        assertTrue(synced.calls.contains("""src.comic.loadChapterComments.call(src, "17", "43", 1, null)"""))
        assertTrue(synced.calls.none { it.contains("Network.get") })
    }

    @Test fun bookPageFiltersBlankRowsAndMapsThreadMetadata() {
        val data = JSONObject("""{"comments":[
            {"id":17,"userName":"Reader","avatar":"https://example.org/a","content":" Review ",
             "time":"2026-12-29","replyCount":3,"voteUp":4},
            {"id":"   ","name":"Guest","avatar":"data:image/png,","content":"Note","time":"null",
             "replyCount":2,"likes":-5},
            {"id":"blank","content":"  "},{"content":null},null
        ],"maxPage":3,"totalCount":10}""")
        val page = JsComicCommentBridge.parsePage(data, "js_fixture", 2, allowReplies = true)
        val (root, fallback) = page.items
        assertEquals(2, page.items.size)
        assertEquals("17", root.id)
        assertEquals("Reader", root.author)
        assertEquals("https://example.org/a", root.avatarUrl)
        assertEquals("Review", root.content)
        assertEquals("2026-12-29", root.createdAtText)
        assertEquals(3, root.replyCount)
        assertEquals(4, root.likes)
        assertTrue(root.hasReplies && root.canLoadMoreReplies)
        assertEquals("js_fixture", root.providerId)
        assertEquals("js_fixture:2:1:${"Note".hashCode()}", fallback.id)
        assertEquals("Guest", fallback.author)
        assertNull(fallback.avatarUrl)
        assertNull(fallback.createdAtText)
        assertEquals(0, fallback.likes)
        assertTrue(fallback.hasReplies)
        assertFalse(fallback.canLoadMoreReplies)
        assertEquals(10, page.totalCount)
        assertEquals("3", page.nextCursor)
        assertFalse(JsComicCommentBridge.parsePage(data, "js_fixture", 3, true).hasMore)
    }

    @Test fun chapterListUsesPageSizeFallbackAndDisablesRemoteReplies() {
        val rows = JSONArray()
        repeat(20) { index ->
            rows.put(JSONObject().put("id", index).put("content", "Chapter roast").put("replyCount", 1))
        }
        val data = JSONObject().put("list", rows)
        val page = JsComicCommentBridge.parsePage(data, "js_copy_manga", 1, allowReplies = false)
        assertEquals(20, page.items.size)
        assertTrue(page.items.first().hasReplies)
        assertFalse(page.items.first().canLoadMoreReplies)
        assertEquals("2", page.nextCursor)
        rows.remove(19)
        assertNull(JsComicCommentBridge.parsePage(data, "js_copy_manga", 1, false).nextCursor)
        assertFalse(JsComicCommentBridge.parsePage(JSONObject("""{"comments":[],"maxPage":2}"""), "js", 1, false).hasMore)
    }

    @Test fun repliesUseExplicitMaxPageAndFilterBlanks() {
        val data = JSONObject("""{"comments":[{"id":18,"userName":"Guest","content":" Reply ","time":123},
            {"userName":"Guest","content":" "}],"maxPage":2}""")
        val page = JsComicCommentBridge.parseReplies(data, "js_fixture", 1)
        val reply = page.items.single()
        assertEquals(listOf("18", "Guest", "Reply", "123"), listOf(reply.id, reply.author, reply.content, reply.createdAtText))
        assertEquals("2", page.nextCursor)
        assertNull(JsComicCommentBridge.parseReplies(data, "js_fixture", 2).nextCursor)
    }

    @Test fun invocationsQuoteIdsAndKeepTheSourceReceiver() {
        assertEquals("""src.comic.loadComments.call(src, "book\"id", null, 2, "reply\\id")""",
            JsComicCommentBridge.bookInvocation("book\"id", null, 2, "reply\\id"))
        assertEquals("""src.comic.loadChapterComments.call(src, "book", "episode", 1, null)""",
            JsComicCommentBridge.chapterInvocation("book", "episode", 1))
        assertEquals("""src.comic.loadChapterComments.call(src, "book", "episode", 3, "17")""",
            JsComicCommentBridge.chapterInvocation("book", "episode", 3, "17"))
    }

    @Test fun sourceProbesBothHooksAndRoutesSourceEpisodeAndBookThreads() = runBlocking {
        val runtime = Fixture(book = true, chapter = true)
        val source = runtime.source()
        assertFalse(source.supportsNovelComments)
        assertTrue(source.probeNovelComments())
        assertTrue(source.supportsNovelComments)
        val probe = runtime.calls.single()
        assertTrue(probe.contains(JsComicCommentBridge.probeBook))
        assertTrue(probe.contains(JsComicCommentBridge.probeChapter))
        assertEquals("book\u0001e1", source.getChapters("book").commentValue().single().id)
        val summary = source.getChapterCommentSummary("book", "book\u0001e1").commentValue()
        assertEquals(1, summary.chapterCommentCount)
        assertEquals(1, summary.bookReviewCount)
        assertTrue(source.getChapterComments("book", "other\u0001e1") is SourceResult.Error)
        assertEquals("Book", source.getBookReviews("book", "2").commentValue().items.single().content)
        assertEquals("Reply", source.getCommentReplies("book", "book\u0001e1", "17").commentValue().items.single().content)
        assertEquals(1, runtime.calls.count { it.contains(".loadInfo") })
        assertTrue(runtime.calls.contains("""src.comic.loadChapterComments.call(src, "book", "e1", 1, null)"""))
        assertTrue(runtime.calls.contains("""src.comic.loadComments.call(src, "book", "sub", 2, null)"""))
        assertTrue(runtime.calls.contains("""src.comic.loadComments.call(src, "book", "sub", 1, "17")"""))
    }

    @Test fun bookOnlySourceCachesAbsentSubIdAcrossConcurrentLoads() = runBlocking {
        val runtime = Fixture(book = true, chapter = false, subId = "null")
        val source = runtime.source()
        val pages = List(3) { async { source.getBookReviews("book").commentValue() } }.awaitAll()
        assertEquals(listOf("Book", "Book", "Book"), pages.map { it.items.single().content })
        assertEquals(1, runtime.calls.count { it.startsWith("src.comic.loadInfo") })
        assertEquals(3, runtime.calls.count { it == """src.comic.loadComments.call(src, "book", null, 1, null)""" })
        assertEquals(0, source.getChapterCommentSummary("book", "episode").commentValue().chapterCommentCount)
        assertTrue(runtime.calls.none { it.startsWith("src.comic.loadChapterComments") })
    }

    @Test fun chapterOnlySourceSkipsMetadataAndEmptyChapterIds() = runBlocking {
        val runtime = Fixture(book = false, chapter = true)
        val source = runtime.source()
        assertTrue(source.probeNovelComments())
        assertEquals(0, source.getChapterCommentSummary("book", "").commentValue().chapterCommentCount)
        assertEquals(1, source.getChapterCommentSummary("book", "e1").commentValue().chapterCommentCount)
        assertTrue(runtime.calls.none { it.startsWith("src.comic.loadInfo") || it.startsWith("src.comic.loadComments") })
        assertFalse(Fixture(book = false, chapter = false).source().probeNovelComments())
    }

    @Test fun oneFailingHookKeepsTheOtherSummaryCount() = runBlocking {
        val runtime = Fixture(book = true, chapter = true, failBook = true)
        val summary = runtime.source().getChapterCommentSummary("book", "e1").commentValue()
        assertEquals(1, summary.chapterCommentCount)
        assertEquals(0, summary.bookReviewCount)
    }

    private class Fixture(
        private val book: Boolean, private val chapter: Boolean, private val subId: String = "\"sub\"",
        private val failBook: Boolean = false,
    ) {
        val calls = mutableListOf<String>()
        fun source(sourceKey: String = "comment_fixture", importedClassName: String? = null) =
            JsComicSource(RuntimeEnvironment.getApplication(), sourceKey = sourceKey, importedClassName = importedClassName) { call ->
            calls += call
            when {
                call.contains("hasComicBookComments:") ->
                    success("""{"hasComicBookComments":$book,"hasComicChapterComments":$chapter}""")
                call.contains("src.comic?.loadInfo") || call.startsWith("src.comic.loadInfo") ->
                    success("""{"title":"Fixture","subId":$subId,"chapters":[{"id":"e1","title":"Episode"}]}""")
                sourceKey == "manwaba" && (call.startsWith("src.comic.loadComments") || call.startsWith("src.comic.loadChapterComments")) ->
                    success("""{"comments":[{"id":17,"content":"Synced","replyCount":1,
                        "replies":[{"id":18,"content":"Reply","userName":"Guest"}]}],"maxPage":1,"totalCount":1}""")
                call.startsWith("src.comic.loadChapterComments") && chapter -> page("Roast")
                call.startsWith("src.comic.loadComments") && failBook -> """{"ok":false,"error":"fixture unavailable"}"""
                call.startsWith("src.comic.loadComments") && book -> page(if (call.endsWith("\"17\")")) "Reply" else "Book")
                call.contains("ctl=comment&act=frag") -> success(JSONObject()
                    .put("baseUrl", "https://mirror.example").put("body", wnacgRow(63979)).toString())
                call.contains("/comments?comic_id=") -> {
                    val content = if (call.contains("const chapter = null")) "Work" else "Chapter"
                    val body = """{"code":200,"data":{"list":[{"id":17,"content":"$content","likes":3,
                        "created_at":"2026-12-29","user":{"nickname":"Reader","avatar":"https://example.org/avatar"},
                        "replies":[{"id":18,"content":"Reply","likes":2,"user":{"nickname":"Guest"},
                                    "replies":[{"id":19,"content":"Nested","likes":1}]}]}],"total":125}}"""
                    success(JSONObject().put("body", body).toString())
                }
                else -> error("Unexpected invocation $call")
            }
        }

        private fun page(content: String) = success("""{"comments":[{"id":17,"content":"$content"}],"maxPage":2}""")
        private fun success(data: String) = """{"ok":true,"data":$data}"""
    }

    private companion object {
        fun wnacgRow(id: Int, avatar: String = "userpic/abc.jpg") = """
            <div class="plItem" data-id="$id" data-uid="748081">
                <img class="plAv" src="$avatar">
                <span class="plName">Reader</span><span class="plTime">2026-12-29</span>
                <div class="plText"> Text &amp; more </div><a class="plUp"><i>12</i></a>
            </div>
        """.trimIndent()
    }
}
