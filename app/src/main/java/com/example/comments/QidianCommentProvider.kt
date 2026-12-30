package com.example.comments

import com.example.source.SharedHttpTransport
import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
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
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray

class QidianCommentProvider internal constructor(
    client: OkHttpClient,
    private val host: HttpUrl,
    minimumIntervalMs: Long = 400,
    private val readCookies: suspend () -> String? = { null },
    private val dataCache: CommentCacheStore? = null,
    private val clock: () -> Long = android.os.SystemClock::elapsedRealtime,
) : NovelCommentProvider {
    constructor(readCookies: suspend () -> String? = { null }) : this(readCookies, null)

    internal constructor(readCookies: suspend () -> String?, dataCache: CommentCacheStore?) : this(
        SharedHttpTransport.builder().callTimeout(25, TimeUnit.SECONDS).build(),
        "https://m.qidian.com/".toHttpUrl(),
        readCookies = readCookies, dataCache = dataCache,
    )

    override val id = "qidian"
    override val name = "起点"
    override val supportsAutoMatch = true
    private val transport = CommentHttp(client, name, minimumIntervalMs, clock, concurrency = 3)
    private val publicTransport = CommentHttp(client, name, minimumIntervalMs, clock, concurrency = 3)
    private val quoteLocks = Array(32) { Mutex() }
    private val quotePages = LinkedHashMap<String, Pair<Long, NovelCommentPage>>(16, .75f, true)
    private var quoteRevision = 0L
    private val snapshotLock = Mutex()
    private val snapshots = LinkedHashMap<String, Pair<Long, NovelCommentPage>>(16, .75f, true)
    private val sessionLock = Mutex()
    private var session: Session? = null
    private var guestSession: Session? = null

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
            var stale = false
            val isChapter = isNumericCommentId(chapterId)
            val rows = if (isChapter) {
                val result = commentResult(name) { chapterReview("reviewSummary", subjectId, chapterId) }
                stale = result.isCredentialError() && CommentLoginSpec.QIDIAN.isLoggedIn(parseCookieMap(readCookies()))
                val data = if (stale) {
                    commentResult(name) { chapterReview("reviewSummary", subjectId, chapterId, guest = true) }.getOrNull()
                } else result.commentValue()
                data?.optJSONArray("list")?.objects().orEmpty()
            } else emptyList()
            val chapterCount = rows.firstOrNull { it.intOrNull("paragraphId") == -1 }?.count("textCount") ?: 0
            val paragraphs = rows.mapNotNull { row ->
                val paragraphId = row.intOrNull("paragraphId")?.takeIf { it >= 1 } ?: return@mapNotNull null
                val count = row.count("textCount").takeIf { it > 0 } ?: return@mapNotNull null
                ParagraphCommentSummary(paragraphId - 1, null, count, paragraphId.toString())
            }
            val page = if (isChapter) snapshotLock.withLock {
                snapshots[subjectId]?.takeIf { clock() < it.first }?.second
            } else snapshot(subjectId)
            ChapterCommentSummary(id, name, subjectId, chapterId, chapterCount, paragraphs,
                bookReviewCount = page?.totalCount ?: page?.items?.size ?: 0, sessionStale = stale)
        }

    override suspend fun enrichSummary(summary: ChapterCommentSummary): ChapterCommentSummary =
        withContext(Dispatchers.Default) {
            coroutineScope {
                val stale = AtomicBoolean(summary.sessionStale)
                val publicText = async(start = CoroutineStart.LAZY) {
                    commentResult(name) { publicParagraphs(summary) }.getOrNull().orEmpty()
                }
                try {
                    val enriched = summary.enrichParagraphs(10) { entry ->
                        val paragraph = entry.anchorId?.toIntOrNull()?.takeIf { it > 0 } ?: return@enrichParagraphs entry
                        if (entry.anchorText != null && entry.quotes.isNotEmpty()) return@enrichParagraphs entry
                        val page = cachedQuotePage(summary, paragraph, stale) ?: return@enrichParagraphs entry
                        val fromQuotes = entry.withCommentQuotes(page.items)
                        val text = if (fromQuotes.anchorText == null && page.items.isNotEmpty()) {
                            publicText.await()[paragraph]
                        } else null
                        if (text == null) fromQuotes else fromQuotes.copy(anchorText = text)
                    }
                    enriched.copy(sessionStale = stale.get())
                } finally {
                    publicText.cancel()
                }
            }
        }

    /** Public chapter text covers review feeds whose quoteContent fields are empty. */
    private suspend fun publicParagraphs(summary: ChapterCommentSummary): Map<Int, String> {
        val book = requireNumericCommentId(summary.remoteBookId, name)
        val chapter = requireNumericCommentId(summary.remoteChapterId, name)
        val url = host.resolve("chapter/$book/$chapter/")!!
        val html = publicTransport.html(pageRequest(url, emptyMap()), Charsets.UTF_8)
        val document = Jsoup.parse(html)
        val info = parsePageData(document).getJSONObject("chapterInfo")
        if (info.stringOrNull("chapterId") != chapter || info.intOrNull("price") != 0) return emptyMap()
        val paragraphs = document.getElementById("c-$chapter")?.select("p").orEmpty().filter { it.text().isNotBlank() }
        val explicit = paragraphs.mapNotNull { para ->
            val id = para.attr("data-pid").toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            id to para.text()
        }
        if (explicit.isNotEmpty() && explicit.map { it.first }.distinct().size == explicit.size) return explicit.toMap()
        val sourceCount = summary.paragraphSummaries.mapNotNull { it.paragraphIndex }.maxOrNull()?.toLong()?.plus(1)
        if (sourceCount != paragraphs.size.toLong()) return emptyMap()
        return paragraphs.mapIndexed { index, para -> index + 1 to para.text() }.toMap()
    }

    private suspend fun cachedQuotePage(
        summary: ChapterCommentSummary, paragraph: Int, stale: AtomicBoolean,
    ): NovelCommentPage? {
        val guest = stale.get()
        val key = JSONArray(listOf("quote-list", id, summary.remoteBookId, summary.remoteChapterId, paragraph, guest)).toString()
        val cacheRevision = dataCache?.revision(id)
        val revision = synchronized(quotePages) { quoteRevision }
        return quoteLocks[(key.hashCode() and Int.MAX_VALUE) % quoteLocks.size].withLock {
            synchronized(quotePages) { quotePages[key]?.takeIf { clock() < it.first }?.second }
                ?.let { return@withLock it }
            dataCache?.getProviderData(key)?.let { return@withLock CommentJson.page(it, id) }
            val page = reviewList(summary.remoteBookId, summary.remoteChapterId, paragraph, null, guest) { stale.set(true) }
                .getOrNull() ?: return@withLock null
            if (guest == stale.get() && dataCache?.revision(id) == cacheRevision) {
                synchronized(quotePages) {
                    if (quoteRevision == revision) {
                        quotePages[key] = clock() + QUOTE_TTL_MS to page
                        if (quotePages.size > 160) quotePages.remove(quotePages.keys.first())
                    }
                }
                dataCache?.putProviderData(key, CommentJson.page(page), QUOTE_TTL_MS) {
                    synchronized(quotePages) { quoteRevision == revision }
                }
            }
            page
        }
    }

    override suspend fun getParagraphComments(
        bookId: String, chapterId: String, paragraphIndex: Int, anchorId: String?, cursor: String?,
    ): SourceResult<NovelCommentPage> = reviewList(
        bookId, chapterId, anchorId?.toIntOrNull()?.takeIf { it >= 1 } ?: (paragraphIndex + 1), cursor,
    )

    override suspend fun getChapterComments(bookId: String, chapterId: String, cursor: String?) =
        reviewList(bookId, chapterId, -1, cursor)

    private suspend fun reviewList(
        bookId: String, chapterId: String, paragraphId: Int, cursor: String?, guest: Boolean = false,
        onSessionStale: () -> Unit = {},
    ) =
        commentResult("起点评论") {
            val subjectId = requireNumericCommentId(bookId, name)
            if (!isNumericCommentId(chapterId) || paragraphId == 0 || paragraphId < -1) {
                return@commentResult NovelCommentPage(emptyList())
            }
            val page = commentPageNumber(cursor, name)
            suspend fun load(anonymous: Boolean) = chapterReview("reviewList", subjectId, chapterId, anonymous) {
                addQueryParameter("paragraphId", paragraphId.toString())
                addQueryParameter("page", page.toString())
                addQueryParameter("pageSize", PAGE_SIZE.toString())
            }
            val result = commentResult(name) { load(guest) }
            val data = if (!guest && result.isCredentialError() && CommentLoginSpec.QIDIAN.isLoggedIn(parseCookieMap(readCookies()))) {
                onSessionStale()
                load(true)
            } else result.commentValue()
            val rows = data.optJSONArray("list")
            val items = rows?.objects().orEmpty().mapNotNull { row ->
                val reviewId = row.stringOrNull("reviewId") ?: return@mapNotNull null
                val content = row.stringOrNull("content") ?: return@mapNotNull null
                val replies = row.optJSONArray("replyList")?.objects().orEmpty().mapNotNull(::inlineReply).distinctBy { it.id }
                val replyCount = maxOf(row.count("rootReviewReplyCount"), replies.size)
                NovelCommentItem(reviewId, row.stringOrNull("nickName").orEmpty(), imageUrl(row.stringOrNull("avatar")),
                    content, quoteText = row.stringOrNull("quoteContent"), likes = row.count("likeCount"),
                    replyCount = replyCount, createdAtText = postDate(row),
                    isHot = row.flag("essenceStatus") || row.flag("authorLike"),
                    isAuthor = row.flag("authorReview"), providerId = id,
                    replies = replies, hasReplies = replyCount > 0, canLoadMoreReplies = false,
                    paragraphAnchorId = paragraphId.toString())
            }.distinctBy { it.id }
            val total = data.intOrNull("total")?.coerceAtLeast(0)
            val returnedSize = data.intOrNull("size")
            val more = when {
                items.isEmpty() -> false
                returnedSize != null -> when {
                    returnedSize <= 0 -> false
                    page == 1 -> if (total == null) returnedSize >= SERVER_PAGE_SIZE else returnedSize < total
                    else -> returnedSize >= SERVER_PAGE_SIZE && (total == null || page.toLong() * SERVER_PAGE_SIZE < total)
                }
                else -> if (total == null) (rows?.length() ?: 0) >= PAGE_SIZE else page.toLong() * PAGE_SIZE < total
            }
            NovelCommentPage(items, more, (page + 1).toString().takeIf { more }, total)
        }

    private suspend fun chapterReview(
        endpoint: String, bookId: String, chapterId: String, guest: Boolean = false,
        query: HttpUrl.Builder.() -> Unit = {},
    ): JSONObject {
        var active = reviewSession(bookId, guest = guest)
        repeat(2) { attempt ->
            val token = active.csrf ?: throw SourceException.ParseError("起点评论暂时不可用")
            val url = host.newBuilder().addPathSegments("majax/chapterReview/$endpoint")
                .addQueryParameter("_csrfToken", token).addQueryParameter("bookId", bookId)
                .addQueryParameter("chapterId", chapterId).apply(query).build()
            val request = Request.Builder().url(url).header("User-Agent", COMMENT_MOBILE_USER_AGENT)
                .header("Referer", host.resolve("chapter/$bookId/$chapterId/").toString())
                .header("Cookie", active.cookies.toCookieHeader()).header("Accept", "application/json").build()
            val json = (if (guest) publicTransport else transport).json(request, checkServiceCodes = false)
            val code = json.intOrNull("code")
            if (code == 0) return json.getJSONObject("data")
            val message = json.stringOrNull("msg") ?: json.stringOrNull("message").orEmpty()
            if (code in AUTH_CODES || message.contains("登录") || message.contains("login", ignoreCase = true)) {
                throw SourceException.LoginError(SourceException.LoginFailureKind.CREDENTIALS, "起点")
            }
            if (attempt == 0) active = reviewSession(bookId, rejected = active, guest = guest)
        }
        throw SourceException.ParseError("起点评论暂时不可用")
    }

    private suspend fun reviewSession(bookId: String, rejected: Session? = null, guest: Boolean = false): Session =
        sessionLock.withLock {
        val stored = if (guest) null else readCookies()
        val current = (if (guest) guestSession else session)?.takeIf { it.stored == stored }
        if (current != null && current !== rejected && current.csrf != null) return@withLock current
        val cookies = (current?.cookies ?: parseCookieMap(stored)).toMutableMap()
        if (rejected == null && !cookies["_csrfToken"].isNullOrBlank()) {
            return@withLock Session(stored, cookies).also { session = it }
        }
        cookies.remove("_csrfToken")
        bootstrapSession(bookId, stored, cookies, guest).also {
            if (guest) guestSession = it else session = it
        }
    }

    private suspend fun bootstrapSession(bookId: String, stored: String?, cookies: Map<String, String>, guest: Boolean): Session {
        val url = host.resolve("book/$bookId/")!!
        val client = if (guest) publicTransport else transport
        val (html, headers) = client.htmlWithHeaders(pageRequest(url, cookies), Charsets.UTF_8)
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
        sessionLock.withLock { session = null; guestSession = null }
        synchronized(quotePages) { quotePages.clear(); quoteRevision++ }
        dataCache?.invalidateProvider(id) {}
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

    private fun inlineReply(row: JSONObject): NovelCommentReply? {
        val replyId = row.stringOrNull("reviewId") ?: return null
        val content = row.stringOrNull("content") ?: return null
        return NovelCommentReply(
            replyId, row.stringOrNull("nickName").orEmpty(),
            replyToAuthor = row.stringOrNull("quoteNickName")?.takeIf { it.isNotBlank() },
            content = content, likes = row.count("likeCount"), createdAtText = postDate(row),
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

    private fun parsePageData(html: String): JSONObject = parsePageData(Jsoup.parse(html))

    private fun parsePageData(document: org.jsoup.nodes.Document): JSONObject {
        val scripts = document.select("script")
        val data = scripts.firstOrNull { it.id() == "vite-plugin-ssr_pageContext" }?.data()?.trim()
            ?: scripts.asSequence().map { it.data().trim() }.firstOrNull { it.startsWith("{\"pageContext\"") }
            ?: throw SourceException.ParseError("起点公开页面缺少书籍数据")
        return JSONObject(data).getJSONObject("pageContext").getJSONObject("pageProps").getJSONObject("pageData")
    }

    private fun imageUrl(url: String?): String? = if (url?.startsWith("//") == true) "https:$url" else url

    companion object {
        internal const val BOOK_CHAPTER_ID = "book"
        private const val PAGE_SIZE = 20
        private const val SERVER_PAGE_SIZE = 10
        private const val QUOTE_TTL_MS = 24 * 60 * 60_000L
        private val AUTH_CODES = setOf(401, 1001, -2010, -2012)
        private const val CATALOG_MAX_BYTES = 8L * 1024 * 1024
    }
}
