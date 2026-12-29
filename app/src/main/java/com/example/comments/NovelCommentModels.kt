package com.example.comments

import androidx.compose.runtime.Immutable

@Immutable
data class QuoteHeat(val text: String, val count: Int, val avatars: List<String> = emptyList())

enum class CommentHeat { WARM, HOT, BLAZING }

enum class AnchorKind { QUOTE, PARAGRAPH_TEXT, ORDINAL }

@Immutable
data class QuoteSpan(
    val range: IntRange,
    val heat: CommentHeat,
    val key: String,
    val count: Int,
    val quoteText: String,
    val avatars: List<String> = emptyList(),
)

enum class CommentAnchorKind { PARAGRAPH_INDEX, QUOTE_TEXT, CHAPTER, BOOK, PARAGRAPH_HASH }

data class ParagraphCommentSummary(
    val paragraphIndex: Int?,
    val quoteText: String? = null,
    val count: Int,
    val anchorId: String? = null,
    val hotPreview: String? = null,
    val paragraphHash: String? = null,
    val anchorText: String? = null,
    val quotes: List<QuoteHeat> = emptyList(),
    /** A book-wide quote with weak chapter association requires an exact match. */
    val exactQuoteOnly: Boolean = false,
) {
    val anchorKind: CommentAnchorKind
        get() = when {
            paragraphHash != null -> CommentAnchorKind.PARAGRAPH_HASH
            paragraphIndex != null -> CommentAnchorKind.PARAGRAPH_INDEX
            else -> CommentAnchorKind.QUOTE_TEXT
        }
}

data class NovelCommentReply(
    val id: String,
    val author: String,
    val replyToAuthor: String? = null,
    val content: String,
    val likes: Int = 0,
    val createdAtText: String? = null,
)

data class NovelCommentItem(
    val id: String,
    val author: String,
    val avatarUrl: String? = null,
    val content: String,
    val quoteText: String? = null,
    val likes: Int = 0,
    val replyCount: Int = 0,
    val createdAtText: String? = null,
    val isHot: Boolean = false,
    val isAuthor: Boolean = false,
    val providerId: String,
    val replies: List<NovelCommentReply> = emptyList(),
    val canLoadMoreReplies: Boolean = false,
    val paragraphAnchorId: String? = null,
    val ratingOutOfTen: Int? = null,
    val hasReplies: Boolean = false,
    val highlightAvatars: List<String> = emptyList(),
)

internal val NovelCommentItem.isWeReadHighlight: Boolean
    get() = providerId == "weread" && isHot && author.isBlank()

data class ChapterCommentSummary(
    val providerId: String,
    val providerName: String,
    val remoteBookId: String,
    val remoteChapterId: String,
    val chapterCommentCount: Int = 0,
    val paragraphSummaries: List<ParagraphCommentSummary> = emptyList(),
    val highlights: List<NovelCommentItem> = emptyList(),
    val bookReviewCount: Int = 0,
    val fetchedAtMs: Long = System.currentTimeMillis(),
    val notice: String? = null,
    val quotedComments: List<NovelCommentItem> = emptyList(),
    val sessionStale: Boolean = false,
)

data class NovelCommentReplyPage(
    val items: List<NovelCommentReply>,
    val nextCursor: String? = null,
)

data class NovelCommentPage(
    val items: List<NovelCommentItem>,
    val hasMore: Boolean = false,
    val nextCursor: String? = null,
    val totalCount: Int? = null,
)

data class CommentRemoteBook(
    val providerId: String,
    val providerName: String,
    val bookId: String,
    val title: String,
    val author: String = "",
    val coverUrl: String? = null,
    val intro: String = "",
)

data class CommentRemoteChapter(val chapterId: String, val title: String, val order: Int)

data class CommentProviderDescriptor(val id: String, val name: String)

data class CommentSourceBinding(
    val localBookKey: String,
    val providerId: String,
    val providerName: String,
    val remoteBookId: String,
    val remoteBookTitle: String,
    val remoteAuthor: String = "",
    val chapterOffset: Int = 0,
    val disabled: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

data class ResolvedParagraphComments(
    val paragraphIndex: Int,
    val totalCount: Int,
    val summaries: List<ParagraphCommentSummary>,
    /** Inclusive UTF-16 ranges in the original local paragraph. */
    val highlightRanges: List<IntRange> = emptyList(),
    val heat: CommentHeat = CommentHeat.WARM,
    val spans: List<QuoteSpan> = emptyList(),
    val kind: AnchorKind = AnchorKind.ORDINAL,
)

data class ChapterCommentUiBundle(
    val summary: ChapterCommentSummary? = null,
    val paragraphs: Map<Int, ResolvedParagraphComments> = emptyMap(),
    val binding: CommentSourceBinding? = null,
    val isNativeSource: Boolean = false,
    val notice: String? = summary?.notice,
    val requiresLogin: Boolean = false,
    val unanchoredSummaries: List<ParagraphCommentSummary> = emptyList(),
    val sessionStale: Boolean = summary?.sessionStale == true,
) {
    val chapterCommentCount: Int get() = summary?.chapterCommentCount ?: 0
    val bookReviewCount: Int get() = summary?.bookReviewCount ?: 0
}
