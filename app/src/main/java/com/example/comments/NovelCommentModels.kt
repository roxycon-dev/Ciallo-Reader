package com.example.comments

import androidx.compose.runtime.Immutable

@Immutable
data class QuoteHeat(val text: String, val count: Int, val avatars: List<String> = emptyList())

enum class CommentBindingMode { AGGREGATE, SINGLE }
enum class SourceScope { CHAPTER, BOOK_REVIEW }
enum class ProviderStatus { OK, LOADING, EMPTY, FAILED, LOGIN, TIMEOUT, CHAPTER_MISMATCH, UNAVAILABLE }
enum class AnchorConfidence { EXACT_HASH, QUOTE, PREFIX, FUZZY, ORDINAL }

enum class PillKind { COMMENT, HIGHLIGHT }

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
    val providerIds: Set<String> = emptySet(),
    val pillKind: PillKind = PillKind.COMMENT,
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
    val pillKind: PillKind = PillKind.COMMENT,
    val quoteRange: String? = null,
    val chapterUid: Int? = null,
    val providerId: String = "",
    val remoteBookId: String = "",
    val remoteChapterId: String = "",
    val anchorConfidence: AnchorConfidence = AnchorConfidence.QUOTE,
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
    val quoteRange: String? = null,
    val chapterUid: Int? = null,
    val remoteBookId: String = "",
    val remoteChapterId: String = "",
    val chapterTitle: String? = null,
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
    val chapterCountPartial: Boolean = false,
)

data class NovelCommentReplyPage(
    val items: List<NovelCommentReply>,
    val nextCursor: String? = null,
    val status: ProviderStatus? = null,
)

data class NovelCommentPage(
    val items: List<NovelCommentItem>,
    val hasMore: Boolean = false,
    val nextCursor: String? = null,
    val totalCount: Int? = null,
    val providerStatus: Map<String, ProviderStatus> = emptyMap(),
    val providerCounts: Map<String, Int> = emptyMap(),
    val aggregateCursor: String? = null,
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
    val manual: Boolean = false,
    val confidence: Float = 1f,
    val scope: SourceScope = SourceScope.CHAPTER,
    val boundAt: Long = updatedAtMs,
)

data class CommentBindingSet(
    val schemaVersion: Int = 2,
    val localBookKey: String,
    val mode: CommentBindingMode = CommentBindingMode.AGGREGATE,
    val activeProviderId: String? = null,
    val sources: List<CommentSourceBinding> = emptyList(),
    val excludedProviderIds: Set<String> = emptySet(),
    val discoveredAt: Long = 0L,
) {
    fun primaryBinding(): CommentSourceBinding? = effective(false).firstOrNull()
        ?: sources.firstOrNull { it.providerId == activeProviderId } ?: sources.firstOrNull()

    fun effective(aggregatePref: Boolean): List<CommentSourceBinding> {
        val live = sources.filter { !it.disabled && it.providerId.isNotBlank() && it.providerId !in excludedProviderIds }
            .sortedWith(compareBy({ aggregationPriority(it.providerId) }, { it.providerId }))
        return if (aggregatePref && mode == CommentBindingMode.AGGREGATE) live
        else listOfNotNull(live.firstOrNull { it.providerId == activeProviderId } ?: live.firstOrNull())
    }

    fun chapterScoped(): List<CommentSourceBinding> = effective(true).chapterScoped()
    fun reviewScoped(): List<CommentSourceBinding> = effective(true).reviewScoped()
}

internal val reviewOnlyCommentProviders = setOf("bangumi", "douban", "anilist", "kitsu")
internal val reviewCapableCommentProviders = reviewOnlyCommentProviders +
    setOf("weread", "qidian", "zongheng", "17k", "wenku8", "ihuaben", "fanqie", "js_fanqie")
internal val chapterCommentUnsupportedProviders = reviewOnlyCommentProviders +
    setOf("ihuaben", "17k", "wenku8", "tencentcomic")

internal fun commentSourceScope(providerId: String) =
    if (providerId in reviewOnlyCommentProviders) SourceScope.BOOK_REVIEW else SourceScope.CHAPTER

internal fun aggregationPriority(providerId: String, weReadLoggedIn: Boolean = false): Int = when (providerId) {
    "weread" -> if (weReadLoggedIn) -1 else 6
    "qidian" -> 0
    "zongheng" -> 1
    "jjwxc" -> 2
    "ihuaben" -> 3
    "17k" -> 4
    "wenku8" -> 5
    "tencentcomic" -> 7
    "bangumi" -> 8
    "douban" -> 9
    "anilist" -> 10
    "kitsu" -> 11
    else -> 12
}

internal fun List<CommentSourceBinding>.chapterScoped() = filter {
    it.scope == SourceScope.CHAPTER && it.providerId !in reviewOnlyCommentProviders
}.take(3)

internal fun List<CommentSourceBinding>.reviewScoped() = filter {
    it.scope == SourceScope.BOOK_REVIEW || it.providerId in reviewCapableCommentProviders
}.sortedBy {
    when (it.providerId) {
        in reviewOnlyCommentProviders -> aggregationPriority(it.providerId) - 20
        "weread" -> -1
        else -> aggregationPriority(it.providerId)
    }
}
    .take(3)

data class ProviderParagraphRef(
    val providerId: String,
    val providerName: String,
    val remoteBookId: String,
    val remoteChapterId: String,
    val paragraphIndex: Int?,
    val anchorId: String?,
    val quoteText: String?,
    val quoteRange: String?,
    val pillKind: PillKind,
    val count: Int,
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
    val pillKind: PillKind = PillKind.COMMENT,
    val localParagraphText: String? = null,
    val commentCount: Int = 0,
    val highlightCount: Int = 0,
    val refs: List<ProviderParagraphRef> = emptyList(),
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
    val revision: Int = 0,
    val providerStatus: Map<String, ProviderStatus> = emptyMap(),
    val bindingSet: CommentBindingSet? = null,
    val sourceSummaries: Map<String, ChapterCommentSummary> = emptyMap(),
    val isAggregated: Boolean = false,
    val isComic: Boolean = false,
) {
    val chapterCountPartial: Boolean get() = summary?.chapterCountPartial == true ||
        sourceSummaries.values.any { it.chapterCountPartial }
    val chapterCommentCount: Int get() = if (sourceSummaries.isEmpty()) summary?.chapterCommentCount ?: 0
        else sourceSummaries.values.sumOf { it.chapterCommentCount }
    val bookReviewCount: Int get() = if (sourceSummaries.isEmpty()) summary?.bookReviewCount ?: 0
        else sourceSummaries.values.sumOf { it.bookReviewCount.toLong() }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}
