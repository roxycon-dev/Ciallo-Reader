package com.example.comments

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal fun JSONObject.stringOrNull(key: String): String? =
    opt(key)?.takeUnless { it == JSONObject.NULL }?.let {
        when (it) {
            is String -> it.takeIf(String::isNotBlank)
            is Number -> it.toString()
            else -> null
        }
    }

internal fun JSONObject.intOrNull(key: String): Int? = stringOrNull(key)?.toIntOrNull()
internal fun JSONObject.count(key: String): Int = intOrNull(key)?.coerceAtLeast(0) ?: 0
internal fun JSONObject.flag(key: String): Boolean = optBoolean(key) || intOrNull(key) == 1
internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull(::optJSONObject)

internal fun commentJsonp(body: String): JSONObject {
    val text = body.trim().removePrefix("\uFEFF").trim().removeSuffix(";").trimEnd()
    val opening = text.indexOf('(')
    if (opening < 0 || text.substring(0, opening).trimEnd() != "cb" || !text.endsWith(')')) {
        throw org.json.JSONException("Invalid comment callback")
    }
    val json = JSONTokener(text.substring(opening + 1, text.lastIndex))
    val value = json.nextValue() as? JSONObject ?: throw org.json.JSONException("Invalid comment object")
    if (json.nextClean() != '\u0000') throw org.json.JSONException("Unexpected comment callback content")
    return value
}

internal object CommentJson {
    fun summary(json: JSONObject, providerId: String, providerName: String, bookId: String, chapterId: String) =
        ChapterCommentSummary(
            providerId, providerName, bookId, chapterId, json.count("chapterCommentCount"),
            json.optJSONArray("paragraphSummaries")?.objects().orEmpty().mapNotNull(::paragraph),
            json.optJSONArray("highlights")?.objects().orEmpty().mapNotNull { item(it, providerId) },
            json.count("bookReviewCount"),
            json.optLong("fetchedAtMs", System.currentTimeMillis()),
            json.stringOrNull("notice"),
            json.optJSONArray("quotedComments")?.objects().orEmpty().mapNotNull { item(it, providerId) },
            json.flag("sessionStale"),
        )

    fun summary(value: ChapterCommentSummary): JSONObject = JSONObject()
        .put("providerId", value.providerId).put("providerName", value.providerName)
        .put("remoteBookId", value.remoteBookId).put("remoteChapterId", value.remoteChapterId)
        .put("chapterCommentCount", value.chapterCommentCount).put("bookReviewCount", value.bookReviewCount)
        .put("fetchedAtMs", value.fetchedAtMs).put("notice", value.notice)
        .put("paragraphSummaries", JSONArray(value.paragraphSummaries.map(::paragraph)))
        .put("highlights", JSONArray(value.highlights.map(::item)))
        .put("quotedComments", JSONArray(value.quotedComments.map(::item)))
        .put("sessionStale", value.sessionStale)

    fun page(json: JSONObject, providerId: String): NovelCommentPage {
        val items = json.getJSONArray("items")
        val parsed = items.objects().mapNotNull { item(it, providerId) }
        require(items.length() == 0 || parsed.isNotEmpty()) { "评论列表格式异常" }
        val cursor = json.stringOrNull("nextCursor").takeIf { json.flag("hasMore") }
        return NovelCommentPage(parsed, cursor != null, cursor, json.intOrNull("totalCount")?.coerceAtLeast(0))
    }

    fun page(value: NovelCommentPage): JSONObject = JSONObject()
        .put("items", JSONArray(value.items.map(::item))).put("hasMore", value.hasMore)
        .put("nextCursor", value.nextCursor).put("totalCount", value.totalCount)

    private fun paragraph(json: JSONObject): ParagraphCommentSummary? {
        val index = json.intOrNull("paragraphIndex")
        val quote = json.stringOrNull("quoteText")
        val preview = json.stringOrNull("hotPreview")
        val hash = json.stringOrNull("paragraphHash")
        val anchor = json.stringOrNull("anchorId")
        val anchorText = json.stringOrNull("anchorText")
        val quotes = json.optJSONArray("quotes")?.objects().orEmpty().mapNotNull { row ->
            row.stringOrNull("text")?.let { QuoteHeat(it, row.count("count"), row.strings("avatars")) }
        }
        if (listOf(index, quote, preview, hash, anchor, anchorText).all { it == null } && quotes.isEmpty()) return null
        return ParagraphCommentSummary(index, quote, json.count("count"), anchor, preview, hash,
            anchorText, quotes, json.flag("exactQuoteOnly"))
    }

