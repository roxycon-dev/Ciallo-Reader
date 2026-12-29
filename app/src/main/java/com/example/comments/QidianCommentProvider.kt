package com.example.comments

import com.example.source.SharedHttpTransport
import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class QidianCommentProvider internal constructor(
    client: OkHttpClient,
    private val host: HttpUrl,
    minimumIntervalMs: Long = 400,
    private val readCookies: suspend () -> String? = { null },
    private val clock: () -> Long = android.os.SystemClock::elapsedRealtime,
) : NovelCommentProvider {
    constructor(readCookies: suspend () -> String? = { null }) : this(
        SharedHttpTransport.builder().callTimeout(25, TimeUnit.SECONDS).build(),
        "https://m.qidian.com/".toHttpUrl(),
        readCookies = readCookies,
    )

    override val id = "qidian"
    override val name = "起点"
    override val supportsAutoMatch = true
    private val transport = CommentHttp(client, name, minimumIntervalMs, clock)
    private val publicTransport = CommentHttp(client, name, minimumIntervalMs, clock)
    private val snapshotLock = Mutex()
    private val snapshots = LinkedHashMap<String, Pair<Long, NovelCommentPage>>(16, .75f, true)
    private val sessionLock = Mutex()
    private var session: Session? = null

    private class Session(val stored: String?, val cookies: Map<String, String>) {
        val csrf get() = cookies["_csrfToken"]?.takeIf { it.isNotBlank() }
    }

    override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> =
        commentResult("起点搜索") {
            val query = keyword.replace("/", "").trim().take(120)
            if (query.isEmpty()) return@commentResult emptyList()
            val url = host.newBuilder().addPathSegment("soushu").addPathSegment("$query.html").build()
            pageData(url).optJSONObject("bookInfo")?.optJSONArray("records")?.objects().orEmpty().mapNotNull { row ->
                val bookId = row.stringOrNull("bid")?.takeIf(::isNumericCommentId) ?: return@mapNotNull null
                val title = row.stringOrNull("bName") ?: return@mapNotNull null
                CommentRemoteBook(id, name, bookId, title, row.stringOrNull("bAuth").orEmpty(),
                    imageUrl(row.stringOrNull("imgUrl")), row.stringOrNull("desc").orEmpty())
            }.distinctBy { it.bookId }
        }

    override suspend fun getChapters(bookId: String): SourceResult<List<CommentRemoteChapter>> =
        commentResult("起点目录") {
            val subjectId = requireNumericCommentId(bookId, name)
            val catalogUrl = host.resolve("book/$subjectId/catalog/")!!
            val chapters = commentResult("起点目录") {
                parseCatalog(jsonCatalog(subjectId, catalogUrl))
            }.getOrNull().orEmpty().ifEmpty {
                commentResult("起点目录") {
                    val html = publicTransport.html(pageRequest(catalogUrl, emptyMap()), Charsets.UTF_8,
                        maxBytes = CATALOG_MAX_BYTES)
                    parseCatalog(parsePageData(html))
                }.getOrNull().orEmpty()
            }
            chapters.ifEmpty { listOf(CommentRemoteChapter(BOOK_CHAPTER_ID, "书友圈", 0)) }
        }

    private suspend fun jsonCatalog(bookId: String, referer: HttpUrl): JSONObject {
        var active = reviewSession(bookId)
        for (attempt in 0..1) {
            val token = active.csrf ?: break
            val url = host.newBuilder().addPathSegments("majax/book/category")
                .addQueryParameter("_csrfToken", token).addQueryParameter("bookId", bookId).build()
            val request = pageRequest(url, active.cookies).newBuilder()
                .header("Referer", referer.toString()).header("Accept", "application/json").build()
            val json = transport.json(request, checkServiceCodes = false, maxBytes = CATALOG_MAX_BYTES)
            val code = json.intOrNull("code")
            val data = json.optJSONObject("data")
            if ((code == null || code == 0) && data != null) return data
            val csrfRejected = code == 403 || json.optString("msg").contains("csrf", ignoreCase = true) ||
                json.optString("message").contains("csrf", ignoreCase = true)
            if (attempt != 0 || !csrfRejected) break
            active = reviewSession(bookId, rejected = active)
        }
        throw SourceException.ParseError("起点目录暂时不可用")
    }

    private fun parseCatalog(data: JSONObject): List<CommentRemoteChapter> =
        data.getJSONArray("vs").objects().flatMap { volume ->
            volume.optJSONArray("cs")?.objects().orEmpty()
        }.mapNotNull { row ->
            val chapterId = row.stringOrNull("id")?.takeIf(::isNumericCommentId) ?: return@mapNotNull null
            val title = row.stringOrNull("cN") ?: return@mapNotNull null
            chapterId to title
        }.distinctBy { it.first }.mapIndexed { index, (chapterId, title) ->
            CommentRemoteChapter(chapterId, title, index)
        }

    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String): SourceResult<ChapterCommentSummary> =
        commentResult("起点评论") {
            val subjectId = requireNumericCommentId(bookId, name)
            val rows = if (isNumericCommentId(chapterId)) {
                commentResult("起点评论") { chapterReview("reviewSummary", subjectId, chapterId) }
                    .getOrNull()?.optJSONArray("list")?.objects().orEmpty()
            } else emptyList()
            val chapterCount = rows.firstOrNull { it.intOrNull("paragraphId") == -1 }?.count("textCount") ?: 0
            val paragraphs = rows.mapNotNull { row ->
                val paragraphId = row.intOrNull("paragraphId")?.takeIf { it >= 1 } ?: return@mapNotNull null
                val count = row.count("textCount").takeIf { it > 0 } ?: return@mapNotNull null
                ParagraphCommentSummary(paragraphId - 1, null, count, paragraphId.toString())
            }
            val page = commentResult("起点书友圈") { snapshot(subjectId) }.getOrNull()
            ChapterCommentSummary(id, name, subjectId, chapterId, chapterCount, paragraphs,
                bookReviewCount = page?.totalCount ?: page?.items?.size ?: 0)
        }

    override suspend fun getParagraphComments(
        bookId: String, chapterId: String, paragraphIndex: Int, anchorId: String?, cursor: String?,
    ): SourceResult<NovelCommentPage> = reviewList(
        bookId, chapterId, anchorId?.toIntOrNull()?.takeIf { it >= 1 } ?: (paragraphIndex + 1), cursor,
    )

    override suspend fun getChapterComments(bookId: String, chapterId: String, cursor: String?) =
        reviewList(bookId, chapterId, -1, cursor)

    private suspend fun reviewList(bookId: String, chapterId: String, paragraphId: Int, cursor: String?) =
        commentResult("起点评论") {
            val subjectId = requireNumericCommentId(bookId, name)
            if (!isNumericCommentId(chapterId) || paragraphId == 0 || paragraphId < -1) {
                return@commentResult NovelCommentPage(emptyList())
            }
            val page = commentPageNumber(cursor, name)
            val data = commentResult("起点评论") {
                chapterReview("reviewList", subjectId, chapterId) {
                    addQueryParameter("paragraphId", paragraphId.toString())
                    addQueryParameter("page", page.toString())
                    addQueryParameter("pageSize", PAGE_SIZE.toString())
                }
            }.getOrNull() ?: return@commentResult NovelCommentPage(emptyList())
            val rows = data.optJSONArray("list")
            val items = rows?.objects().orEmpty().mapNotNull { row ->
                val reviewId = row.stringOrNull("reviewId") ?: return@mapNotNull null
                val content = row.stringOrNull("content") ?: return@mapNotNull null
                NovelCommentItem(reviewId, row.stringOrNull("nickName").orEmpty(), imageUrl(row.stringOrNull("avatar")),
                    content, quoteText = row.stringOrNull("quoteContent"), likes = row.count("likeCount"),
                    createdAtText = postDate(row), isHot = row.flag("essenceStatus") || row.flag("authorLike"),
                    isAuthor = row.flag("authorReview"), providerId = id, paragraphAnchorId = paragraphId.toString())
            }.distinctBy { it.id }
            val total = data.intOrNull("total")?.coerceAtLeast(0)
            val more = items.isNotEmpty() && if (total == null) (rows?.length() ?: 0) >= PAGE_SIZE else page.toLong() * PAGE_SIZE < total
            NovelCommentPage(items, more, (page + 1).toString().takeIf { more }, total)
        }

    private suspend fun chapterReview(
        endpoint: String, bookId: String, chapterId: String, query: HttpUrl.Builder.() -> Unit = {},
    ): JSONObject {
        var active = reviewSession(bookId)
        repeat(2) { attempt ->
            val token = active.csrf ?: throw SourceException.ParseError("起点评论暂时不可用")
            val url = host.newBuilder().addPathSegments("majax/chapterReview/$endpoint")
                .addQueryParameter("_csrfToken", token).addQueryParameter("bookId", bookId)
                .addQueryParameter("chapterId", chapterId).apply(query).build()
            val request = Request.Builder().url(url).header("User-Agent", COMMENT_MOBILE_USER_AGENT)
                .header("Referer", host.resolve("chapter/$bookId/$chapterId/").toString())
                .header("Cookie", active.cookies.toCookieHeader()).header("Accept", "application/json").build()
            val json = transport.json(request, checkServiceCodes = false)
            if (json.intOrNull("code") == 0) return json.getJSONObject("data")
            if (attempt == 0) active = reviewSession(bookId, rejected = active)
        }
        throw SourceException.ParseError("起点评论暂时不可用")
    }

    private suspend fun reviewSession(bookId: String, rejected: Session? = null): Session = sessionLock.withLock {
        val stored = readCookies()
        val current = session?.takeIf { it.stored == stored }
        if (current != null && current !== rejected && current.csrf != null) return@withLock current
        val cookies = (current?.cookies ?: parseCookieMap(stored)).toMutableMap()
        if (rejected == null && !cookies["_csrfToken"].isNullOrBlank()) {
            return@withLock Session(stored, cookies).also { session = it }
        }
        cookies.remove("_csrfToken")
        bootstrapSession(bookId, stored, cookies).also { session = it }
    }

    private suspend fun bootstrapSession(bookId: String, stored: String?, cookies: Map<String, String>): Session {
        val url = host.resolve("book/$bookId/")!!
        val (html, headers) = transport.htmlWithHeaders(pageRequest(url, cookies), Charsets.UTF_8)
        val merged = cookies.toMutableMap()
        for (header in headers.values("Set-Cookie")) {
            val cookie = Cookie.parse(url, header) ?: continue
            if (cookie.expiresAt <= System.currentTimeMillis()) merged.remove(cookie.name)
            else merged[cookie.name] = cookie.value
        }
        val data = commentResult("起点书友圈") { parsePageData(html) }.getOrNull()
        if (data != null && (data.has("seoBookCirclePost") || data.has("seoBookList"))) {
            snapshotLock.withLock { cacheSnapshot(bookId, data) }
        }
        return Session(stored, merged)
    }

    override suspend fun getBookReviews(bookId: String, cursor: String?): SourceResult<NovelCommentPage> =
        commentResult("起点书友圈") {
            val subjectId = requireNumericCommentId(bookId, name)
            if (cursor == null) snapshot(subjectId) else NovelCommentPage(emptyList())
        }

    private suspend fun snapshot(bookId: String): NovelCommentPage = snapshotLock.withLock {
        snapshots[bookId]?.takeIf { clock() < it.first }?.let { return@withLock it.second }
        cacheSnapshot(bookId, pageData(host.resolve("book/$bookId/")!!))
    }

    private fun cacheSnapshot(bookId: String, data: JSONObject): NovelCommentPage {
        val circle = data.optJSONObject("seoBookCirclePost")
        val posts = circle?.optJSONArray("bookCirclePostList")?.objects().orEmpty().mapNotNull(::circlePost)
        val booklists = data.optJSONArray("seoBookList")?.objects().orEmpty().mapIndexedNotNull(::booklist)
            .distinctBy { Triple(it.author, it.content, it.avatarUrl) }
        val items = (posts + booklists).distinctBy { it.id }
        val page = NovelCommentPage(items, totalCount = maxOf(items.size, circle?.count("bookCirclePostCount") ?: 0))
        snapshots[bookId] = (clock() + 15 * 60_000L) to page
        if (snapshots.size > 24) snapshots.remove(snapshots.keys.first())
        return page
    }

    internal suspend fun invalidateSnapshot(bookId: String? = null) = snapshotLock.withLock {
        if (bookId == null) snapshots.clear() else snapshots.remove(bookId)
        Unit
    }

    internal suspend fun invalidateCaches() {
        transport.credentialsChanged()
        sessionLock.withLock { session = null }
        invalidateSnapshot()
    }

    private fun circlePost(row: JSONObject): NovelCommentItem? {
        val postId = row.stringOrNull("postId") ?: return null
        val title = row.stringOrNull("title").orEmpty().trim()
        val desc = row.stringOrNull("circleReviewDesc").orEmpty().trim()
        val content = when {
            title.isNotEmpty() && desc.isNotEmpty() && !desc.contains(title) -> "$title\n$desc"
            desc.length >= title.length -> desc
            else -> title
        }
        if (content.isEmpty()) return null
        return NovelCommentItem(
            postId, row.stringOrNull("userName").orEmpty(), imageUrl(row.stringOrNull("headIcon")), content,
            replyCount = row.count("postCount"), createdAtText = postDate(row),
            isHot = row.intOrNull("isJINGHUA") == 1, providerId = id,
            ratingOutOfTen = row.intOrNull("starCount")?.takeIf { it in 1..5 }?.times(2),
        )
    }

    private fun booklist(index: Int, row: JSONObject): NovelCommentItem? {
        val listName = row.stringOrNull("name")?.trim() ?: return null
        val desc = (row.stringOrNull("description") ?: row.stringOrNull("desc")).orEmpty().trim()
        val content = buildString {
            append("【书单推荐 · ").append(listName).append("】")
            if (desc.isNotEmpty()) append('\n').append(desc)
        }
        val likes = row.count("collectCount")
        return NovelCommentItem(
            "booklist:$index:${listName.hashCode()}", row.stringOrNull("authorName").orEmpty(),
            imageUrl(row.stringOrNull("authorHeadImg")), content, likes = likes, isHot = likes >= 100, providerId = id,
        )
    }

    private fun postDate(row: JSONObject): String? {
        val time = row.stringOrNull("createTime")?.toLongOrNull() ?: return null
        val seconds = if (time > 100_000_000_000L) time / 1_000 else time
        if (seconds !in 1..253402300799L) return null
        return SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(seconds * 1_000))
    }

    private suspend fun pageData(url: HttpUrl): JSONObject =
        parsePageData(publicTransport.html(pageRequest(url, emptyMap()), Charsets.UTF_8))

    private fun pageRequest(url: HttpUrl, cookies: Map<String, String>): Request =
        Request.Builder().url(url).header("User-Agent", COMMENT_MOBILE_USER_AGENT).apply {
            if (cookies.isNotEmpty()) header("Cookie", cookies.toCookieHeader())
        }.build()

    private fun parsePageData(html: String): JSONObject {
        val scripts = Jsoup.parse(html).select("script")
        val data = scripts.firstOrNull { it.id() == "vite-plugin-ssr_pageContext" }?.data()?.trim()
            ?: scripts.asSequence().map { it.data().trim() }.firstOrNull { it.startsWith("{\"pageContext\"") }
            ?: throw SourceException.ParseError("起点公开页面缺少书籍数据")
        return JSONObject(data).getJSONObject("pageContext").getJSONObject("pageProps").getJSONObject("pageData")
    }

    private fun imageUrl(url: String?): String? = if (url?.startsWith("//") == true) "https:$url" else url

    companion object {
        internal const val BOOK_CHAPTER_ID = "book"
        private const val PAGE_SIZE = 20
        private const val CATALOG_MAX_BYTES = 8L * 1024 * 1024
    }
}
