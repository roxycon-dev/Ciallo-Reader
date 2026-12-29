package com.example.comments

import com.example.source.SharedHttpTransport
import com.example.source.SourceException
import com.example.source.SourceResult
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.util.concurrent.TimeUnit

class TencentComicCommentProvider internal constructor(
    client: OkHttpClient,
    private val host: HttpUrl,
    minimumIntervalMs: Long = 400,
) : NovelCommentProvider {
    constructor() : this(SharedHttpTransport.builder().callTimeout(15, TimeUnit.SECONDS).build(), WEB_HOST)

    override val id = "tencentcomic"
    override val name = "腾讯动漫"
    override val supportsAutoMatch = true
    private val transport = CommentHttp(client, name, minimumIntervalMs, concurrency = 2)

    override suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>> = commentResult(name) {
        val query = keyword.trim().take(120)
        if (query.isEmpty()) return@commentResult emptyList()
        val url = host.newBuilder().addPathSegments("Comic/searchList/search").addPathSegment(query).build()
        val request = Request.Builder().url(url).header("User-Agent", DESKTOP_USER_AGENT).build()
        val doc = Jsoup.parse(transport.html(request, Charsets.UTF_8), WEB_HOST.toString())
        doc.select("a[href*='/Comic/comicInfo/id/']").mapNotNull { link ->
            val bookId = workId(link) ?: return@mapNotNull null
            val card = link.closest(".ret-search-item, .search-result-item, .search-item, .comic-item, li") ?: link
            val titleLinks = card.select("a[href*='/Comic/comicInfo/id/']").filter { workId(it) == bookId }
            val img = card.selectFirst("img[data-original], img[src]")
            val heading = card.selectFirst(".mod_book_name a, h3 a, h4 a")?.takeIf { workId(it) == bookId }
            val title = heading?.text()?.takeIf(String::isNotBlank)
                ?: titleLinks.firstNotNullOfOrNull { it.attr("title").takeIf(String::isNotBlank) }
                ?: titleLinks.firstNotNullOfOrNull { it.text().takeIf(String::isNotBlank) }
                ?: img?.attr("alt")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val author = card.selectFirst(".mod_book_author, .ret-search-item-author, .ret-search-author, .author, [data-author]")?.let {
                it.attr("data-author").ifBlank { it.text() }.replaceFirst(AUTHOR_LABEL, "")
            }.orEmpty()
            val cover = img?.let { it.attr("data-original").ifBlank { it.attr("src") }.takeIf(String::isNotBlank) }
                ?.let(WEB_HOST::resolve)?.toString()
            val intro = card.selectFirst(".mod_book_desc, .ret-search-item-desc, .ret-search-item-txt, .intro, .description, .desc")?.text().orEmpty()
            CommentRemoteBook(id, name, bookId, title, author, cover, intro)
        }.distinctBy { it.bookId }
    }

    override suspend fun getChapters(bookId: String): SourceResult<List<CommentRemoteChapter>> = commentResult(name) {
        listOf(CommentRemoteChapter(requireNumericCommentId(bookId, name), "全书讨论", 0))
    }

    override suspend fun getChapterCommentSummary(bookId: String, chapterId: String) = commentResult(name) {
        val page = getBookReviews(bookId, null).commentValue()
        ChapterCommentSummary(id, name, bookId, chapterId.ifBlank { bookId }, bookReviewCount = page.items.size)
    }

    override suspend fun getBookReviews(bookId: String, cursor: String?) = commentResult(name) {
        val subject = requireNumericCommentId(bookId, name)
        val page = commentPageNumber(cursor, name)
        val all: List<NovelCommentItem>
        val featured: List<NovelCommentItem>
        if (page == 1) {
            val (allResult, featuredResult) = coroutineScope {
                val normal = async { commentResult(name) { topics(subject, page, type = 2) } }
                val pinned = async { commentResult(name) { topics(subject, page, type = 1) } }
                normal.await() to pinned.await()
            }
            all = allResult.getOrNull().orEmpty()
            featured = featuredResult.getOrNull().orEmpty()
            if (featured.isEmpty() && allResult is SourceResult.Error) allResult.commentValue()
        } else {
            all = topics(subject, page, type = 2)
            featured = emptyList()
        }
        val items = (featured + all).distinctBy { it.id }
        val next = (page + 1).toString().takeIf { all.isNotEmpty() }
        NovelCommentPage(items, next != null, next)
    }

    internal suspend fun topics(subject: String, page: Int, type: Int): List<NovelCommentItem> {
        val url = topicUrl("topicList", page, type).addQueryParameter("targetId", subject).build()
        val doc = fragment(url, subject)
        return doc.select(".comment-list-content-wr[data-c]").mapNotNull { row ->
            val content = row.textAt(".comment-content-detail") ?: return@mapNotNull null
            val topicId = row.attr("data-c").trim()
            val reply = row.selectFirst(".comment-reply-num, [data-reply-count]") ?: row.selectFirst(".comment-reply-btn")
            val replyCount = reply?.attr("data-reply-count")?.toIntOrNull()
                ?: reply?.text()?.filter(Char::isDigit)?.toIntOrNull() ?: 0
            val hasReplies = replyCount > 0
            NovelCommentItem(topicId.ifBlank { "$page:${content.hashCode()}" }, row.textAt(".comment-content-name").orEmpty(),
                content = content, likes = row.textAt(".comment-zan-num")?.filter(Char::isDigit)?.toIntOrNull() ?: 0,
                replyCount = replyCount, createdAtText = row.textAt(".comment-time"), providerId = id,
                hasReplies = hasReplies, canLoadMoreReplies = topicId.isNotBlank() && hasReplies)
        }.distinctBy { it.id }
    }

    override suspend fun getCommentReplies(
        bookId: String, chapterId: String, commentId: String, paragraphAnchorId: String?, cursor: String?,
    ) = commentResult(name) {
        val subject = requireNumericCommentId(bookId, name)
        if (commentId.isBlank() || commentId.length > 120 || commentId.any(Char::isISOControl)) {
            throw SourceException.ParseError("腾讯动漫讨论 ID 无效")
        }
        val page = commentPageNumber(cursor, name)
        val url = topicUrl("loadComment", page).addQueryParameter("comic_id", subject)
            .addQueryParameter("topic_id", commentId).build()
        val items = fragment(url, subject).select(".comment-reply-main-wr[data-c]").mapNotNull { row ->
            val replyId = row.attr("data-c").trim().takeIf(String::isNotBlank) ?: return@mapNotNull null
            val content = row.textAt(".comment-reply-content") ?: return@mapNotNull null
            NovelCommentReply(replyId, row.textAt(".comment-reply-name").orEmpty(), content = content,
                createdAtText = row.textAt(".comment-reply-time"))
        }.distinctBy { it.id }
        NovelCommentReplyPage(items, (page + 1).toString().takeIf { items.isNotEmpty() })
    }

    private fun topicUrl(path: String, page: Int, type: Int = 1) = host.newBuilder().addPathSegment("Community").addPathSegment(path)
        .addQueryParameter("page", page.toString()).addQueryParameter("type", type.toString()).addQueryParameter("hd", "0")

    private suspend fun fragment(url: HttpUrl, bookId: String): Element {
        val request = Request.Builder().url(url).header("Referer", "${WEB_HOST}Comic/comicInfo/id/$bookId")
            .header("X-Requested-With", "XMLHttpRequest").header("User-Agent", DESKTOP_USER_AGENT).build()
        val html = transport.html(request, Charsets.UTF_8).trim().removePrefix("\uFEFF")
        return Jsoup.parseBodyFragment(html.replaceFirst(STATUS_PREFIX, ""))
    }

    private fun workId(link: Element) = WORK_ID.find(link.attr("href"))?.groupValues?.get(1)?.takeIf(::isNumericCommentId)
    private fun Element.textAt(selector: String) = selectFirst(selector)?.text()?.trim()?.takeIf(String::isNotBlank)

    private companion object {
        val WEB_HOST = "https://ac.qq.com/".toHttpUrl()
        val WORK_ID = Regex("""/Comic/comicInfo/id/([0-9]+)(?:[/#?]|$)""")
        val STATUS_PREFIX = Regex("""^\s*[0-9]+\s*(?=<)""")
        val AUTHOR_LABEL = Regex("""^作者\s*[:：]?\s*""")
        const val DESKTOP_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36"
    }
}
