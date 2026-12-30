package com.example.comments

import com.example.source.SharedHttpTransport
import com.example.source.SourceResult
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.io.IOException
import java.io.InterruptedIOException
import java.net.Proxy
import java.net.SocketTimeoutException
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

class Wenku8CommentProvider internal constructor(
    client: OkHttpClient,
    private val searchHost: HttpUrl,
    forumHost: HttpUrl,
    minimumIntervalMs: Long = 400,
    private val failover: HostFailover = HostFailover("wenku8", listOf(forumHost.toString())),
    clock: () -> Long = android.os.SystemClock::elapsedRealtime,
) : NovelCommentProvider {
    constructor() : this(null)

    internal constructor(cache: CommentCacheStore?) : this(
        SharedHttpTransport.builder().callTimeout(15, TimeUnit.SECONDS).build(),
        "https://wenku8.ywy.moe/".toHttpUrl(),
        "https://www.wenku8.net/".toHttpUrl(),
        failover = HostFailover("wenku8", listOf("https://www.wenku8.net/", "https://www.wenku8.cc/"), cache),
    )

    override val id = "wenku8"
    override val name = "轻小说文库"
    override val supportsAutoMatch = true
    private val transport = CommentHttp(client, name, minimumIntervalMs, clock)
    private val forumClient = failover.client(client)
    private val forumTransport = CommentHttp(forumClient, name, minimumIntervalMs, clock, retryUpstream = true)
    private val directForumTransport by lazy {
        CommentHttp(forumClient.newBuilder().proxy(Proxy.NO_PROXY).build(), name, minimumIntervalMs, clock,
            retryUpstream = true)
    }

    override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> =
        commentResult("轻小说文库搜索") {
            val query = keyword.trim().take(120)
            if (query.isEmpty()) return@commentResult emptyList()
            val url = searchHost.newBuilder().addPathSegments("api/books").addQueryParameter("q", query)
                .addQueryParameter("page", "1").addQueryParameter("limit", "10").build()
            val request = Request.Builder().url(url).header("Accept", "application/json")
                .header("User-Agent", COMMENT_DESKTOP_USER_AGENT)
                .header("Referer", SEARCH_REFERER.toString()).build()
            transport.json(request).getJSONArray("items").objects().mapNotNull { row ->
                val bookId = (row.stringOrNull("id") ?: row.stringOrNull("aid"))
                    ?.takeIf(::isNumericCommentId) ?: return@mapNotNull null
                val title = row.stringOrNull("title") ?: return@mapNotNull null
                val cover = row.stringOrNull("coverUrl")?.let(SEARCH_REFERER::resolve)?.toString()
                val synopsis = row.stringOrNull("synopsis")?.let { Jsoup.parse(it).text() }.orEmpty()
                CommentRemoteBook(id, name, bookId, title, row.stringOrNull("author").orEmpty(), cover, synopsis)
            }.distinctBy { it.bookId }
        }

    override suspend fun getChapters(bookId: String): SourceResult<List<CommentRemoteChapter>> =
        commentResult("轻小说文库条目") {
            listOf(CommentRemoteChapter(requireNumericCommentId(bookId, name), "吐槽吧书评", 0))
        }

    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String): SourceResult<ChapterCommentSummary> =
        commentResult("吐槽吧书评摘要") {
            val subjectId = requireNumericCommentId(bookId, name)
            val page = getBookReviews(subjectId, null).commentValue()
            ChapterCommentSummary(id, name, subjectId, chapterId, bookReviewCount = page.totalCount ?: page.items.size)
        }

    override suspend fun getBookReviews(bookId: String, cursor: String?): SourceResult<NovelCommentPage> =
        commentResult("吐槽吧书评") {
            val subjectId = requireNumericCommentId(bookId, name)
            val page = commentPageNumber(cursor, name)
            val (url, document) = forumPage("reviews.php", "aid", subjectId, page)
            val items = document.select("table.grid tr").mapNotNull { row ->
                val cells = row.children().filter { it.normalName() == "td" }
                val titleIndex = cells.indexOfFirst { it.selectFirst("a[href*=reviewshow.php?rid=]") != null }
                if (titleIndex < 0) return@mapNotNull null
                val link = cells[titleIndex].selectFirst("a[href*=reviewshow.php?rid=]") ?: return@mapNotNull null
                if (link.closest("tr") != row) return@mapNotNull null
                val threadId = failover.resolve(url, link.attr("href"))?.queryParameter("rid")
                    ?.takeIf(::isNumericCommentId) ?: return@mapNotNull null
                val content = link.text().takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val details = cells.drop(titleIndex + 1)
                val countsIndex = details.indexOfFirst { REPLY_CLICKS.matches(it.text()) }
                val replies = details.getOrNull(countsIndex)?.text()?.substringBefore('/')?.trim()?.toIntOrNull() ?: 0
                val author = details.firstNotNullOfOrNull { it.selectFirst("a[href*=userpage.php]")?.text() }
                    ?: details.getOrNull(countsIndex + 1)?.text().orEmpty()
                val date = details.firstNotNullOfOrNull { DATE.find(it.text())?.value }
                NovelCommentItem(threadId, author, content = content, replyCount = replies,
                    createdAtText = date, isHot = replies >= 10, providerId = id, canLoadMoreReplies = true)
            }.distinctBy { it.id }
            val next = nextPage(document, url, "aid", subjectId, page)
            NovelCommentPage(items, hasMore = next != null, nextCursor = next)
        }

    override suspend fun getCommentReplies(
        bookId: String, chapterId: String, commentId: String, paragraphAnchorId: String?, cursor: String?,
    ): SourceResult<NovelCommentReplyPage> = commentResult("吐槽吧帖子回复") {
        requireNumericCommentId(bookId, name)
        val threadId = requireNumericCommentId(commentId, name)
        val page = commentPageNumber(cursor, name)
        val (url, document) = forumPage("reviewshow.php", "rid", threadId, page)
        val items = document.select("table.grid").mapIndexedNotNull { index, table ->
            val cells = table.select("tr").asSequence().filter { it.closest("table") == table }
                .map { row -> row.children().filter { it.normalName() == "td" } }
                .firstOrNull { it.size >= 2 } ?: return@mapIndexedNotNull null
            val user = cells.firstOrNull() ?: return@mapIndexedNotNull null
            val userLink = user.selectFirst("a[href*=userpage.php]")
            if (userLink == null && !user.hasClass("odd") && !user.hasClass("even")) return@mapIndexedNotNull null
            val body = cells.getOrNull(1)?.clone() ?: return@mapIndexedNotNull null
            val author = userLink?.text() ?: user.wholeText().lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
            body.select("blockquote").remove()
            body.select("div, p, tr").forEach { it.after("\n") }
            val lines = body.wholeText().lines().map(String::trim)
            val date = lines.firstNotNullOfOrNull { POST_HEADER.matchEntire(it)?.groupValues?.get(1) }
                ?: DATE.find(user.text())?.value
            val content = lines.filterNot { POST_HEADER.matches(it) || QUOTE_HEADER.containsMatchIn(it) }
                .joinToString("\n").trim().takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
            NovelCommentReply("$threadId:$page:$index", author, content = content, createdAtText = date)
        }
        NovelCommentReplyPage(items, nextPage(document, url, "rid", threadId, page))
    }

    private suspend fun forumPage(file: String, key: String, itemId: String, page: Int): Pair<HttpUrl, Element> =
        failover.tryHosts { origin ->
            val url = origin.newBuilder().addPathSegments("modules/article/$file")
                .addQueryParameter(key, itemId).addQueryParameter("page", page.toString()).build()
            val request = Request.Builder().url(url)
                .header("User-Agent", COMMENT_DESKTOP_USER_AGENT).build()
            val html = try {
                forumTransport.html(request, GB18030)
            } catch (error: IOException) {
                currentCoroutineContext().ensureActive()
                if (!allowsWenku8DirectRetry(url, error)) throw error
                directForumTransport.html(request, GB18030)
            }
            url to Jsoup.parse(html, url.toString())
        }

    private fun nextPage(document: Element, url: HttpUrl, key: String, itemId: String, page: Int): String? {
        val next = (page + 1).toString()
        return next.takeIf {
            page < Int.MAX_VALUE - 1 && document.select("a[href]").any { link ->
                val target = failover.resolve(url, link.attr("href"))
                target != null && target.host == url.host && target.encodedPath == url.encodedPath &&
                    target.queryParameter(key) == itemId &&
                    (target.queryParameter("page") == next || (link.hasClass("next") && target.queryParameter("page") == null))
            }
        }
    }

    private companion object {
        val SEARCH_REFERER = "https://wenku8.ywy.moe/".toHttpUrl()
        val GB18030: Charset = Charset.forName("GB18030")
        val REPLY_CLICKS = Regex("""[0-9]+\s*/\s*[0-9]+""")
        val DATE = Regex("""[0-9]{4}-[0-9]{1,2}-[0-9]{1,2}(?:\s+[0-9]{2}:[0-9]{2}(?::[0-9]{2})?)?""")
        val POST_HEADER = Regex("""(?:(?:发表于|发表时间|回复时间|时间)\s*[：:]?\s*)?($DATE)""")
        val QUOTE_HEADER = Regex("""^(?:引用(?:自|第|内容|[：:])|原帖由)""")
    }
}

internal fun allowsWenku8DirectRetry(url: HttpUrl, error: IOException): Boolean =
    (url.host == "www.wenku8.net" || url.host == "www.wenku8.cc") &&
        generateSequence<Throwable>(error) { it.cause }.any {
            it is SocketTimeoutException || it is InterruptedIOException && it.message == "timeout"
        }
