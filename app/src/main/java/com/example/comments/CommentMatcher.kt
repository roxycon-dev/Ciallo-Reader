package com.example.comments

import com.example.ui.reader.convertReaderChinese
import java.text.Normalizer
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.max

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

    data class BookMatch(val book: CommentRemoteBook, val score: Double)

    private fun canonical(text: String): String =
        convertReaderChinese(Normalizer.normalize(text, Normalizer.Form.NFKC), 1).lowercase(Locale.ROOT).trim()

    private fun titleCharacters(text: String): String = text.filter { it.isLetterOrDigit() || it.isSurrogate() }

    private fun clean(text: String): String = titleCharacters(canonical(text))

    private fun normalizeAuthor(author: String): String = clean(author).removeSuffix("著")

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

    fun chooseBook(title: String, author: String, books: List<CommentRemoteBook>): CommentRemoteBook? {
        val distinct = books.distinctBy { it.providerId to it.bookId }
        val ranked = rankBooks(title, author, distinct)
        val best = ranked.firstOrNull() ?: return null
        if (best.score < 0.93) return null
        val closeMatches = ranked.takeWhile { it.score >= best.score - 0.06 }
        if (closeMatches.size == 1) return best.book
        val matchedTitle = normalizeBookTitle(best.book.title)
        val matchedAuthor = normalizeAuthor(best.book.author)
        if (normalizeAuthor(author).isBlank() || closeMatches.any {
                normalizeBookTitle(it.book.title) != matchedTitle || normalizeAuthor(it.book.author) != matchedAuthor
            }) return null
        return closeMatches.minWithOrNull(
            compareByDescending<BookMatch> { it.score }
                .thenBy { providerPriority(it.book.providerId) }
                .thenBy { it.book.title.trim().length }
        )?.book
    }

    private fun providerPriority(providerId: String): Int = when (providerId) {
        "weread" -> 0
        "qidian" -> 1
        "jjwxc" -> 2
        "zongheng" -> 3
        "douban" -> 4
        "wenku8" -> 5
        "ihuaben" -> 6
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
        val converted = convertReaderChinese(original, 1)
        val starts = IntArrayBuilder()
        val ends = IntArrayBuilder()
        val text = buildString {
            var index = 0
            while (index < converted.length) {
                val codePoint = converted.codePointAt(index)
                var end = index + Character.charCount(codePoint)
                while (end < converted.length && Character.getType(converted.codePointAt(end)) in combiningMarks) {
                    end += Character.charCount(converted.codePointAt(end))
                }
                val normalized = canonical(converted.substring(index, end))
                normalized.codePoints().forEach { cp ->
                    if (Character.isLetterOrDigit(cp) || Character.getType(cp) in combiningMarks) {
                        appendCodePoint(cp)
                        repeat(Character.charCount(cp)) {
                            starts.add(index)
                            ends.add(end - 1)
                        }
                    }
                }
                index = end
            }
        }
        return IndexedText(text, starts.toArray(), ends.toArray())
    }

    private class IntArrayBuilder {
        private var values = IntArray(32)
        private var count = 0
        fun add(value: Int) {
            if (count == values.size) values = values.copyOf(count * 2)
            values[count++] = value
        }
        fun toArray(): IntArray = values.copyOf(count)
    }

    private val combiningMarks = setOf(
        Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(),
        Character.ENCLOSING_MARK.toInt(),
    )

    private data class Hit(val paragraph: Int, val start: Int, val end: Int, val score: Double = 1.0)

    fun anchorParagraphs(
        paragraphs: List<String>, summary: ChapterCommentSummary, isNativeSource: Boolean,
        chapterTitle: String = "",
        checkActive: () -> Unit = {},
    ): Map<Int, ResolvedParagraphComments> {
        val title = chapterTitle.takeIf { it.isNotBlank() }?.let(::chapterTitle)
        val body = paragraphs.indices.filter { paragraphs[it].isNotBlank() }.let { indices ->
            val first = indices.firstOrNull()?.let { chapterTitle(paragraphs[it]) }
            val repeated = title != null && first != null && (first.key == title.key ||
                first.name.isEmpty() && first.number != null && first.kind == title.kind && first.number == title.number)
            if (repeated) indices.drop(1) else indices
        }
        val indexed = HashMap<Int, IndexedText>()
        val byHash by lazy {
            val digest = MessageDigest.getInstance("MD5")
            paragraphs.indices.filter { paragraphs[it].isNotBlank() }.groupBy { index ->
                checkActive()
                digest.digest(paragraphs[index].trim().toByteArray(Charsets.UTF_8))
                    .take(4).joinToString("") { "%02x".format(it) }
            }
        }
        fun indexedAt(index: Int): IndexedText {
            checkActive()
            return indexed.getOrPut(index) { indexText(paragraphs[index]) }
        }
        val grouped = linkedMapOf<Int, MutableList<Pair<ParagraphCommentSummary, IntRange?>>>()
        for (entry in summary.paragraphSummaries) {
            checkActive()
            val direct = entry.paragraphIndex?.let { remote ->
                if (isNativeSource && summary.providerId != "qidian") remote.takeIf { it in paragraphs.indices }
                else body.getOrNull(remote)
            }
            val hashMatches = entry.paragraphHash?.lowercase(Locale.ROOT)?.let { byHash[it] }.orEmpty()
            val exactHash = hashMatches.singleOrNull() ?: direct?.takeIf { it in hashMatches }
            if (exactHash != null) {
                grouped.getOrPut(exactHash, ::mutableListOf).add(entry to null)
                continue
            }
            if (isNativeSource && entry.paragraphIndex != null && direct == null) continue
            val candidates = when {
                hashMatches.isNotEmpty() -> hashMatches
                isNativeSource && direct != null -> listOf(direct)
                else -> body
            }
            val hit = listOfNotNull(entry.quoteText, entry.hotPreview.takeUnless { isNativeSource })
                .firstNotNullOfOrNull { quote ->
                    findQuote(indexText(quote).text, candidates, direct, ::indexedAt)
                }
            val index = hit?.paragraph ?: direct?.takeIf { hashMatches.isEmpty() } ?: continue
            val range = hit?.let { indexedAt(index).originalRange(it.start, it.end) }
            grouped.getOrPut(index, ::mutableListOf).add(entry to range)
        }
        return grouped.mapValues { (index, entries) ->
            ResolvedParagraphComments(
                index, entries.sumOf { it.first.count.coerceAtLeast(0).toLong() }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                entries.map { it.first }, entries.mapNotNull { it.second }.distinct().sortedBy { it.first },
            )
        }
    }

    private fun findQuote(
        quote: String, candidates: List<Int>, preferred: Int?, paragraph: (Int) -> IndexedText,
    ): Hit? {
        if (quote.isEmpty()) return null
        val exact = candidates.mapNotNull { index ->
            paragraph(index).text.indexOf(quote).takeIf { it >= 0 }?.let { Hit(index, it, it + quote.length) }
        }
        exact.firstOrNull { it.paragraph == preferred }?.let { return it }
        if (exact.isNotEmpty()) return exact.singleOrNull()
        if (quote.length < 8) return null
        val needle = quote.take(256)
        val near = candidates.mapNotNull { fuzzyFind(needle, paragraph(it).text, it) }
            .sortedWith(compareByDescending<Hit> { it.score }.thenByDescending { it.paragraph == preferred })
        val best = near.firstOrNull() ?: return null
        return best.takeIf { near.getOrNull(1)?.score != it.score || it.paragraph == preferred }
    }

    /** Edit distance against any substring, retaining the original start for each window. */
    private fun fuzzyFind(quote: String, text: String, index: Int): Hit? {
        val costs = IntArray(quote.length + 1) { it }
        val starts = IntArray(costs.size)
        var best: Hit? = null
        text.forEachIndexed { column, char ->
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
