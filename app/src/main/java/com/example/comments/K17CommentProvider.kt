package com.example.comments

import com.example.source.SharedHttpTransport
import com.example.source.SourceException
import com.example.source.SourceResult
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import java.util.concurrent.TimeUnit

class K17CommentProvider internal constructor(
    client: OkHttpClient,
    private val host: HttpUrl,
    minimumIntervalMs: Long = 400,
) : NovelCommentProvider {
    constructor() : this(SharedHttpTransport.builder().callTimeout(15, TimeUnit.SECONDS).build(),
        "https://www.17k.com/".toHttpUrl())

    override val id = "17k"
    override val name = "17K小说网"
    override val supportsAutoMatch = true
    private val transport = CommentHttp(client, name, minimumIntervalMs)

    override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> = commentResult(name) {
        val query = keyword.trim().take(120)
        if (query.isEmpty()) return@commentResult emptyList()
        val url = host.newBuilder().addPathSegments("ck/book/search").addQueryParameter("keyword", query)
            .addQueryParameter("page", "1").addQueryParameter("num", "10").build()
        fetch(url).getJSONObject("data").getJSONArray("lists").objects().mapNotNull { row ->
            val bookId = row.stringOrNull("id")?.takeIf(::isNumericCommentId) ?: return@mapNotNull null
            val title = row.stringOrNull("bookName") ?: return@mapNotNull null
            CommentRemoteBook(id, name, bookId, title, row.stringOrNull("authorPenName").orEmpty(),
                row.stringOrNull("coverImg")?.let(host::resolve)?.toString(),
                Jsoup.parseBodyFragment(row.stringOrNull("introduction").orEmpty()).text())
        }.distinctBy { it.bookId }
    }

    override suspend fun getChapters(bookId: String): SourceResult<List<CommentRemoteChapter>> = commentResult(name) {
        listOf(CommentRemoteChapter(requireNumericCommentId(bookId, name), "全书讨论", 0))
    }

    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String) = commentResult(name) {
        val page = getBookReviews(bookId, null).commentValue()
        ChapterCommentSummary(id, name, bookId, chapterId.ifBlank { bookId },
            bookReviewCount = page.totalCount ?: page.items.size)
    }

    override suspend fun getBookReviews(bookId: String, cursor: String?) = commentResult(name) {
        val page = commentPageNumber(cursor, name)
        val url = host.newBuilder().addPathSegments("ck/group/thread").addQueryParameter("type", "0")
            .addQueryParameter("page", page.toString()).addQueryParameter("num", "20")
            .addQueryParameter("bookId", requireNumericCommentId(bookId, name)).build()
        val json = fetch(url, requireStatus = true)
        val items = discussionRows(json).mapNotNull(::thread).distinctBy { it.id }
        val next = nextCursor(json, page, items.size)
        NovelCommentPage(items, next != null, next,
            (json.optJSONObject("pagination") ?: json).intOrNull("totalNum")?.coerceAtLeast(0))
    }

    override suspend fun getCommentReplies(
        bookId: String, chapterId: String, commentId: String, paragraphAnchorId: String?, cursor: String?,
    ) = commentResult(name) {
        val ids = commentId.split(':')
        if (ids.size != 2) throw SourceException.ParseError("17K讨论 ID 无效")
        val (groupId, threadId) = ids.map { requireNumericCommentId(it, name) }
        val page = commentPageNumber(cursor, name)
        val url = host.newBuilder().addPathSegments("ck/thread").addPathSegment(threadId).addPathSegment("reply")
            .addQueryParameter("groupId", groupId).addQueryParameter("page", page.toString()).build()
        val json = fetch(url)
        val items = discussionRows(json).mapNotNull { row ->
            val replyId = row.stringOrNull("id") ?: return@mapNotNull null
            val content = row.stringOrNull("content") ?: return@mapNotNull null
            NovelCommentReply(replyId, row.optJSONObject("userInfo")?.stringOrNull("nickName").orEmpty(),
                content = content, likes = likes(row), createdAtText = row.stringOrNull("createTime"))
        }.distinctBy { it.id }
        NovelCommentReplyPage(items, nextCursor(json, page, items.size))
    }

    private fun thread(row: JSONObject): NovelCommentItem? {
        val threadId = row.stringOrNull("id")?.takeIf(::isNumericCommentId) ?: return null
        val groupId = row.stringOrNull("groupId")?.takeIf(::isNumericCommentId)
        val content = listOfNotNull(row.stringOrNull("title"), row.stringOrNull("summary") ?: row.stringOrNull("content"))
            .map(String::trim).distinct().joinToString("\n\n").takeIf(String::isNotBlank) ?: return null
        val user = row.optJSONObject("userInfo")
        val avatar = (user?.stringOrNull("avatarUrl") ?: user?.stringOrNull("headImg"))?.let(host::resolve)?.toString()
        val replyCount = row.count("replyCount")
        return NovelCommentItem(groupId?.let { "$it:$threadId" } ?: threadId, user?.stringOrNull("nickName").orEmpty(),
            avatar, content, likes = likes(row), replyCount = replyCount,
            createdAtText = row.stringOrNull("createTime"), providerId = id, hasReplies = replyCount > 0,
            canLoadMoreReplies = groupId != null && replyCount > 0)
    }

    private fun discussionRows(json: JSONObject): List<JSONObject> =
        if (json.isNull("data") && json.intOrNull("totalNum") == 0) emptyList()
        else json.getJSONArray("data").objects()

    private fun likes(row: JSONObject) = row.intOrNull("likeCount")?.coerceAtLeast(0) ?: row.count("praiseCount")

    private suspend fun fetch(url: HttpUrl, requireStatus: Boolean = false): JSONObject {
        val response = transport.json(
            Request.Builder().url(url)
                .header("User-Agent", COMMENT_DESKTOP_USER_AGENT)
                .header("Accept", "application/json").build(),
        )
        val code = response.optJSONObject("status")?.intOrNull("code")
        if ((requireStatus || code != null) && code != 0) {
            throw SourceException.ParseError("17K接口返回异常")
        }
        return response
    }

    private fun hasMore(json: JSONObject, page: Int): Boolean {
        val paging = json.optJSONObject("pagination") ?: json
        return paging.flag("hasMore") || (paging.intOrNull("curPage") ?: page) < paging.count("totalPage")
    }

    private fun nextCursor(json: JSONObject, page: Int, size: Int): String? =
        (page + 1).toString().takeIf { size > 0 && hasMore(json, page) }
}
