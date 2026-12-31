package com.example.comments

import com.example.ui.reader.convertReaderChinese

internal object HighlightLocator {
    private val volume = Regex("""^(?:正文\s*|第[零〇一二两三四五六七八九十百千万\d]+卷[\s:：·-]*)""")
    private val footnotes = Regex("""[\[【〔［](?:注)?\d{1,3}[\]】〕］]|[①-⑳❶-❿⁰¹²³⁴-⁹]""")
    private val words = Regex("""[\p{L}\p{N}]{4,}""")

    fun matchChapterIndex(chapters: List<String>, chapterTitle: String?): Int? {
        if (chapterTitle.isNullOrBlank()) return null
        fun parse(title: String) = CommentMatcher.chapterTitle(title.trim().replaceFirst(volume, ""))
        val target = parse(chapterTitle)
        if (target.name.isEmpty() && target.number == null) return null
        val titles = chapters.map(::parse)
        titles.indices.singleOrNull { titles[it] == target }?.let { return it }
        if (target.name.isNotEmpty()) {
            val same = titles.indices.filter { titles[it].name == target.name }
            if (same.isNotEmpty()) return same.singleOrNull()
            // Edition-specific numbering can differ. A number alone must not override a conflicting title.
            val near = titles.indices.mapNotNull { index ->
                val name = titles[index].name
                if (minOf(name.length, target.name.length) < 5) return@mapNotNull null
                val score = CommentMatcher.similarity(target.name, name)
                if (score >= .8) index to score else null
            }
            val best = near.maxOfOrNull { it.second }
            if (best != null) return near.singleOrNull { it.second == best }?.first
        }
        return titles.indices.singleOrNull {
            val local = titles[it]
            target.number != null && local.number == target.number && local.kind == target.kind &&
                (target.name.isEmpty() || local.name.isEmpty())
        }
    }

    // Keep UTF-16 indices intact, including when NFKC would turn a circled footnote into a digit.
    private fun indexed(text: String) = CommentMatcher.indexText(
        footnotes.replace(text) { " ".repeat(it.value.length) }
    )

    fun findQuoteOffset(chapterText: String, quoteText: String): Int? = findQuoteRange(chapterText, quoteText)?.first

    fun findQuoteRange(chapterText: String, quoteText: String): IntRange? {
        val quote = indexed(quoteText).text
        if (quote.isEmpty() || chapterText.isBlank()) return null
        val chapter = indexed(chapterText)
        val exact = chapter.text.indexOf(quote)
        if (exact >= 0) return chapter.originalRange(exact, exact + quote.length)
        if (quote.length < 10) return null

        // Bound edit-distance work for long selections. Prefer the start of the quote across editions.
        val prefix = quote.take(128)
        CommentMatcher.fuzzyQuoteRange(prefix, chapter.text)?.let {
            return chapter.originalRange(it.first, it.last + 1)
        }
        // Some highlights include a truncated or altered clause at either end.
        val length = maxOf(12, (quote.length * .7).toInt())
        if (length >= quote.length) return null
        for (part in listOf(quote.take(length), quote.takeLast(length))) {
            val start = chapter.text.indexOf(part)
            if (start >= 0 && chapter.text.indexOf(part, start + 1) < 0) {
                return chapter.originalRange(start, start + part.length)
            }
        }
        return null
    }

    /** Narrow the Room search before verifying the complete quote against candidate chapters. */
    fun searchTerms(quoteText: String): List<String> =
        words.findAll(quoteText).map { it.value }.sortedByDescending { it.length }.take(2)
            .flatMap { word -> (0..2).map { convertReaderChinese(word.take(6), it) } }.distinct().toList()
}
