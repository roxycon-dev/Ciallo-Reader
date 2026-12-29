package com.example.data

import com.example.data.listening.ClauseTimeline
import com.example.data.listening.ListeningPauseReason
import com.example.data.listening.SleepTimerState
import com.example.data.listening.chapterLocale
import com.example.data.listening.countSpeakable
import java.util.Locale

data class SpokenParagraph(
    val text: String, val start: Int, val end: Int,
    internal val omitted: List<IntRange> = emptyList(),
) {
    internal fun documentOffset(speechOffset: Int, endExclusive: Boolean = false): Int {
        var result = start + speechOffset
        for (range in omitted) {
            if (result < range.first || endExclusive && result == range.first) break
            result += range.last - range.first + 1
        }
        return result.coerceIn(start, end)
    }

    internal fun speechOffset(documentOffset: Int): Int {
        val removed = omitted.sumOf { (documentOffset - it.first).coerceIn(0, it.last - it.first + 1) }
        return (documentOffset - start - removed).coerceIn(0, text.lastIndex.coerceAtLeast(0))
    }
}

/** Persisted book-level listening interruption point (chapter + paragraph + sentence range). */
data class ListeningCheckpoint(
    val bookKey: String,
    val chapterKey: String,
    val chapterTitle: String,
    val paragraphIndex: Int,
    val charStart: Int = 0,
    val charEnd: Int = 0,
    val excerpt: String = "",
    val updatedAt: Long = 0L,
)

/** Minimal, in-memory identity for an online session. Source and work IDs can
 * themselves contain colons, so never try to split a composed bookKey. */
data class ListeningOnlineBook(
    val sourceId: String,
    val id: String,
    val author: String,
    val cover: String?,
) {
    val key: String get() = "online:$sourceId:$id"
}

data class ListeningChapter(
    val bookKey: String,
    val chapterKey: String,
    val bookTitle: String,
    val title: String,
    val paragraphs: List<SpokenParagraph>,
    val onlineBook: ListeningOnlineBook? = null,
    val cover: String? = null,
    val author: String? = null,
) {
    val locale: Locale by lazy { chapterLocale(paragraphs.asSequence().map { it.text }) }
}

data class ListeningState(
    val chapter: ListeningChapter? = null,
    val paragraph: Int = 0,
    val chunkStart: Int = 0,
    val chunkEnd: Int = 0,
    val highlightStart: Int = 0,
    val highlightEnd: Int = 0,
    val playing: Boolean = false,
    val preparing: Boolean = false,
    val engineReady: Boolean = false,
    val error: String? = null,
    val completion: Long = 0,
    val finished: Boolean = false,
    val timer: Int = 0,
    val buffering: String? = null,
    val pauseReason: ListeningPauseReason? = null,
    val sleep: SleepTimerState = SleepTimerState(),
    val chapterProgress: Float = 0f,
    val chapterRemainingMs: Long? = null,
    val chapterDurationMs: Long = 0,
    val chapterPositionMs: Long = 0,
    val segmentStarted: Long = 0,
    val notice: String? = null,
)

private val inlineImage = Regex("\\[IMG:[^\\]]*]")
private val paragraphLine = Regex("[^\\r\\n]+")

internal fun spokenParagraphs(content: String): List<SpokenParagraph> =
    paragraphLine.findAll(content).mapNotNull { line ->
        val raw = line.value
        val removed = inlineImage.findAll(raw).map { it.range }.toList()
        val cleaned = if (removed.isEmpty()) raw else inlineImage.replace(raw, "")
        val speech = cleaned.trim()
        if (countSpeakable(speech) == 0) return@mapNotNull null
        val rawStart = line.range.first
        val lead = cleaned.indexOfFirst { !it.isWhitespace() }
        val projection = SpokenParagraph(cleaned, rawStart, line.range.last + 1,
            removed.map { (rawStart + it.first)..(rawStart + it.last) })
        val start = projection.documentOffset(lead)
        val end = projection.documentOffset(lead + speech.length, endExclusive = true)
        SpokenParagraph(speech, start, end, projection.omitted.filter { it.first >= start && it.last < end })
    }.toList()