    private fun paragraph(value: ParagraphCommentSummary): JSONObject = JSONObject()
        .put("paragraphIndex", value.paragraphIndex).put("quoteText", value.quoteText)
        .put("count", value.count).put("anchorId", value.anchorId).put("hotPreview", value.hotPreview)
        .put("paragraphHash", value.paragraphHash).put("anchorText", value.anchorText)
        .put("exactQuoteOnly", value.exactQuoteOnly)
        .put("quotes", JSONArray(value.quotes.map {
            JSONObject().put("text", it.text).put("count", it.count).put("avatars", JSONArray(it.avatars))
        }))

    private fun item(json: JSONObject, providerId: String): NovelCommentItem? {
        val id = json.stringOrNull("id") ?: return null
        val content = json.stringOrNull("content") ?: json.stringOrNull("quoteText") ?: return null
        return NovelCommentItem(
            id, json.optString("author", ""), json.stringOrNull("avatarUrl"), content,
            json.stringOrNull("quoteText"), json.count("likes"), json.count("replyCount"),
            json.stringOrNull("createdAtText"), json.flag("isHot"), json.flag("isAuthor"), providerId,
            json.optJSONArray("replies")?.objects().orEmpty().mapNotNull(::reply),
            json.flag("canLoadMoreReplies"),
            json.stringOrNull("paragraphAnchorId"),
            json.intOrNull("ratingOutOfTen")?.takeIf { it in 1..10 },
            json.flag("hasReplies"),
            json.strings("highlightAvatars"),
        )
    }

    private fun JSONObject.strings(key: String): List<String> =
        optJSONArray(key)?.let { values -> (0 until values.length()).mapNotNull { values.opt(it) as? String } }.orEmpty()

    private fun item(value: NovelCommentItem): JSONObject = JSONObject()
        .put("id", value.id).put("author", value.author).put("avatarUrl", value.avatarUrl)
        .put("content", value.content).put("quoteText", value.quoteText).put("likes", value.likes)
        .put("replyCount", value.replyCount).put("createdAtText", value.createdAtText)
        .put("isHot", value.isHot).put("isAuthor", value.isAuthor)
        .put("replies", JSONArray(value.replies.map(::reply)))
        .put("canLoadMoreReplies", value.canLoadMoreReplies)
        .put("paragraphAnchorId", value.paragraphAnchorId)
        .put("ratingOutOfTen", value.ratingOutOfTen)
        .put("hasReplies", value.hasReplies)
        .put("highlightAvatars", JSONArray(value.highlightAvatars))

    private fun reply(json: JSONObject): NovelCommentReply? {
        return NovelCommentReply(
            json.stringOrNull("id") ?: return null, json.optString("author", ""), json.stringOrNull("replyToAuthor"),
            json.stringOrNull("content") ?: return null, json.count("likes"), json.stringOrNull("createdAtText"),
        )
    }

    private fun reply(value: NovelCommentReply): JSONObject = JSONObject()
        .put("id", value.id).put("author", value.author).put("replyToAuthor", value.replyToAuthor)
        .put("content", value.content).put("likes", value.likes).put("createdAtText", value.createdAtText)

    fun binding(json: JSONObject) = CommentSourceBinding(
        json.getString("localBookKey"), json.getString("providerId"), json.getString("providerName"),
        json.getString("remoteBookId"), json.getString("remoteBookTitle"), json.optString("remoteAuthor", ""),
        json.optInt("chapterOffset"), json.optBoolean("disabled"), json.optLong("updatedAtMs"),
    )

    fun binding(value: CommentSourceBinding): JSONObject = JSONObject()
        .put("localBookKey", value.localBookKey).put("providerId", value.providerId)
        .put("providerName", value.providerName).put("remoteBookId", value.remoteBookId)
        .put("remoteBookTitle", value.remoteBookTitle).put("remoteAuthor", value.remoteAuthor)
        .put("chapterOffset", value.chapterOffset).put("disabled", value.disabled).put("updatedAtMs", value.updatedAtMs)
}
