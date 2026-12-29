package com.example.comments

import com.example.source.SharedHttpTransport
import com.example.source.SourceException
import com.example.source.SourceResult
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class KitsuCommentProvider internal constructor(
    client: OkHttpClient,
    private val host: HttpUrl,
    minimumIntervalMs: Long = 400,
) : NovelCommentProvider {
    constructor() : this(SharedHttpTransport.builder().callTimeout(15, TimeUnit.SECONDS).build(),
        "https://kitsu.io/".toHttpUrl())

    override val id = "kitsu"
    override val name = "Kitsu"
    override val supportsAutoMatch = true
    private val transport = CommentHttp(client, name, minimumIntervalMs)

    override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> = commentResult(name) {
        val query = keyword.trim().take(120)
        if (query.isEmpty()) return@commentResult emptyList()
        val url = host.newBuilder().addPathSegments("api/edge/manga").addQueryParameter("filter[text]", query)
            .addQueryParameter("page[limit]", "10").build()
        fetch(url).getJSONArray("data").objects().mapNotNull { row ->
            val bookId = row.stringOrNull("id")?.takeIf(::isNumericCommentId) ?: return@mapNotNull null
            val attrs = row.optJSONObject("attributes") ?: return@mapNotNull null
            val titles = attrs.optJSONObject("titles")
            val candidates = listOfNotNull(titles?.stringOrNull("ja_jp"), titles?.stringOrNull("en"),
                titles?.stringOrNull("en_jp"), attrs.stringOrNull("canonicalTitle")).map(String::trim)
            val title = CommentMatcher.bestTitleCandidate(query, candidates) ?: return@mapNotNull null
            CommentRemoteBook(id, name, bookId, title, coverUrl = image(attrs.optJSONObject("posterImage")),
                intro = attrs.stringOrNull("synopsis").orEmpty())
        }.distinctBy { it.bookId }
    }

    override suspend fun getChapters(bookId: String): SourceResult<List<CommentRemoteChapter>> = commentResult(name) {
        listOf(CommentRemoteChapter(requireNumericCommentId(bookId, name), "全书短评", 0))
    }

    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String) = commentResult(name) {
        val page = getBookReviews(bookId, null).commentValue()
        ChapterCommentSummary(id, name, bookId, chapterId.ifBlank { bookId },
            bookReviewCount = page.totalCount ?: page.items.size)
    }

    override suspend fun getBookReviews(bookId: String, cursor: String?) = commentResult(name) {
        val offset = if (cursor == null) 0 else cursor.toIntOrNull()?.takeIf { it in 0..Int.MAX_VALUE - 20 }
            ?: throw SourceException.ParseError("Kitsu分页游标无效")
        val url = host.newBuilder().addPathSegments("api/edge/manga").addPathSegment(requireNumericCommentId(bookId, name))
            .addPathSegment("reviews").addQueryParameter("page[limit]", "20")
            .addQueryParameter("page[offset]", offset.toString()).addQueryParameter("include", "user").build()
        val json = fetch(url)
        val users = json.optJSONArray("included")?.objects().orEmpty().mapNotNull { row ->
            val userId = row.stringOrNull("id") ?: return@mapNotNull null
            val attrs = row.optJSONObject("attributes") ?: return@mapNotNull null
            (userId to attrs).takeIf { row.stringOrNull("type") == "users" }
        }.toMap()
        val items = json.getJSONArray("data").objects().mapNotNull { row ->
            val reviewId = row.stringOrNull("id") ?: return@mapNotNull null
            val attrs = row.optJSONObject("attributes") ?: return@mapNotNull null
            val content = attrs.stringOrNull("content") ?: return@mapNotNull null
            val userId = row.optJSONObject("relationships")?.optJSONObject("user")
                ?.optJSONObject("data")?.stringOrNull("id")
            val user = users[userId]
            NovelCommentItem(reviewId, user?.stringOrNull("name").orEmpty(), image(user?.optJSONObject("avatar")),
                content, likes = attrs.count("likesCount"), createdAtText = attrs.stringOrNull("createdAt")?.take(10),
                providerId = id, ratingOutOfTen = attrs.intOrNull("rating")?.takeIf { it > 0 }?.let { (it / 2).coerceIn(1, 10) })
        }.distinctBy { it.id }
        val next = (offset.toLong() + items.size).toString().takeIf {
            items.isNotEmpty() && json.optJSONObject("links")?.stringOrNull("next") != null
        }
        NovelCommentPage(items, next != null, next, json.optJSONObject("meta")?.intOrNull("count")?.coerceAtLeast(0))
    }

    private fun image(image: JSONObject?) = (image?.stringOrNull("small") ?: image?.stringOrNull("medium"))
        ?.let(host::resolve)?.toString()

    private suspend fun fetch(url: HttpUrl) =
        transport.json(Request.Builder().url(url).header("Accept", "application/vnd.api+json").build())
}
