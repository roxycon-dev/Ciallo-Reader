package com.example.source.js

import com.example.comments.NovelCommentItem
import com.example.comments.NovelCommentPage
import com.example.comments.NovelCommentReply
import com.example.comments.NovelCommentReplyPage
import com.example.comments.intOrNull
import com.example.comments.count
import com.example.comments.objects
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup

internal object JsComicCommentBridge {
    val probe = "(typeof src.comic?.loadComments === 'function' || typeof src.comic?.loadChapterComments === 'function')"
    val probeChapter = "(typeof src.comic?.loadChapterComments === 'function')"
    val probeBook = "(typeof src.comic?.loadComments === 'function')"

    fun bookInvocation(comicId: String, subId: String?, page: Int, replyTo: String? = null): String =
        "src.comic.loadComments.call(src, ${quote(comicId)}, ${quote(subId)}, $page, ${quote(replyTo)})"

    fun wnacgBookInvocation(comicId: String, page: Int): String = """
        (async () => {
            const aid = ${quote(comicId)}.match(/\d+/)?.[0];
            if (!aid) return { baseUrl: "", body: "" };
            const baseUrl = src.baseUrl.replace(/\/+$/, "");
            const res = await Network.get(baseUrl + "/?ctl=comment&act=frag&aid=" + aid + "&sort=hot&page=$page", {
                Referer: baseUrl + "/comment-index-aid-" + aid + ".html"
            });
            if (res.status !== 200) throw "HTTP " + res.status;
            return { baseUrl, body: res.body };
        })()
    """.trimIndent()

    fun chapterInvocation(comicId: String, epId: String, page: Int, replyTo: String? = null): String =
        "src.comic.loadChapterComments.call(src, ${quote(comicId)}, ${quote(epId)}, $page, ${quote(replyTo)})"

    fun manwabaInvocation(comicId: String, chapterId: String?, page: Int): String = """
        (async () => {
            const api = (src.api || "https://www.manwacs.cc/api").replace(/\/+$/, "");
            const comic = encodeURIComponent(${quote(comicId)});
            const chapter = ${quote(chapterId)};
            const target = chapter == null ? "&sort=hot" : "&chapter_id=" + encodeURIComponent(chapter) + "&sort=time";
            const res = await Network.get(api + "/comments?comic_id=" + comic + "&page=$page&page_size=20" + target,
                { Accept: "application/json" });
            if (res.status !== 200) throw "HTTP " + res.status;
            return { body: res.body };
        })()
    """.trimIndent()

    fun parseManwabaJson(body: String, sourceId: String, page: Int): NovelCommentPage {
        val response = JSONObject(body)
        require(response.optInt("code") == 200)
        val data = response.getJSONObject("data")
        val total = data.count("total")
        val mapped = JSONObject().put("comments", JSONArray(data.getJSONArray("list").objects().map(::manwabaRow)))
            .put("maxPage", maxOf(page.toLong(), (total + 19L) / 20)).put("totalCount", total)
        return parsePage(mapped, sourceId, page, allowReplies = false)
    }

    private fun manwabaRow(row: JSONObject): JSONObject {
        val user = row.optJSONObject("user")
        val replies = row.optJSONArray("replies")?.objects().orEmpty()
        return JSONObject().put("id", row.opt("id")).put("content", row.opt("content"))
            .put("userName", user?.opt("nickname")).put("avatar", user?.opt("avatar"))
            .put("likes", row.count("likes")).put("time", row.opt("created_at"))
            .put("replies", JSONArray(replies.map(::manwabaRow))).put("replyCount", replies.size)
    }

    private fun quote(value: String?): String = value?.let(JSONObject::quote) ?: "null"

