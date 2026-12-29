package com.example.source.impl

import com.example.comments.ChapterCommentSummary
import com.example.comments.CommentHttp
import com.example.comments.NovelCommentItem
import com.example.comments.NovelCommentPage
import com.example.comments.ParagraphCommentSummary
import com.example.comments.commentResult
import com.example.comments.count
import com.example.comments.intOrNull
import com.example.comments.objects
import com.example.comments.stringOrNull
import com.example.source.SourceException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

internal class SfacgCommentGateway(client: OkHttpClient) {
    private val transport = CommentHttp(client, "SF轻小说评论")
    private val origin = "https://api.sfacg.com".toHttpUrl()
    private val snapshotLock = Mutex()
    private val snapshots = LinkedHashMap<String, Snapshot>(16, 0.75f, true)

    private data class Row(val index: Int?, val anchorId: String?, val item: NovelCommentItem)
    private data class Snapshot(val expiresAt: Long, val rows: List<Row>)

    suspend fun summary(bookId: String, chapterId: String) = commentResult("SF轻小说评论") {
        val rows = chapter(chapterId, refresh = true)
        val paragraphs = rows.filter { it.index != null || it.item.quoteText != null }
            .groupBy { Triple(it.index, it.anchorId, it.item.quoteText.takeIf { _ -> it.index == null }) }
            .map { (anchor, comments) ->
                ParagraphCommentSummary(anchor.first, comments.firstNotNullOfOrNull { it.item.quoteText },
                    comments.size, anchor.second)
            }
        ChapterCommentSummary("sfacg", "SF轻小说", bookId, chapterId,
            chapterCommentCount = rows.count { it.index == null && it.item.quoteText == null },
            paragraphSummaries = paragraphs,
            highlights = rows.filter { it.index == null && it.item.quoteText != null }.map { it.item })
    }

    suspend fun paragraph(chapterId: String, index: Int, anchorId: String?, cursor: String?) =
        commentResult("SF轻小说段评") {
            page(chapter(chapterId).filter { it.index == index && (anchorId == null || it.anchorId == anchorId) }
                .map { it.item }, cursor)
        }

    suspend fun chapterComments(chapterId: String, cursor: String?) = commentResult("SF轻小说章评") {
        page(chapter(chapterId).filter { it.index == null && it.item.quoteText == null }.map { it.item }, cursor)
    }

    suspend fun bookReviews(bookId: String, cursor: String?) = commentResult("SF轻小说书评") {
        val id = numericId(bookId, "b")
        val pageNumber = cursor?.toIntOrNull()?.takeIf { it >= 0 }
            ?: if (cursor == null) 0 else throw SourceException.ParseError("SF轻小说书评分页游标无效")
        val json = request("novels/$id/Cmts", "page" to (pageNumber.toLong() + 1).toString(), "size" to "20")
        val rows = rows(json)
        val total = json.optJSONObject("data")?.intOrNull("totalCount") ?: json.intOrNull("totalCount")
        val more = total != null && (pageNumber.toLong() + 1) * 20 < total && rows.isNotEmpty()
        NovelCommentPage(rows.map { it.item }, more, if (more) (pageNumber + 1).toString() else null, total)
    }

    private suspend fun chapter(chapterId: String, refresh: Boolean = false): List<Row> {
        val id = numericId(chapterId, "c")
        return snapshotLock.withLock {
            val now = android.os.SystemClock.elapsedRealtime()
            if (!refresh) snapshots[id]?.takeIf { it.expiresAt > now }?.let { return@withLock it.rows }
            rows(request("chaps/0/$id/tsukkomis")).also {
                snapshots[id] = Snapshot(now + 15 * 60_000L, it)
                if (snapshots.size > 8) snapshots.remove(snapshots.keys.first())
            }
        }
    }

    private fun numericId(value: String, path: String): String {
        val url = value.toHttpUrlOrNull()
        val numeric = if (url == null) value else {
            if (!url.isHttps || url.host !in setOf("m.sfacg.com", "book.sfacg.com", "www.sfacg.com") ||
                url.pathSegments.firstOrNull() != path) throw SourceException.ParseError("SF轻小说标识无效")
            url.pathSegments.filter(String::isNotEmpty).last()
        }
        return numeric.takeIf { it.matches(Regex("[0-9]{1,18}")) }
            ?: throw SourceException.ParseError("SF轻小说标识无效")
    }

    private suspend fun request(path: String, vararg params: Pair<String, String>): JSONObject {
        val url = origin.newBuilder().addPathSegments(path).apply {
            params.forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        val json = transport.json(Request.Builder().url(url).header("Accept", "application/json").build())
        val status = json.optJSONObject("status")?.intOrNull("httpCode") ?: json.intOrNull("code")
        if (status != null && status !in setOf(0, 200)) throw SourceException.ParseError("SF轻小说评论暂不可用")
        return json
    }

    private fun rows(json: JSONObject): List<Row> {
        val rows = when (val data = json.opt("data")) {
            is JSONArray -> data
            is JSONObject -> data.optJSONArray("tsukkomis") ?: data.optJSONArray("items") ?: data.optJSONArray("comments")
            else -> json.optJSONArray("items")
        } ?: throw SourceException.ParseError("SF轻小说评论响应格式异常")
        val parsed = rows.objects().mapNotNull { entry ->
            val id = entry.stringOrNull("tsukkomiId") ?: entry.stringOrNull("commentId") ?: entry.stringOrNull("id")
                ?: return@mapNotNull null
            val text = entry.stringOrNull("content") ?: entry.stringOrNull("text") ?: return@mapNotNull null
            val user = entry.optJSONObject("user") ?: entry.optJSONObject("author")
            val quote = entry.stringOrNull("quoteText") ?: entry.stringOrNull("originalText")
            // Only explicit paragraph positions are used. SF line IDs may instead be opaque.
            val index = entry.intOrNull("paragraphIndex") ?: entry.intOrNull("para_index")
            Row(index?.takeIf { it >= 0 }, entry.stringOrNull("paragraphId"),
                NovelCommentItem(id, user?.stringOrNull("nickName") ?: user?.optString("name", "").orEmpty(),
                    user?.stringOrNull("avatar"), text, quote, entry.count("likeCount"), entry.count("replyCount"),
                    entry.stringOrNull("createTime"), providerId = "sfacg"))
        }.distinctBy { it.item.id }
        if (rows.length() > 0 && parsed.isEmpty()) throw SourceException.ParseError("SF轻小说评论条目格式异常")
        return parsed
    }

    private fun page(items: List<NovelCommentItem>, cursor: String?): NovelCommentPage {
        val start = cursor?.toIntOrNull()?.takeIf { it >= 0 }
            ?: if (cursor == null) 0 else throw SourceException.ParseError("SF轻小说评论分页游标无效")
        val part = items.drop(start).take(20)
        val next = (start + part.size).takeIf { part.isNotEmpty() && it < items.size }?.toString()
        return NovelCommentPage(part, next != null, next, items.size)
    }
}
