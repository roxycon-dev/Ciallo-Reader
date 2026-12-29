package com.example.source.impl

import com.example.comments.NovelCommentItem
import com.example.comments.NovelCommentPage
import com.example.comments.NovelCommentReply
import com.example.comments.NovelCommentReplyPage
import com.example.comments.intOrNull
import com.example.comments.objects
import com.example.comments.stringOrNull
import com.example.source.SourceException
import org.json.JSONObject

internal class AliceSwComments(raw: String, private val base: String, private val page: Int) {
    private val data = JSONObject(raw).let {
        if (it.optInt("code") != 200) throw SourceException.ParseError("爱丽丝书屋评论接口返回异常")
        it.getJSONObject("data")
    }

    fun comments(sourceId: String): NovelCommentPage {
        val items = rows("comments").mapNotNull { row ->
            val content = row.stringOrNull("content")?.trim() ?: return@mapNotNull null
            val commentNo = row.stringOrNull("comment_no")?.trim().orEmpty()
            val replyCount = row.optInt("reply_count").coerceAtLeast(0)
            val user = row.optJSONObject("user")
            NovelCommentItem(
                id = commentNo,
                author = user?.stringOrNull("nickname")?.trim().orEmpty(),
                avatarUrl = avatar(user?.stringOrNull("avatar_url")?.trim()),
                content = content,
                likes = row.optInt("like_count").coerceAtLeast(0),
                replyCount = replyCount,
                createdAtText = date(row),
                isAuthor = user?.optBoolean("is_author") == true,
                providerId = sourceId,
                canLoadMoreReplies = replyCount > 0 && commentNo.isNotBlank(),
                hasReplies = replyCount > 0,
            )
        }
        val hasMore = hasMore(items.isNotEmpty())
        return NovelCommentPage(items, hasMore, nextCursor(hasMore, items.isNotEmpty()),
            data.intOrNull("total")?.coerceAtLeast(0) ?: items.size)
    }

    fun replies(): NovelCommentReplyPage {
        val items = rows("replies").mapNotNull { row ->
            val content = row.stringOrNull("content")?.trim() ?: return@mapNotNull null
            NovelCommentReply(
                id = row.stringOrNull("comment_no")?.trim().orEmpty(),
                author = row.optJSONObject("user")?.stringOrNull("nickname")?.trim().orEmpty(),
                replyToAuthor = row.stringOrNull("reply_to")?.trim(),
                content = content,
                likes = row.optInt("like_count").coerceAtLeast(0),
                createdAtText = date(row),
            )
        }
        return NovelCommentReplyPage(items, nextCursor(hasMore(items.isNotEmpty()), items.isNotEmpty()))
    }

    private fun rows(key: String) =
        (data.optJSONArray(key) ?: data.optJSONArray("comments"))?.objects().orEmpty()

    private fun hasMore(hasItems: Boolean) =
        data.optBoolean("has_more", page < data.optInt("total_pages") && hasItems)

    private fun nextCursor(hasMore: Boolean, hasItems: Boolean) = (page + 1).toString().takeIf { hasMore && hasItems }

    private fun avatar(raw: String?): String? = when {
        raw == null -> null
        raw.startsWith("https://") || raw.startsWith("http://") -> raw
        raw.startsWith("//") -> "https:$raw"
        raw.startsWith("/") -> base.trimEnd('/') + raw
        else -> null
    }

    private fun date(row: JSONObject): String? = row.stringOrNull("created_at")?.trim()?.let { value ->
        if (value.getOrNull(10) == 'T' && value.length >= 16) {
            value.substring(0, 10) + " " + value.substring(11, 16)
        } else value
    }
}
