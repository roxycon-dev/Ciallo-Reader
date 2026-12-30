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
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit

class JjwxcCommentProvider internal constructor(
    client: OkHttpClient,
    private val searchHost: HttpUrl,
    private val apiHost: HttpUrl,
    minimumIntervalMs: Long = 400,
    clock: () -> Long = android.os.SystemClock::elapsedRealtime,
) : NovelCommentProvider {
    constructor() : this(
        SharedHttpTransport.builder().callTimeout(15, TimeUnit.SECONDS).build(),
        "https://www.jjwxc.net/".toHttpUrl(),
        "https://app-cdn.jjwxc.net/".toHttpUrl(),
    )

    override val id = "jjwxc"
    override val name = "晋江文学城"
    override val supportsAutoMatch = true
    private val transport = CommentHttp(client, name, minimumIntervalMs, clock)

    override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> =
        commentResult("晋江搜索") {
            val query = keyword.trim().take(150)
            if (query.isEmpty()) return@commentResult emptyList()
            val url = searchHost.newBuilder().addPathSegment("search.php")
                .addEncodedQueryParameter("kw", URLEncoder.encode(query, GB18030.name()))
                .addQueryParameter("t", "1").build()
            val document = Jsoup.parse(
                transport.html(Request.Builder().url(url).header("User-Agent", COMMENT_DESKTOP_USER_AGENT).build(), GB18030),
            )
            val links = document.select("#search_result > div > h3.title > a[href*=onebook.php]")
                .ifEmpty { document.select("tr > td > a[href*=onebook.php]") }
            links.mapNotNull { link ->
                val bookId = BOOK_ID.find(link.attr("href"))?.groupValues?.get(1) ?: return@mapNotNull null
                val title = link.text().takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val result = link.closest("h3.title")?.parent() ?: link.closest("tr") ?: return@mapNotNull null
                val author = result.selectFirst("a[href*=oneauthor.php]")?.text().orEmpty()
                val intro = result.selectFirst(".intro")?.text().orEmpty()
                CommentRemoteBook(id, name, bookId, title, author, intro = intro)
            }.distinctBy { it.bookId }
        }

    override suspend fun getChapters(bookId: String): SourceResult<List<CommentRemoteChapter>> =
        commentResult("晋江目录") {
            val url = apiHost.newBuilder().addPathSegments("androidapi/chapterList")
                .addQueryParameter("novelId", requireId(bookId)).addQueryParameter("more", "0")
                .addQueryParameter("whole", "1").build()
            val response = json(url)
            val data = response.optJSONObject("data") ?: response
            data.getJSONArray("chapterlist").objects().mapNotNull { row ->
                val chapterId = row.stringOrNull("chapterid")?.takeIf(::isId) ?: return@mapNotNull null
                val title = row.stringOrNull("chaptername") ?: return@mapNotNull null
                if (row.intOrNull("chaptertype") == 1) return@mapNotNull null
                chapterId to title
            }.distinctBy { it.first }.mapIndexed { index, (chapterId, title) ->
                CommentRemoteChapter(chapterId, title, index)
            }
        }

    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String): SourceResult<ChapterCommentSummary> =
        commentResult("晋江评论摘要") {
            val feed = chapterFeed(bookId, chapterId, null).commentValue()
            val page = feed.page
            val quoted = page.items.filter { it.quoteText != null || it.paragraphAnchorId != null }
            ChapterCommentSummary(
                id, name, bookId, chapterId, chapterCommentCount = page.totalCount ?: page.items.size,
                paragraphSummaries = quoted.groupBy { it.paragraphAnchorId ?: it.quoteText }.values.map { items ->
                    val anchor = items.first().paragraphAnchorId
                    val quotedItem = items.filter { it.quoteText != null }.maxByOrNull { it.quoteText.orEmpty().length }
                    val confidence = if (quotedItem != null && quotedItem.id in feed.truncatedIds) AnchorConfidence.PREFIX else AnchorConfidence.QUOTE
                    ParagraphCommentSummary(paragraphIndex = anchor?.toIntOrNull()?.minus(1), quoteText = quotedItem?.quoteText,
                        count = items.size, anchorId = anchor, anchorConfidence = confidence)
                },
                quotedComments = quoted,
            )
        }

    override suspend fun getChapterComments(bookId: String, chapterId: String, cursor: String?): SourceResult<NovelCommentPage> =
        chapterFeed(bookId, chapterId, cursor).map { it.page }

    private data class ChapterFeed(val page: NovelCommentPage, val truncatedIds: Set<String>)

    private suspend fun chapterFeed(bookId: String, chapterId: String, cursor: String?): SourceResult<ChapterFeed> =
        commentResult("晋江章评") {
            val offset = cursor?.let {
                it.toIntOrNull()?.takeIf { value -> value in 1..Int.MAX_VALUE - PAGE_SIZE }
                    ?: throw SourceException.ParseError("晋江章评分页游标无效")
            } ?: 0
            val url = apiHost.newBuilder().addPathSegments("comment/getCommentList")
                .addQueryParameter("novelId", requireId(bookId)).addQueryParameter("chapterId", requireId(chapterId))
                .addQueryParameter("limit", PAGE_SIZE.toString()).addQueryParameter("offset", offset.toString())
                .addQueryParameter("versionCode", "353").build()
            val data = json(url).getJSONObject("data")
            val total = data.intOrNull("commentTotal")?.coerceAtLeast(0)
            val rows = data.getJSONArray("commentList")
            val truncated = mutableSetOf<String>()
            val items = rows.objects().mapNotNull { row ->
                val raw = row.stringOrNull("paragraph_content")?.let(CommentMatcher::plainAnchorText)?.trim()
                val item = comment(row, raw?.replace(ELLIPSIS, "")?.trimEnd()?.takeIf { it.isNotBlank() })
                if (item != null && raw != null && ELLIPSIS.containsMatchIn(raw)) truncated += item.id
                item
            }.distinctBy { it.id }
            val next = rows.length().takeIf { it in 1..PAGE_SIZE }
                ?.let { offset + it }?.takeIf { it < (total ?: 0) }
            ChapterFeed(NovelCommentPage(items, hasMore = next != null, nextCursor = next?.toString(), totalCount = total),
                truncated)
        }

    override suspend fun getParagraphComments(
        bookId: String, chapterId: String, paragraphIndex: Int, anchorId: String?, cursor: String?,
    ): SourceResult<NovelCommentPage> = getChapterComments(bookId, chapterId, cursor).map { page ->
        val paragraphId = anchorId ?: (paragraphIndex + 1).toString()
        page.copy(items = page.items.filter { it.paragraphAnchorId == paragraphId }, totalCount = null)
    }

    override suspend fun getCommentReplies(
        bookId: String, chapterId: String, commentId: String, paragraphAnchorId: String?, cursor: String?,
    ): SourceResult<NovelCommentReplyPage> = commentResult("晋江回复") {
        val novelId = requireId(bookId)
        val cid = requireId(commentId)
        val offset = cursor?.let {
            it.toIntOrNull()?.takeIf { value -> value in 1..Int.MAX_VALUE - PAGE_SIZE }
                ?: throw SourceException.ParseError("晋江回复分页游标无效")
        } ?: 0
        val url = apiHost.newBuilder().addPathSegments("comment/getReplyList")
            .addQueryParameter("novelId", novelId)
            .addQueryParameter("commentId", cid)
            .addQueryParameter("limit", PAGE_SIZE.toString())
            .addQueryParameter("offset", offset.toString())
            .addQueryParameter("versionCode", "353").build()
        val response = json(url)
        val rows = response.optJSONArray("data") ?: response.optJSONObject("data")?.optJSONArray("replyList")
        val items = rows?.objects().orEmpty().mapNotNull(::reply).distinctBy { it.id }
        val next = rows?.length()?.takeIf { it >= PAGE_SIZE }?.let { (offset + it).toString() }
        NovelCommentReplyPage(items, next)
    }

    private fun comment(row: JSONObject, quote: String?): NovelCommentItem? {
        val commentId = row.stringOrNull("commentId") ?: return null
        val body = row.stringOrNull("commentBody") ?: return null
        val replies = row.optJSONArray("replyAll")?.objects().orEmpty().mapNotNull(::reply).distinctBy { it.id }
        val replyCount = maxOf(row.count("replyTotal"), replies.size)
        return NovelCommentItem(
            commentId, row.optString("commentAuthor", ""), row.stringOrNull("userCover"), body,
            quoteText = quote,
            paragraphAnchorId = row.intOrNull("paragraph_id")?.takeIf { it > 0 }?.toString(),
            likes = row.count("agreenum"), replyCount = replyCount,
            createdAtText = row.stringOrNull("commentDate"), isAuthor = row.flag("isAuthor"), providerId = id,
            replies = replies, hasReplies = replyCount > 0, canLoadMoreReplies = replyCount > replies.size,
        )
    }

    private fun reply(row: JSONObject): NovelCommentReply? {
        return NovelCommentReply(
            row.stringOrNull("replyId") ?: return null,
            row.optString("replyAuthor", ""),
            content = row.stringOrNull("replyBody") ?: return null,
            likes = row.count("agreenum"), createdAtText = row.stringOrNull("replyDate"),
        )
    }

    private suspend fun json(url: HttpUrl): JSONObject =
        transport.json(Request.Builder().url(url).header("User-Agent", COMMENT_DESKTOP_USER_AGENT).build())

    private fun requireId(value: String): String = value.takeIf(::isId)
        ?: throw SourceException.ParseError("晋江书籍或章节 ID 无效")

    private fun isId(value: String): Boolean = value.toLongOrNull()?.let { it > 0 } == true &&
        value.all { it in '0'..'9' }

    private companion object {
        val GB18030: Charset = Charset.forName("GB18030")
        val BOOK_ID = Regex("""[?&]novelid=([0-9]+)(?:[&#]|$)""", RegexOption.IGNORE_CASE)
        val ELLIPSIS = Regex("""(?:…+|\.{3,})$""")
        const val PAGE_SIZE = 20
    }
}