internal fun spokenParagraphSpan(
    paragraph: SpokenParagraph,
    chunkStart: Int,
    chunkEnd: Int,
): SpokenParagraph {
    val len = paragraph.text.length
    if (len <= 0) return paragraph
    val relStart = chunkStart.coerceIn(0, (len - 1).coerceAtLeast(0))
    val relEnd = if (chunkEnd > relStart) chunkEnd.coerceAtMost(len) else len
    return SpokenParagraph(
        text = paragraph.text.substring(relStart, relEnd),
        start = paragraph.documentOffset(relStart),
        end = paragraph.documentOffset(relEnd, endExclusive = true),
    )
}

private const val SENTENCE_TERMINATORS = "。！？!?；;\r\n"
private const val CLAUSE_TERMINATORS = "，,、：:"
private const val CLOSING_QUOTES = "”’」』】）》〉)]}\"'"
private const val SENTENCE_LENGTH = 72
private const val MIN_CLAUSE_LENGTH = 4

private fun Char.englishWordChar() = (code <= 0x024f && isLetterOrDigit()) || this in "'’-"

/** End of a punctuation run, or [index] when there's no boundary here. */
private fun punctuationEnd(text: String, index: Int, limit: Int, clauses: Boolean): Int {
    var end = index
    while (end < limit) {
        end += when {
            text[end] in SENTENCE_TERMINATORS -> 1
            end + 3 <= limit && text.startsWith("...", end) -> 3
            end + 2 <= limit && text.startsWith("……", end) -> 2
            clauses && end + 2 <= limit && text.startsWith("——", end) -> 2
            clauses && text[end] in CLAUSE_TERMINATORS -> 1
            text[end] == '.' && (text.getOrNull(end + 1)?.let { it.englishWordChar() && it !in CLOSING_QUOTES } != true) -> 1
            else -> break
        }
    }
    if (end == index) return index
    if (text[end - 1] == '\n' || text[end - 1] == '\r') return end
    while (end < limit && text[end] in CLOSING_QUOTES) end++
    return end
}

