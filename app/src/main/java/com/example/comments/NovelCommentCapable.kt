package com.example.comments

import com.example.source.SourceException
import com.example.source.SourceResult

interface NovelCommentCapable {
    val supportsNovelComments: Boolean get() = false

    /** Runtime-backed sources may need to initialize before their capability is known. */
    suspend fun probeNovelComments(): Boolean = supportsNovelComments

    suspend fun getChapterCommentSummary(bookId: String, chapterId: String): SourceResult<ChapterCommentSummary> =
        unsupportedComments()

    suspend fun getParagraphComments(
        bookId: String, chapterId: String, paragraphIndex: Int, anchorId: String? = null, cursor: String? = null,
    ): SourceResult<NovelCommentPage> = unsupportedComments()

    suspend fun getChapterComments(
        bookId: String, chapterId: String, cursor: String? = null,
    ): SourceResult<NovelCommentPage> = unsupportedComments()

    suspend fun getBookReviews(bookId: String, cursor: String? = null): SourceResult<NovelCommentPage> =
        unsupportedComments()

    suspend fun getCommentReplies(
        bookId: String, chapterId: String, commentId: String, paragraphAnchorId: String? = null, cursor: String? = null,
    ): SourceResult<NovelCommentReplyPage> = unsupportedComments()
}

interface NovelCommentProvider : NovelCommentCapable {
    val id: String
    val name: String
    val available: Boolean get() = true
    val supportsAutoMatch: Boolean get() = false
    override val supportsNovelComments: Boolean get() = true

    suspend fun enrichSummary(summary: ChapterCommentSummary): ChapterCommentSummary = summary

    suspend fun searchBooks(keyword: String): SourceResult<List<CommentRemoteBook>>
    suspend fun getChapters(bookId: String): SourceResult<List<CommentRemoteChapter>>
}

internal const val UNSUPPORTED_COMMENT_MESSAGE = "该书源暂不支持此类评论"

internal fun unsupportedComments(message: String = UNSUPPORTED_COMMENT_MESSAGE): SourceResult.Error =
    SourceResult.Error(SourceException.ParseError(message))

internal fun SourceResult.Error.isUnsupportedComment(): Boolean {
    if (exception !is SourceException.ParseError) return false
    val message = exception.errorMsg
    return message == UNSUPPORTED_COMMENT_MESSAGE ||
        message.contains("暂不支持此类评论") ||
        message.contains("暂未提供可公开访问的")
}
