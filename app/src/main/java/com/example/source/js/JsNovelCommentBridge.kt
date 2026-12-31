package com.example.source.js

import com.example.comments.CommentJson
import org.json.JSONObject

internal object JsNovelCommentBridge {
    val hooks = listOf("loadCommentSummary", "loadParagraphComments", "loadChapterComments", "loadBookReviews")
    val probe = hooks.joinToString(prefix = "(", postfix = ")", separator = " || ") {
        "typeof src.novel?.$it === 'function'"
    }

    fun invocation(method: String, args: List<Any?>): String {
        require(method in hooks)
        val arguments = args.joinToString { value ->
            when (value) {
                null -> "null"
                is Int -> value.toString()
                is String -> JSONObject.quote(value)
                else -> error("无效评论参数")
            }
        }
        return """
            (() => {
                const fn = src.novel?.$method;
                if (typeof fn !== 'function') throw new Error('该书源暂不支持此类评论');
                return fn.call(src, $arguments);
            })()
        """.trimIndent()
    }

    fun summary(data: JSONObject, id: String, name: String, bookId: String, chapterId: String) =
        CommentJson.summary(data, id, name, bookId, chapterId).also {
            require(listOf("chapterCommentCount", "paragraphSummaries", "highlights", "bookReviewCount", "notice")
                .any(data::has)) { "评论摘要缺少有效字段" }
        }

    fun page(data: JSONObject, id: String) = CommentJson.page(data, id)
}