/** Find the end index (exclusive) of the next natural sentence/chunk starting at [start]. */
internal fun spokenSentenceEnd(text: String, start: Int, maxLimit: Int): Int {
    val length = text.length
    if (start >= length) return length
    val softEnd = start + minOf(length - start, maxLimit.coerceAtLeast(2), SENTENCE_LENGTH)
    var clause = start
    var whitespace = start
    var hasText = false
    var i = start
    while (i < softEnd) {
        val sentence = punctuationEnd(text, i, length, clauses = false)
        if (sentence > i) return sentence
        val boundary = punctuationEnd(text, i, length, clauses = true)
        if (boundary > i) {
            clause = boundary
            i = boundary
        } else {
            if (text[i].isWhitespace()) {
                if (hasText) whitespace = i + 1
            } else hasText = true
            i++
        }
    }
    if (softEnd == length) return length
    val trailing = punctuationEnd(text, softEnd, length, clauses = true)
    if (trailing > softEnd) return trailing
    if (clause > start) return clause
    if (whitespace > start) return whitespace

    var end = softEnd
    fun insideWord(at: Int) = at < length && text[at - 1].englishWordChar() && text[at].englishWordChar()
    while (end > start + 1 && insideWord(end)) end--
    if (insideWord(end)) {
        // A single word can exceed the target length. Keep it intact.
        end = softEnd
        val hardEnd = start + minOf(length - start, maxLimit.coerceAtLeast(2))
        while (end < hardEnd && insideWord(end)) end++
        if (end < hardEnd) end = punctuationEnd(text, end, hardEnd, clauses = true)
    }
    if (end < length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
    return end
}

internal data class SpokenClause(val start: Int, val end: Int, val weight: Int)

internal fun spokenClauses(text: String, start: Int, end: Int): List<SpokenClause> {
    if (start >= end) return emptyList()
    val clauses = mutableListOf<SpokenClause>()
    var clauseStart = start
    var index = start
    var speakable = 0
    var weight = 0
    while (index < end) {
        val boundary = punctuationEnd(text, index, end, clauses = true)
        if (boundary > index) {
            weight += when (text[index]) {
                in SENTENCE_TERMINATORS, '.', '…' -> 4
                else -> 2
            }
            index = boundary
            if (speakable >= MIN_CLAUSE_LENGTH) {
                clauses += SpokenClause(clauseStart, index, weight + speakable)
                clauseStart = index
                speakable = 0
                weight = 0
            }
        } else {
            val codePoint = text.codePointAt(index)
            if (Character.isLetterOrDigit(codePoint)) speakable++
            index += Character.charCount(codePoint)
        }
    }
    if (clauseStart < end) {
        val tail = SpokenClause(clauseStart, end, (weight + speakable).coerceAtLeast(1))
        if (speakable < MIN_CLAUSE_LENGTH && clauses.isNotEmpty()) {
            val last = clauses.last()
            clauses[clauses.lastIndex] = last.copy(end = tail.end, weight = last.weight + tail.weight)
        } else clauses += tail
    }
    return clauses
}

@Deprecated("Use ClauseTimeline")
internal fun List<SpokenClause>.clauseAt(position: Int, duration: Int): SpokenClause? {
    if (duration <= 0) return firstOrNull()
    val span = ClauseTimeline.fromLegacyWeights(this, duration).at(position, leadMs = 0) ?: return null
    return firstOrNull { it.start == span.start }
}

internal fun ListeningState.withSentence(paragraph: Int, start: Int, end: Int, clauses: List<SpokenClause>) =
    copy(paragraph = paragraph, chunkStart = start, chunkEnd = end,
        highlightStart = clauses.firstOrNull()?.start ?: start,
        highlightEnd = clauses.firstOrNull()?.end ?: end)

internal fun ListeningState.stopped() = copy(
    chapter = null, paragraph = 0, chunkStart = 0, chunkEnd = 0, highlightStart = 0, highlightEnd = 0,
    playing = false, preparing = false, finished = false, error = null, buffering = null, timer = 0,
    sleep = SleepTimerState(), chapterProgress = 0f, chapterRemainingMs = null,
    chapterDurationMs = 0, chapterPositionMs = 0, notice = null, segmentStarted = 0, pauseReason = null,
)

internal data class SentencePosition(val paragraph: Int, val offset: Int)

internal val ListeningState.canMovePreviousSentence: Boolean
    get() = chapter != null && (paragraph > 0 || chunkStart > 0)

internal val ListeningState.canMoveNextSentence: Boolean
    get() = chapter != null && !finished

internal fun ListeningState.adjacentSentence(delta: Int, limit: Int): SentencePosition? {
    val paragraphs = chapter?.paragraphs ?: return null
    val current = paragraphs.getOrNull(paragraph) ?: return null
    return when {
        delta > 0 && chunkEnd in 1 until current.text.length -> SentencePosition(paragraph, chunkEnd)
        delta > 0 && paragraph < paragraphs.lastIndex -> SentencePosition(paragraph + 1, 0)
        delta < 0 && chunkStart > 0 -> SentencePosition(paragraph, spokenSentenceRange(current.text, chunkStart - 1, limit).first)
        delta < 0 && paragraph > 0 -> {
            val previous = paragraphs[paragraph - 1].text
            SentencePosition(paragraph - 1, spokenSentenceRange(previous, previous.lastIndex, limit).first)
        }
        else -> null
    }
}

/** Return the sentence range containing [offset] within [text]. */
internal fun spokenSentenceRange(text: String, offset: Int, maxLimit: Int = 480): IntRange {
    val len = text.length
    if (len == 0) return 0..0
    val target = offset.coerceIn(0, len - 1)
    var start = 0
    while (start < len) {
        val end = spokenSentenceEnd(text, start, maxLimit).coerceAtLeast(start + 1).coerceAtMost(len)
        if (target < end) return start until end
        start = end
    }
    return 0 until len
}

internal fun List<SpokenParagraph>.paragraphAt(offset: Int): Int {
    val index = binarySearchBy(offset) { it.start }
    return if (index >= 0) index else (-index - 2).coerceAtLeast(0)
}

internal fun formatNovelReadingText(
    text: String, indent: Boolean, spans: List<BookTextSpan> = emptyList(), showRuby: Boolean = true,
): String = NovelTextProjection(text, indent, spans, showRuby).formatted
