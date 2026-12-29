package com.example.comments

import com.example.ui.reader.convertReaderChinese
import java.text.BreakIterator
import java.text.Normalizer
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.max

data class AnchoringResult(
    val anchored: Map<Int, ResolvedParagraphComments>,
    val unanchored: List<ParagraphCommentSummary>,
)

object CommentMatcher {
    private val edition = Regex("(?:精校版|校对版|修订版|完整版|全本|全集|完本|典藏版|电子书|txt|套装)$")
    private val statusSuffix = Regex("(?:[\\s\\-·•/]+)?(?:连载中|連載中|已完结|已完結|完结|完結|更新中|全彩|无修|無修)+$")
    private val openingBrackets = mapOf(')' to '(', ']' to '[', '】' to '【', '）' to '（', '］' to '［')
    private val numberPattern = "[0-9零〇一二两三四五六七八九十百千万]+"
    private val explicitChapterPrefix = "第\\s*($numberPattern)\\s*[章节回话篇]|chapter\\s*([0-9]+)\\b"
    private val outerChapterIndex = Regex("^[0-9]+[.、]\\s*(?=$explicitChapterPrefix)")
    private val chapterPrefix = Regex("^(?:$explicitChapterPrefix|([0-9]+)(?:[.、:：)）]|\\s+|$))\\s*[.、:：\\-]*")
    private val prologue = Regex("^(?:序章|楔子|引子|前言|prologue)(?![a-z])\\s*[.、:：\\-]*")
    private val extra = Regex("^(?:番外(?:篇)?|extra)(?![a-z])\\s*[.、:：\\-]*")
    private val placeholderAuthors = setOf(
        "未知作者", "未知", "佚名", "无名", "不详", "暂无", "unknown", "anonymous", "none", "null", "na",
    )

    data class BookMatch(val book: CommentRemoteBook, val score: Double)

    private fun canonical(text: String): String =
        convertReaderChinese(Normalizer.normalize(text, Normalizer.Form.NFKC), 1).lowercase(Locale.ROOT).trim()

    private fun titleCharacters(text: String): String = text.filter { it.isLetterOrDigit() || it.isSurrogate() }

    private fun clean(text: String): String = titleCharacters(canonical(text))

    internal fun normalizeAuthor(author: String): String = clean(author).removeSuffix("著")
        .takeUnless { it in placeholderAuthors }.orEmpty()

    private fun stripTrailingBrackets(title: String): String {
        var result = title
        while (result.lastOrNull() in openingBrackets) {
            val expected = ArrayDeque<Char>()
            for (index in result.indices.reversed()) {
                val char = result[index]
                val opening = openingBrackets[char]
                if (opening != null) {
                    expected.addLast(opening)
                } else if (char in openingBrackets.values) {
                    if (char != expected.removeLast()) return result
                    if (expected.isEmpty()) {
                        val prefix = result.substring(0, index).trimEnd()
                        if (titleCharacters(prefix).isEmpty()) return result
                        result = prefix
                        break
                    }
                }
                if (index == 0) return result
            }
        }
        return result
    }

    fun normalizeBookTitle(title: String): String {
        var result = titleCharacters(cleanSearchTitle(canonical(title)))
        while (true) {
            val stripped = statusSuffix.replace(edition.replace(result, ""), "")
            if (stripped.isEmpty() || stripped == result) return result
            result = stripped
        }
    }

    fun cleanSearchTitle(title: String): String {
        val original = title.trim()
        var result = original
        while (true) {
            val stripped = statusSuffix.replace(stripTrailingBrackets(result), "").trimEnd()
            if (stripped.isEmpty()) return original
            if (stripped == result) return result
            result = stripped
        }
    }

    internal fun bestTitleCandidate(query: String, candidates: List<String>): String? {
        val title = normalizeBookTitle(query)
        return candidates.firstOrNull { normalizeBookTitle(it) == title }
            ?: candidates.maxByOrNull { similarity(title, normalizeBookTitle(it)) }
    }

