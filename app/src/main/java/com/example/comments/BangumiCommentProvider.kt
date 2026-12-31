package com.example.comments

import com.example.source.SharedHttpTransport
import com.example.source.SourceException
import com.example.source.SourceResult
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Official public Bangumi book review provider (no API key or login required).
 * Particularly useful for light novels and published books.
 */
class BangumiCommentProvider internal constructor(
    client: OkHttpClient,
    private val searchHost: HttpUrl,
    private val commentHost: HttpUrl,
    minimumIntervalMs: Long = 400,
    clock: () -> Long = android.os.SystemClock::elapsedRealtime,
) : NovelCommentProvider {
    constructor() : this(
        SharedHttpTransport.builder().callTimeout(15, TimeUnit.SECONDS).build(),
        "https://api.bgm.tv/".toHttpUrl(),
        "https://next.bgm.tv/".toHttpUrl(),
    )

    override val id = "bangumi"
    override val name = "Bangumi"
    override val supportsAutoMatch = true
    private val transport = CommentHttp(client, name, minimumIntervalMs, clock)

    override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> =
        commentResult("Bangumi 搜索") {
            val query = keyword.trim().take(120)
            if (query.isEmpty()) return@commentResult emptyList()
            val primary = fetchSearchBooks(query)
            if (primary.isNotEmpty()) return@commentResult primary
            val fallback = (CommentMatcher.searchQueries(query) +
                query.trimEnd('！', '!', '？', '?', '。', '…', ' ', '\u3000'))
                .map { it.trim().take(120) }
                .firstOrNull { it.isNotEmpty() && it != query }
                ?: return@commentResult emptyList()
            val retried = fetchSearchBooks(fallback)
            if (retried.isNotEmpty()) return@commentResult retried
            val stripped = fallback.trimEnd('！', '!', '？', '?', '。', '…', ' ', '\u3000')
            if (stripped.isNotEmpty() && stripped != fallback && stripped != query) {
                fetchSearchBooks(stripped)
            } else emptyList()
        }

    private suspend fun fetchSearchBooks(query: String): List<CommentRemoteBook> {
        val url = searchHost.newBuilder()
            .addPathSegments("search/subject")
            .addPathSegment(query)
            .addQueryParameter("type", "1")
            .addQueryParameter("responseGroup", "medium")
            .addQueryParameter("max_results", "10")
            .build()
        val json = transport.json(request(url))
        val titleQuery = CommentMatcher.normalizeBookTitle(query)
        return json.optJSONArray("list")?.objects().orEmpty().mapNotNull { item ->
            val subjectId = item.stringOrNull("id")?.takeIf(::isNumericId) ?: return@mapNotNull null
            val title = item.stringOrNull("name_cn") ?: item.stringOrNull("name") ?: return@mapNotNull null
            val cover = item.optJSONObject("images")?.let { imgs ->
                imgs.stringOrNull("common") ?: imgs.stringOrNull("medium") ?: imgs.stringOrNull("large")
            }
            val book = CommentRemoteBook(id, name, subjectId, title, coverUrl = cover, intro = item.optString("summary", ""))
            val exact = titleQuery.isNotEmpty() && CommentMatcher.normalizeBookTitle(title) == titleQuery
            book to if (exact) collectionCount(item) else 0L
        }.sortedByDescending { it.second }.map { it.first }.distinctBy { it.bookId }
    }

    private fun collectionCount(item: JSONObject): Long {
        val collection = item.optJSONObject("collection") ?: return 0
        return listOf("wish", "collect", "doing", "on_hold", "dropped").sumOf { collection.count(it).toLong() }
    }

    override suspend fun getChapters(bookId: String): SourceResult<List<CommentRemoteChapter>> =
        commentResult("Bangumi 条目") {
            val subjectId = requireNumericId(bookId)
            listOf(CommentRemoteChapter(subjectId, "全书短评", 0))
        }

    override suspend fun getChapterCommentSummary(
        bookId: String, chapterId: String,
    ): SourceResult<ChapterCommentSummary> = commentResult("Bangumi 书评摘要") {
        val page = getBookReviews(bookId, cursor = null).commentValue()
        ChapterCommentSummary(
            providerId = id,
            providerName = name,
            remoteBookId = requireNumericId(bookId),
            remoteChapterId = chapterId.ifBlank { requireNumericId(bookId) },
            bookReviewCount = page.totalCount ?: page.items.size,
        )
    }

    override suspend fun getBookReviews(bookId: String, cursor: String?): SourceResult<NovelCommentPage> =
        commentResult("Bangumi 书评") {
            val subjectId = requireNumericId(bookId)
            val offset = cursor?.let {
                it.toIntOrNull()?.takeIf { value -> value in 1..Int.MAX_VALUE - PAGE_SIZE }
                    ?: throw SourceException.ParseError("Bangumi 书评分页游标无效")
            } ?: 0
            val url = commentHost.newBuilder()
                .addPathSegments("p1/subjects/$subjectId/comments")
                .addQueryParameter("limit", PAGE_SIZE.toString())
                .addQueryParameter("offset", offset.toString())
                .build()
            val json = transport.json(request(url))
            val total = json.intOrNull("total")?.coerceAtLeast(0)
            val rows = json.optJSONArray("data")?.objects().orEmpty()
            val items = rows.mapNotNull(::toCommentItem).distinctBy { it.id }
            val next = if (rows.size >= PAGE_SIZE && (total == null || offset + rows.size < total)) {
                (offset + rows.size).toString()
            } else null
            NovelCommentPage(items, hasMore = next != null, nextCursor = next, totalCount = total)
        }

    private fun toCommentItem(row: JSONObject): NovelCommentItem? {
        val commentId = row.stringOrNull("id") ?: return null
        val content = row.stringOrNull("comment") ?: return null
        val user = row.optJSONObject("user")
        val nickname = user?.stringOrNull("nickname") ?: user?.stringOrNull("username").orEmpty()
        val avatar = user?.optJSONObject("avatar")?.let { av ->
            av.stringOrNull("medium") ?: av.stringOrNull("small")
        }
        val rate = row.intOrNull("rate")?.takeIf { it in 1..10 }
        val date = row.stringOrNull("updatedAt")?.toLongOrNull()?.takeIf { it in 1..253402300799L }?.let {
            SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(it * 1_000))
        }
        return NovelCommentItem(
            id = commentId,
            author = nickname,
            avatarUrl = avatar,
            content = content,
            createdAtText = date,
            isHot = (rate ?: 0) >= 8,
            providerId = id,
            ratingOutOfTen = rate,
        )
    }

    private fun request(url: HttpUrl): Request = Request.Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
        .header("Accept", "application/json")
        .build()

    private fun requireNumericId(value: String): String =
        value.takeIf(::isNumericId) ?: throw SourceException.ParseError("Bangumi 条目 ID 无效")

    private fun isNumericId(value: String): Boolean =
        value.toLongOrNull()?.let { it > 0 } == true && value.all { it in '0'..'9' }

    private companion object {
        const val PAGE_SIZE = 20
        const val USER_AGENT = "CialloReader/1.0 (https://github.com/ciallo-reader)"
    }
}
