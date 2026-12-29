package com.example.comments

import com.example.source.SharedHttpTransport
import com.example.source.SourceException
import com.example.source.SourceResult
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.jsoup.Jsoup
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

class AniListCommentProvider(
    client: OkHttpClient = SharedHttpTransport.builder().callTimeout(15, TimeUnit.SECONDS).build(),
    private val endpoint: String = "https://graphql.anilist.co",
) : NovelCommentProvider {
    override val id = "anilist"
    override val name = "AniList"
    override val supportsAutoMatch = true
    private val transport = CommentHttp(client, name)

    override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> =
        commentResult("AniList 搜索") {
            val query = keyword.trim()
            if (query.isEmpty()) return@commentResult emptyList()
            val data = graphql(SEARCH, JSONObject().put("q", query))
            data.getJSONObject("Page").getJSONArray("media").objects().mapNotNull { row ->
                val bookId = row.stringOrNull("id")?.takeIf(::isNumericCommentId) ?: return@mapNotNull null
                val titles = row.optJSONObject("title") ?: return@mapNotNull null
                val candidates = listOf("native", "english", "romaji").mapNotNull { titles.stringOrNull(it)?.trim() }
                val title = CommentMatcher.bestTitleCandidate(query, candidates) ?: return@mapNotNull null
                val authors = row.optJSONObject("staff")?.optJSONArray("nodes")?.objects().orEmpty()
                    .mapNotNull { node ->
                        node.optJSONObject("name")?.let { it.stringOrNull("native") ?: it.stringOrNull("full") }?.trim()
                    }.distinct().joinToString(" / ")
                CommentRemoteBook(
                    id, name, bookId, title, authors,
                    coverUrl = row.optJSONObject("coverImage")?.stringOrNull("medium"),
                    intro = Jsoup.parseBodyFragment(row.stringOrNull("description").orEmpty()).text(),
                )
            }.distinctBy { it.bookId }
        }

    override suspend fun getChapters(bookId: String): SourceResult<List<CommentRemoteChapter>> =
        commentResult("AniList 条目") {
            listOf(CommentRemoteChapter(mediaId(bookId).toString(), "全书短评", 0))
        }

    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String): SourceResult<ChapterCommentSummary> =
        commentResult("AniList 书评摘要") {
            val mediaId = mediaId(bookId).toString()
            val page = getBookReviews(mediaId, null).commentValue()
            ChapterCommentSummary(id, name, mediaId, chapterId.ifBlank { mediaId },
                bookReviewCount = page.totalCount ?: page.items.size)
        }

    override suspend fun getBookReviews(bookId: String, cursor: String?): SourceResult<NovelCommentPage> =
        commentResult("AniList 书评") {
            val page = commentPageNumber(cursor, name)
            val data = graphql(REVIEWS, JSONObject().put("id", mediaId(bookId)).put("page", page))
            val reviews = data.getJSONObject("Media").getJSONObject("reviews")
            val pageInfo = reviews.getJSONObject("pageInfo")
            val items = reviews.getJSONArray("nodes").objects().mapNotNull(::reviewItem).distinctBy { it.id }
            val hasMore = pageInfo.optBoolean("hasNextPage")
            NovelCommentPage(items, hasMore, (page + 1).toString().takeIf { hasMore },
                pageInfo.intOrNull("total")?.coerceAtLeast(0))
        }

    private fun reviewItem(node: JSONObject): NovelCommentItem? {
        val reviewId = node.optLong("id").takeIf { it > 0 } ?: return null
        val content = listOfNotNull(node.stringOrNull("summary"), node.stringOrNull("body"))
            .map { BLANK_LINES.replace(FORMATTING.replace(it.replace("\r\n", "\n"), ""), "\n\n").trim() }
            .filter { it.isNotEmpty() }.distinct().joinToString("\n\n")
        if (content.isEmpty()) return null
        val user = node.optJSONObject("user")
        val date = node.optLong("createdAt").takeIf { it in 1..253402300799L }?.let { seconds ->
            SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
                .format(Date(seconds * 1_000))
        }
        return NovelCommentItem(
            id = reviewId.toString(),
            author = user?.stringOrNull("name") ?: name,
            avatarUrl = user?.optJSONObject("avatar")?.stringOrNull("medium")?.takeIf { it.startsWith("http") },
            content = content,
            likes = node.optInt("rating").coerceAtLeast(0),
            createdAtText = date,
            providerId = id,
            ratingOutOfTen = node.optInt("score").takeIf { it > 0 }?.let { ((it + 5L) / 10).toInt().coerceIn(1, 10) },
        )
    }

    private suspend fun graphql(query: String, variables: JSONObject): JSONObject {
        val body = JSONObject().put("query", query).put("variables", variables)
        val request = Request.Builder().url(endpoint).header("Accept", "application/json")
            .post(body.toString().toByteArray(Charsets.UTF_8).toRequestBody(JSON)).build()
        val response = transport.json(request)
        if ((response.optJSONArray("errors")?.length() ?: 0) > 0) {
            throw SourceException.ParseError("AniList GraphQL 请求失败")
        }
        return response.getJSONObject("data")
    }

    private fun mediaId(bookId: String): Int = requireNumericCommentId(bookId, name).toIntOrNull()
        ?: throw SourceException.ParseError("AniList 条目 ID 无效")

    private companion object {
        val JSON = "application/json".toMediaType()
        val FORMATTING = Regex("~~~|___|~!|!~|img\\d*\\([^)]*\\)")
        val BLANK_LINES = Regex("\\n(?:[^\\S\\n]*\\n)+")
        val SEARCH = """
            query (${'$'}q: String) {
              Page(page: 1, perPage: 10) {
                media(search: ${'$'}q, type: MANGA) {
                  id format title { native english romaji } coverImage { medium }
                  description(asHtml: false)
                  staff(perPage: 3) { nodes { name { full native } } }
                }
              }
            }
        """.trimIndent()
        val REVIEWS = """
            query (${'$'}id: Int, ${'$'}page: Int) {
              Media(id: ${'$'}id, type: MANGA) {
                reviews(page: ${'$'}page, perPage: 20, sort: RATING_DESC) {
                  pageInfo { hasNextPage total }
                  nodes { id summary body rating score createdAt user { name avatar { medium } } }
                }
              }
            }
        """.trimIndent()
    }
}