    fun rankBooks(title: String, author: String, books: List<CommentRemoteBook>): List<BookMatch> {
        val normalizedTitle = normalizeBookTitle(title)
        val normalizedAuthor = normalizeAuthor(author)
        return books.map { book ->
            val titleScore = similarity(normalizedTitle, normalizeBookTitle(book.title))
            val remoteAuthor = normalizeAuthor(book.author)
            val score = when {
                normalizedAuthor.isEmpty() -> titleScore
                remoteAuthor.isEmpty() -> titleScore * 0.89
                else -> titleScore * (0.78 + 0.22 * similarity(normalizedAuthor, remoteAuthor))
            }
            BookMatch(book, score)
        }.sortedByDescending { it.score }
    }

    fun chooseBook(title: String, author: String, books: List<CommentRemoteBook>): CommentRemoteBook? =
        chooseBook(title, author, books, ::providerPriority)

    internal fun chooseBook(
        title: String, author: String, books: List<CommentRemoteBook>, priority: (String) -> Int,
    ): CommentRemoteBook? {
        val distinct = books.distinctBy { it.providerId to it.bookId }
        val ranked = rankBooks(title, author, distinct)
        val best = ranked.firstOrNull() ?: return null
        if (best.score < 0.93) return null
        val authorless = normalizeAuthor(author).isEmpty()
        if (authorless) {
            val normalizedTitle = normalizeBookTitle(title)
            if (normalizedTitle.isEmpty()) return null
            val exact = ranked.filter { normalizeBookTitle(it.book.title) == normalizedTitle }
            val preferred = exact.minByOrNull { priority(it.book.providerId) }
            if (preferred != null) {
                val sameProvider = exact.filter { it.book.providerId == preferred.book.providerId }
                val authors = sameProvider.map { normalizeAuthor(it.book.author) }.distinct()
                if (authors.size > 1) return null
                if (authors.single().isEmpty()) return preferred.book
                return sameProvider.minBy { it.book.title.trim().length }.book
            }
        }
        val closeMatches = ranked.takeWhile { it.score >= best.score - 0.06 }
        if (closeMatches.size == 1) return best.book
        val matchedTitle = normalizeBookTitle(best.book.title)
        val matchedAuthor = normalizeAuthor(best.book.author)
        if (authorless || closeMatches.any {
                normalizeBookTitle(it.book.title) != matchedTitle || normalizeAuthor(it.book.author) != matchedAuthor
            }) return null
        return closeMatches.minWithOrNull(
            compareByDescending<BookMatch> { it.score }
                .thenBy { priority(it.book.providerId) }
                .thenBy { it.book.title.trim().length }
        )?.book
    }

    internal fun providerPriority(providerId: String): Int = when (providerId) {
        "weread" -> 0
        "qidian" -> 1
        "jjwxc" -> 2
        "zongheng" -> 3
        "ihuaben" -> 4
        "douban" -> 5
        "wenku8" -> 6
        "17k" -> 7
        "bangumi" -> 8
        "tencentcomic" -> 9
        "anilist" -> 10
        "kitsu" -> 11
        else -> 12
    }

    private data class ChapterTitle(val kind: String, val number: Int?, val name: String) {
        val key: List<Any?> get() = listOf(kind, number, name)
    }

    fun chapterNumber(title: String): Int? = chapterTitle(title).number

    private fun chapterTitle(title: String): ChapterTitle {
        val text = outerChapterIndex.replaceFirst(canonical(title), "")
        prologue.find(text)?.let { return ChapterTitle("prologue", 0, clean(text.substring(it.value.length))) }
        extra.find(text)?.let { return ChapterTitle("extra", null, clean(text.substring(it.value.length))) }
        val match = chapterPrefix.find(text) ?: return ChapterTitle("plain", null, clean(text))
        val digits = match.groupValues.drop(1).first { it.isNotEmpty() }
        return ChapterTitle("chapter", parseNumber(digits), clean(text.substring(match.value.length)))
    }

