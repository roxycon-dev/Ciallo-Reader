package com.example.data

data class SpokenParagraph(val text: String, val start: Int, val end: Int)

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
)

data class ListeningState(
    val chapter: ListeningChapter? = null,
    val paragraph: Int = 0,
    val chunkStart: Int = 0,
    val chunkEnd: Int = 0,
    val playing: Boolean = false,
    val preparing: Boolean = false,
    val engineReady: Boolean = false,
    val error: String? = null,
    val completion: Long = 0,
    val finished: Boolean = false,
    val timer: Int = 0,
    val buffering: String? = null
)

private val inlineImage = Regex("\\[IMG:[^\\]]*]")
private val paragraphLine = Regex("[^\\r\\n]+")

internal fun spokenParagraphs(content: String): List<SpokenParagraph> =
    paragraphLine.findAll(content).mapNotNull { line ->
        val raw = line.value
        val cleaned = inlineImage.replace(raw, "")
        val speech = cleaned.trim()
        if (speech.isEmpty()) return@mapNotNull null
        val rawStart = line.range.first
        val rawEnd = line.range.last + 1
        if (cleaned.length == raw.length) {
            val lead = raw.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
            val trail = raw.indexOfLast { !it.isWhitespace() }.let { if (it < 0) 0 else raw.lastIndex - it }
            SpokenParagraph(speech, rawStart + lead, rawEnd - trail)
        } else {
            SpokenParagraph(speech, rawStart, rawEnd)
        }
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
    val absLen = (paragraph.end - paragraph.start).coerceAtLeast(0)
    if (absLen == len) {
        return SpokenParagraph(
            text = paragraph.text.substring(relStart, relEnd),
            start = paragraph.start + relStart,
            end = paragraph.start + relEnd,
        )
    }
    val mappedStart = (paragraph.start + relStart).coerceAtMost(paragraph.end)
    val mappedEnd = (paragraph.start + relEnd).coerceIn(mappedStart, paragraph.end)
    return SpokenParagraph(
        text = paragraph.text.substring(relStart, relEnd),
        start = mappedStart,
        end = mappedEnd,
    )
}

private const val SENTENCE_TERMINATORS = "。！？!?；;\n"
private const val CLOSING_QUOTES = "”’」』】）)\"'"
private const val MIN_SENTENCE_CHUNK = 6

/** Find the end index (exclusive) of the next natural sentence/chunk starting at [start]. */
internal fun spokenSentenceEnd(text: String, start: Int, maxLimit: Int): Int {
    val len = text.length
    if (start >= len) return len
    val hardEnd = (start + maxLimit.coerceAtLeast(2)).coerceAtMost(len)
    var candidate = -1
    var i = start
    while (i < hardEnd) {
        val c = text[i]
        if (c in SENTENCE_TERMINATORS) {
            var end = i + 1
            while (end < len && text[end] in CLOSING_QUOTES) end++
            // Avoid synthesizing isolated 1-5 char fragments like "嗯。" by themselves.
            if (end - start >= MIN_SENTENCE_CHUNK && end <= hardEnd) {
                candidate = end
                break
            } else if (end >= len) {
                return len
            }
            i = end
            continue
        }
        i++
    }
    if (candidate > start) return candidate
    if (hardEnd == len) return len
    val lowerBound = start + (hardEnd - start) / 2
    for (j in hardEnd - 1 downTo lowerBound) {
        if (text[j] in "，,、. ") return j + 1
    }
    return if (text[hardEnd - 1].isHighSurrogate() && text[hardEnd].isLowSurrogate()) hardEnd - 1 else hardEnd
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
