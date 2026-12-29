package com.example.comments

import com.example.source.SharedHttpTransport
import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

class DoubanCommentProvider internal constructor(
    client: OkHttpClient,
    private val mobileHost: HttpUrl,
    private val bookHost: HttpUrl,
    minimumIntervalMs: Long = 400,
    private val readCookies: suspend () -> String? = { null },
    clock: () -> Long = android.os.SystemClock::elapsedRealtime,
) : NovelCommentProvider {
    constructor(readCookies: suspend () -> String? = { null }) : this(
        SharedHttpTransport.builder().callTimeout(15, TimeUnit.SECONDS).build(),
        "https://m.douban.com/".toHttpUrl(),
        "https://book.douban.com/".toHttpUrl(),
        readCookies = readCookies,
    )

    override val id = "douban"
    override val name = "豆瓣读书"
    override val supportsAutoMatch = true
    private val transport = CommentHttp(client, name, minimumIntervalMs, clock)
    private val suggestions = CommentHttp(client, name, minimumIntervalMs, clock)

    internal fun invalidateCaches() {
        transport.credentialsChanged()
        suggestions.credentialsChanged()
    }

    override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> =
        commentResult("豆瓣搜索") {
            val query = keyword.trim().take(120)
            if (query.isEmpty()) return@commentResult emptyList()
            val primary = try {
                searchSubjects(query)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            primary.ifEmpty { searchSuggestions(query) }
        }

    private suspend fun searchSubjects(query: String): List<CommentRemoteBook> {
        val url = mobileHost.newBuilder().addPathSegments("rexxar/api/v2/search/subjects")
            .addQueryParameter("type", "book").addQueryParameter("q", query)
            .addQueryParameter("count", "10").build()
        val json = transport.json(request(url, "https://m.douban.com/search/"))
        val normalized = CommentMatcher.normalizeBookTitle(query)
        return json.optJSONObject("subjects")?.optJSONArray("items")?.objects().orEmpty().mapNotNull { row ->
            val target = row.optJSONObject("target") ?: return@mapNotNull null
            val bookId = target.stringOrNull("id")?.takeIf(::isNumericCommentId) ?: return@mapNotNull null
            val title = target.stringOrNull("title") ?: return@mapNotNull null
            val subtitle = target.stringOrNull("card_subtitle").orEmpty()
            val firstSegment = subtitle.substringBefore(" / ").trim()
            val author = if (YEAR.matches(firstSegment)) "" else
                NATIONALITY.replaceFirst(firstSegment, "").trim().ifBlank { firstSegment }
            val cover = target.stringOrNull("cover_url") ?: target.optJSONObject("pic")?.stringOrNull("normal")
            val book = CommentRemoteBook(
                id, name, bookId, title, author, cover, target.stringOrNull("abstract") ?: subtitle,
            )
            val exact = normalized.isNotEmpty() && CommentMatcher.normalizeBookTitle(title) == normalized
            book to if (exact) target.optJSONObject("rating")?.count("count") ?: 0 else 0
        }.sortedByDescending { it.second }.map { it.first }.distinctBy { it.bookId }
    }

    private suspend fun searchSuggestions(query: String): List<CommentRemoteBook> {
        val url = bookHost.newBuilder().addPathSegments("j/subject_suggest").addQueryParameter("q", query).build()
        val body = suggestions.html(request(url, "https://book.douban.com/"), Charsets.UTF_8)
        return JSONArray(body).objects().mapNotNull { row ->
            val bookId = row.stringOrNull("id")?.takeIf(::isNumericCommentId) ?: return@mapNotNull null
            val title = row.stringOrNull("title") ?: return@mapNotNull null
            if (row.stringOrNull("type")?.let { it != "b" } == true) return@mapNotNull null
            CommentRemoteBook(id, name, bookId, title, row.stringOrNull("author_name").orEmpty(),
                row.stringOrNull("pic"), row.stringOrNull("year").orEmpty())
        }.distinctBy { it.bookId }
    }

    override suspend fun getChapters(bookId: String): SourceResult<List<CommentRemoteChapter>> =
        commentResult("豆瓣条目") {
            listOf(CommentRemoteChapter(requireNumericCommentId(bookId, name), "豆瓣热门短评", 0))
        }

    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String): SourceResult<ChapterCommentSummary> =
        commentResult("豆瓣短评摘要") {
            val subjectId = requireNumericCommentId(bookId, name)
            val (page, stale) = reviews(subjectId, null)
            ChapterCommentSummary(id, name, subjectId, chapterId,
                bookReviewCount = page.totalCount ?: page.items.size, sessionStale = stale)
        }

    override suspend fun getBookReviews(bookId: String, cursor: String?): SourceResult<NovelCommentPage> =
        commentResult("豆瓣短评") { reviews(bookId, cursor).first }

    private suspend fun reviews(bookId: String, cursor: String?): Pair<NovelCommentPage, Boolean> {
        val subjectId = requireNumericCommentId(bookId, name)
        val offset = if (cursor == null) 0 else cursor.toIntOrNull()?.takeIf { it in 1..Int.MAX_VALUE - PAGE_SIZE }
            ?: throw SourceException.ParseError("豆瓣短评分页游标无效")
        val url = mobileHost.newBuilder().addPathSegments("rexxar/api/v2/book/$subjectId/interests")
            .addQueryParameter("count", PAGE_SIZE.toString()).addQueryParameter("order_by", "hot")
            .addQueryParameter("start", offset.toString()).build()
        val request = request(url, "https://m.douban.com/book/subject/$subjectId/")
        val result = commentResult(name) { transport.json(request) }
        val stale = result.isCredentialError() && CommentLoginSpec.DOUBAN.isLoggedIn(parseCookieMap(request.header("Cookie")))
        val json = if (stale) {
            val guest = commentResult(name) { transport.json(request.newBuilder().removeHeader("Cookie").build()) }
            guest.getOrNull() ?: result.commentValue()
        } else result.commentValue()
        val total = json.intOrNull("total")?.coerceAtLeast(0)
        val rows = json.getJSONArray("interests")
        val items = rows.objects().mapNotNull(::toComment).distinctBy { it.id }
        val nextOffset = offset.toLong() + rows.length()
        val next = nextOffset.takeIf {
            rows.length() >= PAGE_SIZE && it <= Int.MAX_VALUE - PAGE_SIZE && (total == null || it < total)
        }?.toString()
        return NovelCommentPage(items, hasMore = next != null, nextCursor = next, totalCount = total) to stale
    }

    private fun toComment(row: JSONObject): NovelCommentItem? {
        val commentId = row.stringOrNull("id") ?: return null
        val content = row.stringOrNull("comment") ?: return null
        val user = row.optJSONObject("user")
        val rating = row.optJSONObject("rating")?.let {
            val value = it.optDouble("value")
            val max = it.optDouble("max")
            if (value.isFinite() && max.isFinite() && value > 0 && max > 0) {
                (value / max * 10).roundToInt().coerceIn(1, 10)
            } else null
        }
        val likes = row.count("vote_count")
        val date = row.stringOrNull("create_time")?.take(10)?.takeIf { date ->
            DATE.matches(date) && SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { isLenient = false }
                .parse(date, java.text.ParsePosition(0)) != null
        }
        return NovelCommentItem(commentId, user?.stringOrNull("name").orEmpty(), user?.stringOrNull("avatar"),
            content, likes = likes, createdAtText = date, isHot = likes >= 20 || (rating ?: 0) >= 8,
            providerId = id, ratingOutOfTen = rating)
    }

    private suspend fun request(url: HttpUrl, referer: String): Request = Request.Builder().url(url)
        .header("User-Agent", COMMENT_MOBILE_USER_AGENT).header("Referer", referer)
        .header("Accept", "application/json").apply {
            readCookies()?.takeIf { it.isNotBlank() }?.let { header("Cookie", it) }
        }.build()

    private companion object {
        const val PAGE_SIZE = 20
        val YEAR = Regex("[0-9]{4}")
        val DATE = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
        val NATIONALITY = Regex("""^(?:\([^()]{1,5}\)|（[^（）]{1,5}）|\[[^\[\]]{1,5}\]|〔[^〔〕]{1,5}〕)\s*""")
    }
}