    private fun parseNumber(value: String): Int? {
        value.toIntOrNull()?.let { return it }
        val digits = "零一二三四五六七八九"
        val text = value.replace('〇', '零').replace('两', '二')
        if (text.all { it in digits }) return text.map { digits.indexOf(it) }.joinToString("").toIntOrNull()
        var total = 0L
        var section = 0L
        var digit = 0
        for (ch in text) {
            when (ch) {
                in digits -> digit = digits.indexOf(ch)
                '十', '百', '千' -> {
                    val unit = if (ch == '十') 10 else if (ch == '百') 100 else 1000
                    section += (if (digit == 0) 1 else digit) * unit
                    digit = 0
                }
                '万' -> {
                    total += (section + digit) * 10_000
                    section = 0
                    digit = 0
                }
                else -> return null
            }
        }
        return (total + section + digit).takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt()
    }

    /** Index is zero-based within the ordered catalogue; an offset adjusts the positional fallback. */
    fun alignChapter(
        chapterIndex: Int, title: String, chapters: List<CommentRemoteChapter>, chapterOffset: Int = 0,
        allowPositionFallback: Boolean = true,
    ): CommentRemoteChapter? {
        val target = chapterTitle(title)
        val ordered = chapters.sortedBy { it.order }
        fun shifted(index: Int): CommentRemoteChapter? {
            val expected = index.toLong() + chapterOffset
            return expected.takeIf { it in 0L until ordered.size }?.let { ordered[it.toInt()] }
        }
        if (title.isNotBlank()) {
            val candidates = ordered.mapIndexed { index, chapter -> Triple(index, chapter, chapterTitle(chapter.title)) }
            val exact = candidates.filter { it.third.key == target.key }
                .minByOrNull { kotlin.math.abs(it.first.toLong() - chapterIndex) }
            if (exact != null) return shifted(exact.first)
            // Public catalogues can omit the chapter prefix used in the reader's title.
            val sameName = candidates.singleOrNull { (_, _, remote) ->
                target.name.isNotEmpty() && target.name == remote.name &&
                    (target.kind == "plain" && remote.kind == "chapter" ||
                        target.kind == "chapter" && remote.kind == "plain")
            }
            if (sameName != null) return shifted(sameName.first)
            if (target.number != null) {
                val near = candidates.filter { it.third.kind == target.kind && it.third.number == target.number }
                    .map { it to similarity(target.name, it.third.name) }
                val best = near.maxWithOrNull(compareBy({ it.second }, { -kotlin.math.abs(it.first.first.toLong() - chapterIndex) }))
                if (best != null && (near.size == 1 || best.second >= 0.55)) return shifted(best.first.first)
            }
        }
        return if (allowPositionFallback) shifted(chapterIndex) else null
    }

    private data class IndexedText(val text: String, val starts: IntArray, val ends: IntArray) {
        fun originalRange(start: Int, end: Int): IntRange = starts[start]..ends[end - 1]
    }