    fun parseWnacgHtml(html: String, baseUrl: String, sourceId: String, page: Int): NovelCommentPage {
        val base = baseUrl.trimEnd('/') + "/"
        val items = Jsoup.parseBodyFragment(html, base).select(".plItem").mapIndexedNotNull { index, row ->
            val content = row.selectFirst(".plText")?.text()?.takeIf { it.isNotBlank() }
                ?: return@mapIndexedNotNull null
            val avatar = row.selectFirst(".plAv[src]")?.let { image ->
                val raw = image.attr("src").trim()
                when {
                    raw.isBlank() -> null
                    raw.startsWith("//") -> "https:$raw"
                    else -> image.absUrl("src").ifBlank { base + raw.trimStart('/') }
                }?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
            }
            NovelCommentItem(
                id = row.attr("data-id").trim().ifBlank { "$sourceId:$page:$index:${content.hashCode()}" },
                author = row.selectFirst(".plName")?.text().orEmpty(),
                avatarUrl = avatar,
                content = content,
                likes = row.selectFirst(".plUp i")?.text()?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                createdAtText = row.selectFirst(".plTime")?.text()?.takeIf { it.isNotBlank() },
                providerId = sourceId,
            )
        }
        val hasMore = items.size >= 10
        return NovelCommentPage(items, hasMore, (page + 1).toString().takeIf { hasMore })
    }

    fun parsePage(data: JSONObject, sourceId: String, page: Int, allowReplies: Boolean): NovelCommentPage {
        val items = rows(data, sourceId, page) { row, id, content ->
            val replies = embeddedReplies(row)
            val replyCount = maxOf(row.count("replyCount"), replies.size)
            NovelCommentItem(
                id = id,
                author = row.optString("userName", "").ifBlank { row.optString("name", "") },
                avatarUrl = row.optString("avatar").takeIf { it.startsWith("http://") || it.startsWith("https://") },
                content = content,
                likes = row.optInt("likes", row.optInt("voteUp")).coerceAtLeast(0),
                replyCount = replyCount,
                createdAtText = time(row),
                providerId = sourceId,
                replies = replies,
                canLoadMoreReplies = allowReplies && replyCount > replies.size && remoteId(row).isNotBlank(),
                hasReplies = replyCount > 0,
            )
        }
        val maxPage = data.optInt("maxPage")
        val hasMore = items.isNotEmpty() && (if (maxPage > 0) page < maxPage else items.size >= 20)
        return NovelCommentPage(items, hasMore, (page + 1).toString().takeIf { hasMore },
            data.intOrNull("totalCount")?.coerceAtLeast(items.size))
    }

    private fun embeddedReplies(row: JSONObject): List<NovelCommentReply> = buildList {
        for (reply in row.optJSONArray("replies")?.objects().orEmpty()) {
            val id = remoteId(reply)
            val content = reply.optString("content", "").trim()
            if (id.isNotBlank() && !reply.isNull("content") && content.isNotBlank()) {
                add(NovelCommentReply(id, reply.optString("userName", ""), content = content,
                    likes = reply.count("likes"), createdAtText = time(reply)))
            }
            addAll(embeddedReplies(reply))
        }
    }

    fun parseReplies(data: JSONObject, sourceId: String, page: Int): NovelCommentReplyPage {
        val items = rows(data, sourceId, page) { row, id, content ->
            NovelCommentReply(id, row.optString("userName", ""), content = content, createdAtText = time(row))
        }
        return NovelCommentReplyPage(items, (page + 1).toString().takeIf {
            items.isNotEmpty() && data.optInt("maxPage") > page
        })
    }

    private fun remoteId(row: JSONObject) = row.optString("id", "").takeUnless { row.isNull("id") }.orEmpty()

    private fun time(row: JSONObject) = row.optString("time").takeIf { it.isNotBlank() && it != "null" }

    private inline fun <T> rows(
        data: JSONObject, sourceId: String, page: Int, item: (JSONObject, String, String) -> T,
    ): List<T> {
        val rows = data.optJSONArray("comments") ?: data.optJSONArray("list") ?: return emptyList()
        return (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            val content = row.optString("content", "").trim()
            if (row.isNull("content") || content.isBlank()) return@mapNotNull null
            val id = remoteId(row).ifBlank { "$sourceId:$page:$index:${content.hashCode()}" }
            item(row, id, content)
        }
    }
}