    private fun indexText(original: String): IndexedText {
        val inputOffsets = IntArray(original.length)
        val input = buildString {
            original.forEachIndexed { offset, char ->
                if (!char.isWhitespace() && !Character.isSpaceChar(char) && char !in "\u200B\u200C\u200D\uFEFF") {
                    inputOffsets[length] = offset
                    append(char)
                }
            }
        }
        val boundaries = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(input) }
        val starts = IntArrayBuilder()
        val ends = IntArrayBuilder()
        val normalized = buildString {
            var start = boundaries.first()
            var end = boundaries.next()
            while (end != BreakIterator.DONE) {
                val cluster = Normalizer.normalize(input.substring(start, end), Normalizer.Form.NFKC)
                    .lowercase(Locale.ROOT)
                // Punctuation is optional across editions. This also folds all forms of ellipsis.
                cluster.codePoints().forEach { cp ->
                    if (Character.getType(cp) !in punctuation && !Character.isWhitespace(cp) && !Character.isSpaceChar(cp)) {
                        appendCodePoint(cp)
                        repeat(Character.charCount(cp)) {
                            starts.add(inputOffsets[start])
                            ends.add(inputOffsets[end - 1])
                        }
                    }
                }
                start = end
                end = boundaries.next()
            }
        }
        // Reader Chinese conversion preserves UTF-16 width and can use adjacent characters.
        return IndexedText(convertReaderChinese(normalized, 1), starts.toArray(), ends.toArray())
    }

    internal fun normalizeAnchorText(text: String): String = indexText(text).text

    private class IntArrayBuilder {
        private var values = IntArray(32)
        private var count = 0
        fun add(value: Int) {
            if (count == values.size) values = values.copyOf(count * 2)
            values[count++] = value
        }
        fun toArray(): IntArray = values.copyOf(count)
    }

    private val punctuation = setOf(
        Character.CONNECTOR_PUNCTUATION.toInt(), Character.DASH_PUNCTUATION.toInt(),
        Character.START_PUNCTUATION.toInt(), Character.END_PUNCTUATION.toInt(),
        Character.INITIAL_QUOTE_PUNCTUATION.toInt(), Character.FINAL_QUOTE_PUNCTUATION.toInt(),
        Character.OTHER_PUNCTUATION.toInt(),
    )

    private data class Hit(val paragraph: Int, val start: Int, val end: Int, val score: Double = 1.0)

    private class ParagraphMatches {
        val summaries = mutableListOf<ParagraphCommentSummary>()
        val spans = mutableListOf<QuoteSpan>()
        var kind = AnchorKind.ORDINAL
    }

    fun anchorParagraphs(
        paragraphs: List<String>, summary: ChapterCommentSummary, isNativeSource: Boolean,
        chapterTitle: String = "",
        checkActive: () -> Unit = {},
    ): Map<Int, ResolvedParagraphComments> =
        anchorParagraphsDetailed(paragraphs, summary, isNativeSource, chapterTitle, checkActive).anchored

    fun anchorParagraphsDetailed(
        paragraphs: List<String>, summary: ChapterCommentSummary, isNativeSource: Boolean,
        chapterTitle: String = "",
        checkActive: () -> Unit = {},
    ): AnchoringResult {
        val title = chapterTitle.takeIf { it.isNotBlank() }?.let(::chapterTitle)
        val nonblank = paragraphs.indices.filter { paragraphs[it].isNotBlank() }
        val first = nonblank.firstOrNull()?.let { chapterTitle(paragraphs[it]) }
        val repeated = title != null && first != null && (first.key == title.key ||
            first.name.isEmpty() && first.number != null && first.kind == title.kind && first.number == title.number)
        val body = if (repeated) nonblank.drop(1) else nonblank
        val positions = body.withIndex().associate { (position, index) -> index to position }
        val nextParagraph = body.zipWithNext().toMap()
        val indexed = HashMap<Int, IndexedText>()
        fun indexedAt(index: Int): IndexedText {
            checkActive()
            return indexed.getOrPut(index) { indexText(paragraphs[index]) }
        }
        val grams = HashMap<Int, Set<String>>()
        val byHash by lazy {
            val digest = MessageDigest.getInstance("MD5")
            nonblank.groupBy { index ->
                checkActive()
                digest.digest(paragraphs[index].trim().toByteArray(Charsets.UTF_8))
                    .take(4).joinToString("") { "%02x".format(it) }
            }
        }
        val sourceMax = summary.paragraphSummaries.mapNotNull { it.paragraphIndex }.maxOrNull()
        // The highest source index estimates paragraph count. For fewer than 20 local paragraphs
        // allow one paragraph of difference; at 20 or more the limit is strictly five percent.
        val ordinalAllowed = isNativeSource || sourceMax != null && sourceMax >= 0 && body.isNotEmpty() &&
            kotlin.math.abs(body.size - (sourceMax.toLong() + 1)).let { difference ->
                if (body.size < 20) difference <= 1 else difference * 20 <= body.size
            }
        val grouped = linkedMapOf<Int, ParagraphMatches>()
        val unanchored = mutableListOf<ParagraphCommentSummary>()
        for ((entryIndex, entry) in summary.paragraphSummaries.withIndex()) {
            checkActive()
            val hint = entry.paragraphIndex?.takeIf { it >= 0 }?.let { remote ->
                if (isNativeSource && summary.providerId != "qidian") {
                    positions[remote] ?: body.count { it < remote }
                } else remote
            }
            fun distance(index: Int): Long = hint?.let { kotlin.math.abs((positions[index] ?: index).toLong() - it) } ?: 0L
            val candidates = if (hint == null) body else body.sortedWith(compareBy<Int> { distance(it) }.thenBy { it })
            val nearby = if (hint == null) candidates else candidates.takeWhile { distance(it) <= 8 }
            val quotes = (entry.quotes + listOfNotNull(entry.quoteText?.let { QuoteHeat(it, entry.count) }))
                .map { normalizeAnchorText(it.text) to it }.distinctBy { it.first }
            val matched = linkedMapOf<Int, MutableList<QuoteSpan>>()
            for ((quoteIndex, pair) in quotes.withIndex()) {
                val (normalized, quote) = pair
                if (normalized.isEmpty() || entry.exactQuoteOnly && normalized.length < 8) continue
                val hits = findQuote(normalized, candidates, nextParagraph, entry.exactQuoteOnly, ::indexedAt, checkActive)
                val key = "${entry.anchorId ?: entryIndex}:$quoteIndex"
                for (hit in hits) {
                    matched.getOrPut(hit.paragraph, ::mutableListOf).add(
                        QuoteSpan(indexedAt(hit.paragraph).originalRange(hit.start, hit.end),
                            CommentHeat.WARM, key, quote.count, quote.text, quote.avatars)
                    )
                }
            }
            if (matched.isNotEmpty()) {
                for ((index, spans) in matched) {
                    val group = grouped.getOrPut(index, ::ParagraphMatches)
                    group.summaries.add(entry)
                    group.spans.addAll(spans)
                    group.kind = AnchorKind.QUOTE
                }
                continue
            }
            val anchor = entry.anchorText?.let(::normalizeAnchorText).orEmpty()
            val direct = entry.paragraphIndex?.let { remote ->
                if (isNativeSource && summary.providerId != "qidian") remote.takeIf { it in paragraphs.indices }
                else body.getOrNull(remote)
            }
            val textMatch = if (anchor.isEmpty()) null else candidates.mapNotNull { index ->
                val local = indexedAt(index).text
                if (anchor in local || local.length >= 8 && local in anchor) {
                    index to minOf(local.length, anchor.length).toDouble() / maxOf(local.length, anchor.length)
                } else null
            }.maxByOrNull { it.second }?.first ?: run {
                val remoteGrams = fourGrams(anchor)
                nearby.mapNotNull { index ->
                    val localGrams = grams.getOrPut(index) { fourGrams(indexedAt(index).text) }
                    val shared = remoteGrams.count { it in localGrams }
                    val union = remoteGrams.size + localGrams.size - shared
                    if (union == 0 || shared * 5 < union * 3) null else index to shared.toDouble() / union
                }.maxByOrNull { it.second }?.first
            }
            val hashMatches = entry.paragraphHash?.lowercase(Locale.ROOT)?.let { byHash[it] }.orEmpty()
            val verifiedText = textMatch ?: hashMatches.singleOrNull() ?: direct?.takeIf { it in hashMatches }
            val index = verifiedText ?: direct?.takeIf { ordinalAllowed && hashMatches.isEmpty() }
            if (index == null) {
                unanchored.add(entry)
                continue
            }
            val group = grouped.getOrPut(index, ::ParagraphMatches)
            group.summaries.add(entry)
            if (verifiedText != null && group.kind != AnchorKind.QUOTE) group.kind = AnchorKind.PARAGRAPH_TEXT
        }
        val paragraphsByIndex = grouped.mapValues { (index, group) ->
            val total = group.summaries.sumOf { it.count.coerceAtLeast(0).toLong() }
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            val spans = group.spans.sortedWith(compareBy({ it.range.first }, { it.range.last }, { it.key }))
            ResolvedParagraphComments(index, total, group.summaries, spans.map { it.range }.distinct(),
                spans = spans, kind = group.kind)
        }.toSortedMap()
        val paragraphHeat = rankHeat(paragraphsByIndex.mapValues { it.value.totalCount })
        val spanCounts = buildMap {
            for ((index, paragraph) in paragraphsByIndex) {
                for ((position, span) in paragraph.spans.withIndex()) put(index to position, span.count)
            }
        }
        val spanHeat = rankHeat(spanCounts)
        return AnchoringResult(paragraphsByIndex.mapValues { (index, paragraph) ->
            paragraph.copy(heat = paragraphHeat.getValue(index), spans = paragraph.spans.mapIndexed { position, span ->
                span.copy(heat = spanHeat.getValue(index to position))
            })
        }, unanchored)
    }

    private fun fourGrams(text: String): Set<String> = text.windowed(4).toSet()

    // Stable sorting preserves the caller's paragraph/range order for tied counts.
    private fun <K> rankHeat(counts: Map<K, Int>): Map<K, CommentHeat> {
        val hotLimit = maxOf(1, (counts.size + 4) / 5)
        return counts.entries.sortedByDescending { it.value }.mapIndexed { rank, (key, count) ->
            key to when {
                rank < 3 && count >= 20 -> CommentHeat.BLAZING
                rank < hotLimit && count >= 5 -> CommentHeat.HOT
                else -> CommentHeat.WARM
            }
        }.toMap()
    }

    private fun findQuote(
        quote: String, candidates: List<Int>, nextParagraph: Map<Int, Int>, exactOnly: Boolean,
        paragraph: (Int) -> IndexedText, checkActive: () -> Unit,
    ): List<Hit> {
        for (index in candidates) {
            val text = paragraph(index).text
            val start = text.indexOf(quote)
            if (start >= 0) return listOf(Hit(index, start, start + quote.length))
            if (text.isEmpty() || quote.length < 2) continue
            val next = nextParagraph[index] ?: continue
            val following = paragraph(next).text
            val longestSuffix = minOf(text.length, quote.lastIndex)
            for (length in longestSuffix downTo 1) {
                if (quote.length - length <= following.length &&
                    quote.regionMatches(0, text, text.length - length, length) &&
                    quote.regionMatches(length, following, 0, quote.length - length)) {
                    return listOf(Hit(index, text.length - length, text.length), Hit(next, 0, quote.length - length))
                }
            }
        }
        if (exactOnly || quote.length < 8) return emptyList()
        val needle = quote.take(256)
        return listOfNotNull(candidates.mapNotNull { fuzzyFind(needle, paragraph(it).text, it, checkActive) }
            .maxByOrNull { it.score })
    }

    /** Edit distance against any substring, retaining the original start for each window. */
    private fun fuzzyFind(quote: String, text: String, index: Int, checkActive: () -> Unit): Hit? {
        val costs = IntArray(quote.length + 1) { it }
        val starts = IntArray(costs.size)
        var best: Hit? = null
        text.forEachIndexed { column, char ->
            if (column % 64 == 0) checkActive()
            var diagonal = costs[0]
            var diagonalStart = starts[0]
            starts[0] = column + 1
            for (row in 1..quote.length) {
                val old = costs[row]
                val oldStart = starts[row]
                val substitution = diagonal + if (quote[row - 1] == char) 0 else 1
                val insertion = old + 1
                val deletion = costs[row - 1] + 1
                costs[row] = minOf(substitution, insertion, deletion)
                starts[row] = when (costs[row]) {
                    substitution -> diagonalStart
                    insertion -> oldStart
                    else -> starts[row - 1]
                }
                diagonal = old
                diagonalStart = oldStart
            }
            val start = starts.last()
            val end = column + 1
            val score = 1.0 - costs.last().toDouble() / max(quote.length, end - start)
            if (end - start >= 6 && score >= 0.72 && (best == null || score > best!!.score)) {
                best = Hit(index, start, end, score)
            }
        }
        return best?.let {
            // A fuzzy window can end inside a supplementary character.
            val start = if (text[it.start].isLowSurrogate() && it.start > 0) it.start - 1 else it.start
            val end = if (text[it.end - 1].isHighSurrogate() && it.end < text.length) it.end + 1 else it.end
            it.copy(start = start, end = end)
        }
    }

    private fun similarity(left: String, right: String): Double {
        if (left.isEmpty() || right.isEmpty()) return 0.0
        val a = left.take(256)
        val b = right.take(256)
        val row = IntArray(b.length + 1) { it }
        a.forEachIndexed { index, char ->
            var diagonal = row[0]
            row[0] = index + 1
            b.forEachIndexed { offset, other ->
                val column = offset + 1
                val old = row[column]
                row[column] = minOf(old + 1, row[column - 1] + 1, diagonal + if (char == other) 0 else 1)
                diagonal = old
            }
        }
        return 1.0 - row.last().toDouble() / max(a.length, b.length)
    }
}
