package com.example.comments

import com.example.ui.reader.convertReaderChinese
import java.text.BreakIterator
import java.text.Normalizer
import java.security.MessageDigest
import java.util.Locale
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import kotlin.math.max

data class AnchoringResult(
    val anchored: Map<Int, ResolvedParagraphComments>,
    val unanchored: List<ParagraphCommentSummary>,
)

object CommentMatcher {
    private val edition = Regex("(?:精校版?|校对版|校對版|修订版|修訂版|完整版|全本|全集|完本|典藏版|电子书|電子書|txt|套装|套裝|" +
        "精排版?|精修版?|[无無][删刪][减減]版?|[无無][错錯]版|[实實][体體]版|出版版|珍藏版|插[图圖]版|合集|大[结結]局|番外全)$", RegexOption.IGNORE_CASE)
    private val statusSuffix = Regex("(?:[\\s\\-·•/]+)?(?:连载中|連載中|已完结|已完結|完结|完結|更新中|全彩|无修|無修)+$")
    private val openingBrackets = mapOf(')' to '(', ']' to '[', '】' to '【', '）' to '（', '］' to '［')
    private val bracketTitlePrefixes = setOf('[', '［', '【')
    private val numberPattern = "[0-9零〇一二两三四五六七八九十百千万]+"
    private val explicitChapterPrefix = "第\\s*($numberPattern)\\s*[章节回话篇节]|chapter\\s*([0-9]+)\\b"
    private val outerChapterIndex = Regex("^[0-9]+[.、]\\s*(?=$explicitChapterPrefix)")
    private val chapterPrefix = Regex("^(?:$explicitChapterPrefix|([0-9]+)(?:[.、:：)）]|\\s+|$))\\s*[.、:：\\-]*")
    private val prologue = Regex("^(?:序章|楔子|引子|前言|prologue)(?![a-z])\\s*[.、:：\\-]*")
    private val extra = Regex("^(?:番外(?:篇)?|extra)(?![a-z])\\s*[.、:：\\-]*")
    private val placeholderAuthors = setOf(
        "未知作者", "未知", "佚名", "无名", "不详", "暂无", "unknown", "anonymous", "none", "null", "na",
    )

    enum class MatchSignal {
        TITLE_EXACT, TITLE_CORE_EXACT, TITLE_FUZZY,
        AUTHOR_EXACT, AUTHOR_FUZZY, AUTHOR_UNKNOWN, AUTHOR_CONFLICT,
        TOC_VERIFIED, TOC_CONFLICT,
        SEQUEL_MISMATCH, FANFIC_PENALTY, EDITION_PENALTY,
    }

    data class BookMatch(
        val book: CommentRemoteBook,
        val score: Double,
        val titleScore: Double = score,
        val authorScore: Double? = null,
        val tocScore: Double? = null,
        val signals: Set<MatchSignal> = emptySet(),
    )

    data class BookMetadata(
        val cleanTitle: String, val simplifiedTitle: String, val coreTitle: String, val subtitle: String?,
        val author: String, val sequelToken: String?, val isBracketed: Boolean, val markers: Set<String>,
    )

    private fun canonical(text: String): String =
        convertReaderChinese(Normalizer.normalize(text, Normalizer.Form.NFKC), 1).lowercase(Locale.ROOT).trim()

    private fun titleCharacters(text: String): String = text.filter { it.isLetterOrDigit() || it.isSurrogate() }

    private fun clean(text: String): String = titleCharacters(canonical(text))

    private val nationality = Regex("""(?:[\[(【〔](?:中|日|美|英|法|德|俄|韩|意|加|澳|西|苏|印度|日本|美国|英国|法国|德国|韩国|中国)[\])】〕]|^[中日美英法德俄韩意加澳西苏]·)""")
    private val rolePrefix = Regex("""^(?:(?:作者|原著|编著|主编|译者|绘者)\s*:|(?:著|译|绘|文|图)\s*:)\s*""")
    private val roleSuffix = Regex("""(?:编著|主编|原著|作品|著|译|绘|文|图)$""")
    private val authorSeparator = Regex("""[/、,&;()]+""")

    private fun authorTokens(author: String): List<String> {
        val text = canonical(author).replace("n/a", "").replace(nationality, "")
        return text.split(authorSeparator).mapNotNull { part ->
            val name = rolePrefix.replace(part.trim(), "").trim()
            val bare = roleSuffix.replace(name, "")
            // A final 文 or 图 can also be part of a name (余华文, 刘图).
            val token = titleCharacters(if (name.endsWith('文') || name.endsWith('图')) {
                if (bare.lastOrNull()?.isWhitespace() == true) bare else name
            } else bare)
            token.takeUnless { it.isEmpty() || it in placeholderAuthors }
        }.distinct()
    }

    internal fun normalizeAuthor(author: String): String = authorTokens(author).firstOrNull().orEmpty()

    fun authorSimilarity(localAuthor: String, remoteAuthor: String): Double? {
        val local = authorTokens(localAuthor)
        val remote = authorTokens(remoteAuthor)
        if (local.isEmpty() || remote.isEmpty()) return null
        return local.maxOf { a ->
            remote.maxOf { b ->
                when {
                    a == b -> 1.0
                    minOf(a.length, b.length) >= 2 && (a in b || b in a) -> .90
                    else -> jaroWinkler(a, b)
                }
            }
        }
    }

    private val extension = Regex("""\.(?:txt|epub|mobi|azw3|pdf|fb2|umd|cbz|cbr)$""", RegexOption.IGNORE_CASE)
    private val leadingTag = Regex("""^[【\[［(（]([^】\]］)）]+)[】\]］)）]\s*""")
    private val formatTag = Regex("""(?:玄幻|奇幻|都市|仙侠|武侠|科幻|历史|言情|轻小说|网游|悬疑|穿越|漫画|小说|全.+?册|\d+\s*[-~至]\s*\d+\s*[章回话]?|(?:已?完结|连载中|全本|完本|精校版?|校对版?|精排版?|精修版?|无删减版?|无错版|实体版|出版版|珍藏版|插图版|合集|大结局|番外全|全彩|无修|同名.*原著)+)""")
    private val explicitAuthor = Regex("""(?:[\s_–—-]*[（(【\[]?\s*(?:作者\s*[:：]|原著\s*[:：])\s*|\s+by\s+)(.+?)[）)】\]]?$""", RegexOption.IGNORE_CASE)
    private val signedAuthor = Regex("""(?:\s+[-–—]?\s*|_|[（(【\[])([^（）()【】\[\]_]{1,32}?)\s*著[）)】\]]?$""")
    private val possibleAuthor = Regex("""(_| +\- +)([\p{IsHan}a-zA-Z·]{2,10})$""")
    private val nonAuthor = Regex("""^[零〇一二三四五六七八九十百千]+$|第|章|卷|篇|册|集|版|传$|续$|之|序$|番外|副标|终局|时代|纪元|风云|归来|崛起|世界|原著|精校|完结|全集|结局|导读|解读|漫画|同人|chapter|part|vol""")
    private val separator = Regex("""[:：]|——?| +\- +|[·丨|]""")
    private val sequel = Regex("""(?:第($numberPattern)[部卷册季集]|($numberPattern)|(?<![a-z])(viii|vii|iii|vi|iv|ix|ii|i|v|x)|(续集?|前传|外传|后传|仙界篇|下部|下册))$""")
    private val derivativeMarkers = setOf("同人", "导读", "解读", "精讲", "漫画版", "有声", "剧本", "设定集", "画集", "攻略")

    private fun sequelToken(title: String): String? {
        val normalized = canonical(title)
        val match = sequel.find(normalized) ?: return null
        if (titleCharacters(normalized.take(match.range.first)).isEmpty()) return null
        val (_, numbered, digits, roman, suffix) = match.groupValues
        if (suffix.isNotEmpty()) return suffix
        if (roman.isNotEmpty()) return (listOf("i", "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x")
            .indexOf(roman) + 1).toString()
        return parseNumber(numbered.ifEmpty { digits })?.toString()
    }

    private fun splitAuthor(title: String, supplied: String): Pair<String, String> {
        val known = supplied.takeIf { normalizeAuthor(it).isNotEmpty() }
        fun split(match: MatchResult): Pair<String, String>? {
            val prefix = title.take(match.range.first).trimEnd()
            if (prefix.isEmpty()) return null
            val name = match.groupValues.last().trim().removeSuffix("著").trim()
            return prefix to (known ?: name)
        }
        explicitAuthor.find(title)?.let { split(it)?.let { parts -> return parts } }
        signedAuthor.find(title)?.let {
            if (!it.groupValues.last().endsWith("原")) split(it)?.let { parts -> return parts }
        }
        possibleAuthor.find(title)?.let {
            val name = canonical(it.groupValues.last())
            val looksLikeName = it.groupValues[1] == "_" || name.length <= 3 && name.first() in
                "赵钱孙李周吴郑王冯陈张杨刘林徐黄许唐宋叶胡韩金曹高郭何朱罗马沈江萧苏顾杜鲁余"
            if ((looksLikeName || known != null && normalizeAuthor(known) == name) &&
                !formatTag.matches(name) && !nonAuthor.containsMatchIn(name)) {
                split(it)?.let { parts -> return parts }
            }
        }
        return title to known.orEmpty()
    }

    fun extractBookMetadata(rawTitle: String, rawAuthor: String = ""): BookMetadata {
        val fileTitle = extension.replace(rawTitle.trim(), "").trim()
        val (title, author) = splitAuthor(fileTitle, rawAuthor)
        val cleaned = stripDecorations(title)
        val simplified = convertReaderChinese(cleaned, 1)
        val split = separator.find(simplified)?.takeIf { match ->
            val prefix = simplified.take(match.range.first)
            match.range.last < simplified.lastIndex &&
                (prefix.count { it in '\u3400'..'\u9fff' } >= 2 ||
                    prefix.count { it.code < 128 && it.isLetterOrDigit() } >= 4)
        }
        val core = split?.let { simplified.take(it.range.first).trim() } ?: simplified
        val subtitle = split?.let { simplified.substring(it.range.last + 1).trim() }
        val original = canonical(title)
        return BookMetadata(cleaned, simplified, core, subtitle, author,
            sequelToken(core) ?: subtitle?.let { sequelToken(simplified) },
            cleaned.firstOrNull() in bracketTitlePrefixes, derivativeMarkers.filterTo(mutableSetOf()) { it in original })
    }

    fun searchQueries(title: String, author: String = ""): List<String> {
        val metadata = extractBookMetadata(title, author)
        return listOf(metadata.simplifiedTitle, metadata.cleanTitle, metadata.coreTitle).filter { it.isNotBlank() }.distinct()
    }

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

    fun normalizeBookTitle(title: String): String = clean(cleanSearchTitle(title))

    fun cleanSearchTitle(title: String): String = extractBookMetadata(title).cleanTitle

    private fun stripDecorations(original: String): String {
        var result = original
        while (true) {
            val tag = leadingTag.find(result)?.takeIf { formatTag.matches(canonical(it.groupValues[1])) }
            val untagged = tag?.let { result.drop(it.value.length) } ?: result
            val unwrapped = if (untagged.startsWith('《') && untagged.endsWith('》')) {
                untagged.drop(1).dropLast(1).trim()
            } else untagged
            val stripped = edition.replace(statusSuffix.replace(stripTrailingBrackets(unwrapped), "").trimEnd(), "").trimEnd()
            if (stripped.isEmpty() || stripped == result) return result
            result = stripped
        }
    }

    internal fun bestTitleCandidate(query: String, candidates: List<String>): String? {
        val title = normalizeBookTitle(query)
        return candidates.firstOrNull { normalizeBookTitle(it) == title }
            ?: candidates.maxByOrNull { similarity(title, normalizeBookTitle(it)) }
    }

    private fun jaroWinkler(first: String, second: String): Double {
        if (first == second) return 1.0
        val a = first.take(256)
        val b = second.take(256)
        val window = (max(a.length, b.length) / 2 - 1).coerceAtLeast(0)
        val used = BooleanArray(b.length)
        val matched = StringBuilder()
        for (i in a.indices) {
            for (j in maxOf(0, i - window)..minOf(b.lastIndex, i + window)) {
                if (!used[j] && a[i] == b[j]) {
                    matched.append(a[i])
                    used[j] = true
                    break
                }
            }
        }
        val count = matched.length.toDouble()
        if (count == 0.0) return 0.0
        var index = 0
        val transpositions = b.indices.count { used[it] && b[it] != matched[index++] } / 2.0
        val jaro = (count / a.length + count / b.length + (count - transpositions) / count) / 3
        if (jaro < .7) return jaro
        val prefix = a.take(4).commonPrefixWith(b).length
        return jaro + .1 * prefix * (1 - jaro)
    }

    private fun fuzzyTitle(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val left = a.windowed(2).toSet()
        val right = b.windowed(2).toSet()
        val dice = 2.0 * left.count { it in right } / max(1, left.size + right.size)
        val shorter = minOf(a.length, b.length)
        val ratio = shorter.toDouble() / max(a.length, b.length)
        val blend = .40 * jaroWinkler(a, b) + .30 * dice + .30 * similarity(a, b)
        return if (shorter >= 3 && ratio >= .45 && (a in b || b in a)) .75 * blend + .25 * ratio else blend
    }

    private val frontMatter = Regex("""^(?:封面|版权|内容简介|简介|目录|序言|序章|序$|楔子|引子|作品相关|上架感言|作者的话|请假条|卷首语|人物设定)""")

    private fun bodyChapter(text: String): ChapterTitle? {
        val chapter = chapterTitle(text)
        return chapter.takeUnless {
            it.kind == "prologue" || it.number == null && it.name.isEmpty() || frontMatter.containsMatchIn(it.name)
        }
    }

    fun tocSimilarity(localTitles: List<String>, remoteChapters: List<CommentRemoteChapter>): Double? {
        val local = localTitles.mapNotNull(::bodyChapter)
        if (local.isEmpty()) return null
        val remote = remoteChapters.mapNotNull { bodyChapter(it.title) }
        if (remote.isEmpty()) return 0.0
        val samples = local.take(5).toMutableList()
        val rest = local.size - 5
        if (rest > 0) for (i in 1..minOf(3, rest)) samples += local[4 + i * rest / minOf(3, rest)]

        // Chapter numbers alone are weak evidence when both editions provide actual names.
        val used = mutableSetOf<Int>()
        for (chapter in samples) {
            var best = -1
            var strength = .79
            for ((index, other) in remote.withIndex()) {
                if (index in used) continue
                val sameNumber = chapter.number != null && chapter.number == other.number
                val score = when {
                    chapter.name.isEmpty() || other.name.isEmpty() -> if (sameNumber) .8 else 0.0
                    chapter.name == other.name -> if (sameNumber) 1.0 else .99
                    minOf(chapter.name.length, other.name.length) < 3 -> 0.0
                    else -> .5 * similarity(chapter.name, other.name) + .5 * jaroWinkler(chapter.name, other.name)
                }
                if (score > strength) {
                    best = index
                    strength = score
                    if (score >= .99) break
                }
            }
            if (best >= 0) used += best
        }
        val ratio = used.size.toDouble() / samples.size
        return when {
            used.size >= 3 -> .90 + .10 * ratio
            used.isEmpty() && local.size >= 10 && remote.size >= 10 -> 0.0
            else -> ratio
        }
    }

    private fun matchBook(
        local: BookMetadata, book: CommentRemoteBook, discovery: Boolean,
    ): BookMatch {
        val remote = extractBookMetadata(book.title, book.author)
        val a = clean(local.simplifiedTitle)
        val b = clean(remote.simplifiedTitle)
        val signals = mutableSetOf<MatchSignal>()
        val sequelMismatch = local.sequelToken != remote.sequelToken
        val titleScore = when {
            a.isNotEmpty() && a == b -> {
                signals += MatchSignal.TITLE_EXACT
                1.0
            }
            !sequelMismatch && (local.subtitle != null || remote.subtitle != null) &&
                clean(local.coreTitle) == clean(remote.coreTitle) -> {
                signals += MatchSignal.TITLE_CORE_EXACT
                .94
            }
            else -> {
                signals += MatchSignal.TITLE_FUZZY
                fuzzyTitle(a, b)
            }
        }
        val authorScore = authorSimilarity(local.author, remote.author)
        signals += when {
            authorScore == null -> MatchSignal.AUTHOR_UNKNOWN
            authorScore == 1.0 -> MatchSignal.AUTHOR_EXACT
            authorScore >= .75 -> MatchSignal.AUTHOR_FUZZY
            else -> MatchSignal.AUTHOR_CONFLICT
        }
        val weight = when {
            normalizeAuthor(local.author).isEmpty() -> 1.0
            authorScore == null -> .89
            discovery && authorScore < .75 -> .65
            else -> .78 + .22 * authorScore
        }
        var score = titleScore * weight
        if (sequelMismatch) {
            signals += MatchSignal.SEQUEL_MISMATCH
            score *= .55
        }
        val added = remote.markers - local.markers
        val derivative = "同人" in added || a.isNotEmpty() && b.startsWith("从$a") && "开始" in b
        if (derivative || remote.isBracketed && !local.isBracketed) {
            signals += MatchSignal.FANFIC_PENALTY
            score *= if (derivative) .65 else .70
        }
        if (added.any { it != "同人" }) {
            signals += MatchSignal.EDITION_PENALTY
            score *= .60
        }
        return BookMatch(book, score, titleScore, authorScore, signals = signals)
    }

    internal fun BookMatch.withCatalogue(
        localTitles: List<String>, remoteChapters: List<CommentRemoteChapter>,
    ): BookMatch {
        val toc = tocSimilarity(localTitles, remoteChapters) ?: return this
        val verified = toc >= .9 && localTitles.count { bodyChapter(it) != null } >= 3
        val conflict = toc == 0.0 && localTitles.count { bodyChapter(it) != null } >= 10 &&
            remoteChapters.count { bodyChapter(it.title) != null } >= 10
        val adjusted = when {
            conflict -> score * .60
            verified -> score + (1 - score) * .65 * toc
            else -> score * (.85 + .15 * toc)
        }
        val guarded = signals.any { it == MatchSignal.SEQUEL_MISMATCH || it == MatchSignal.FANFIC_PENALTY ||
            it == MatchSignal.EDITION_PENALTY || it == MatchSignal.AUTHOR_CONFLICT }
        return copy(score = if (guarded) minOf(score, adjusted) else adjusted, tocScore = toc,
            signals = when {
                verified -> signals + MatchSignal.TOC_VERIFIED
                conflict -> signals + MatchSignal.TOC_CONFLICT
                else -> signals
            })
    }

    internal fun discoveryScore(
        title: String, author: String, book: CommentRemoteBook,
        localTitles: List<String> = emptyList(), remoteChapters: List<CommentRemoteChapter> = emptyList(),
    ): Double = matchBook(extractBookMetadata(title, author), book, discovery = true)
        .withCatalogue(localTitles, remoteChapters).score

    fun rankBooks(title: String, author: String, books: List<CommentRemoteBook>): List<BookMatch> =
        rankBooks(extractBookMetadata(title, author), books, discovery = false)

    internal fun rankBooks(local: BookMetadata, books: List<CommentRemoteBook>, discovery: Boolean): List<BookMatch> =
        books.map { matchBook(local, it, discovery) }.sortedByDescending { it.score }

    fun chooseBook(title: String, author: String, books: List<CommentRemoteBook>): CommentRemoteBook? =
        chooseBook(title, author, books, ::providerPriority)

    internal fun chooseBook(
        title: String, author: String, books: List<CommentRemoteBook>, priority: (String) -> Int,
    ): CommentRemoteBook? {
        val distinct = books.distinctBy { it.providerId to it.bookId }
        return chooseRanked(title, author, rankBooks(title, author, distinct), priority)
    }

    internal fun chooseRanked(
        title: String, author: String, ranked: List<BookMatch>, priority: (String) -> Int,
    ): CommentRemoteBook? {
        val best = ranked.firstOrNull() ?: return null
        if (best.score < 0.93) return null
        val authorless = normalizeAuthor(extractBookMetadata(title, author).author).isEmpty()
        if (authorless) {
            val normalizedTitle = normalizeBookTitle(title)
            if (normalizedTitle.isEmpty()) return null
            val exact = ranked.filter { it.score >= .93 && MatchSignal.TITLE_EXACT in it.signals }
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

    internal fun providerPriority(providerId: String): Int = providerPriority(providerId, weReadLoggedIn = false)

    internal fun providerPriority(providerId: String, weReadLoggedIn: Boolean): Int = when (providerId) {
        "weread" -> if (weReadLoggedIn) 0 else 4
        "qidian" -> if (weReadLoggedIn) 1 else 0
        "jjwxc" -> if (weReadLoggedIn) 2 else 1
        "zongheng" -> if (weReadLoggedIn) 3 else 2
        "ihuaben" -> if (weReadLoggedIn) 4 else 3
        "douban" -> 5
        "wenku8" -> 6
        "17k" -> 7
        "bangumi" -> 8
        "tencentcomic" -> 9
        "anilist" -> 10
        "kitsu" -> 11
        else -> 12
    }

    internal data class ChapterTitle(val kind: String, val number: Int?, val name: String) {
        val key: List<Any?> get() = listOf(kind, number, name)
    }

    fun chapterNumber(title: String): Int? = chapterTitle(title).number

    internal fun chapterTitle(title: String): ChapterTitle {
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
        rejectMismatch: Boolean = false,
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
        if (rejectMismatch && title.isNotBlank() && target.name.isNotBlank()) {
            val similar = ordered.withIndex().map { (index, remote) ->
                index to similarity(target.name, chapterTitle(remote.title).name)
            }.filter { it.second >= .6 }.sortedByDescending { it.second }
            val best = similar.firstOrNull()
            if (best != null && (similar.size == 1 || best.second > similar[1].second)) return shifted(best.first)
        }
        val positional = shifted(chapterIndex).takeIf { allowPositionFallback } ?: return null
        if (rejectMismatch && chapterOffset == 0) {
            val remote = chapterTitle(positional.title)
            if (target.number != null && remote.number != null && target.number != remote.number) return null
        }
        return positional
    }

    internal data class IndexedText(val text: String, val starts: IntArray, val ends: IntArray) {
        fun originalRange(start: Int, end: Int): IntRange = starts[start]..ends[end - 1]
    }

    internal fun indexText(original: String, from: Int = 0): IndexedText {
        val inputStarts = IntArray(original.length)
        val inputEnds = IntArray(original.length)
        val input = buildString {
            fun appendVisible(char: Char, start: Int, end: Int) {
                if (!char.isWhitespace() && !Character.isSpaceChar(char) && char !in "\u200B\u200C\u200D\uFEFF") {
                    inputStarts[length] = start
                    inputEnds[length] = end
                    append(char)
                }
            }
            var literalStart = from
            if ('<' in original || '&' in original) for (match in markup.findAll(original, from)) {
                for (offset in literalStart until match.range.first) appendVisible(original[offset], offset, offset)
                if (match.value.startsWith('&')) {
                    val decoded = Parser.unescapeEntities(match.value, false)
                    if (decoded == match.value) {
                        for (offset in match.range) appendVisible(original[offset], offset, offset)
                    } else decoded.forEach { appendVisible(it, match.range.first, match.range.last) }
                }
                literalStart = match.range.last + 1
            }
            for (offset in literalStart until original.length) appendVisible(original[offset], offset, offset)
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
                // Punctuation, footnote numerals, and decorative symbols are optional across editions.
                cluster.codePoints().forEach { cp ->
                    if (Character.getType(cp) !in punctuation && !Character.isWhitespace(cp) &&
                        !Character.isSpaceChar(cp) && !isIgnoredAnchorSymbol(cp)) {
                        appendCodePoint(cp)
                        repeat(Character.charCount(cp)) {
                            starts.add(inputStarts[start])
                            ends.add(inputEnds[end - 1])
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

    private val tags = Regex("""</?[a-zA-Z][^>]*>""")
    private val markup = Regex("""</?[a-zA-Z][^>]*>|&(?:#\d+|#[xX][0-9a-fA-F]+|[a-zA-Z][a-zA-Z0-9]+);""")
    private val speaker = Regex("""^[^:：\r\n]{1,8}[:：][ \t]*""")
    private val truncation = Regex("""(?:…+|\.{3,})\s*$""")
    private val authorNote = Regex("""^作者(?:有话要说|有話要說|的话|的話)(?:[:：]|$)""")
    private val chapterTail = Regex("""^(?:ps[:：]|求[月推]|[月推][票荐薦])""", RegexOption.IGNORE_CASE)
    private val cosplayHeader = Regex("""^[【\[][^】\]]{1,8}[】\]]$""")

    internal fun plainAnchorText(text: String): String =
        if (tags.containsMatchIn(text)) Jsoup.parseBodyFragment(text).text()
        else if ('&' in text) Parser.unescapeEntities(text, false) else text

    internal fun normalizeAnchorText(text: String): String = indexText(plainAnchorText(text)).text

    internal fun paragraphHashVariants(text: String): Set<String> {
        val raw = text.trim()
        val punctuation = Normalizer.normalize(plainAnchorText(raw), Normalizer.Form.NFKC)
            .replace(Regex("[“”「」『』＂]"), "\"").replace(Regex("[‘’]"), "'")
            .replace(Regex("""\.{3,}"""), "…").replace("--", "—")
        val digest = MessageDigest.getInstance("MD5")
        return setOf(raw, normalizeAnchorText(raw), punctuation, punctuation.filterNot {
            it.isWhitespace() || Character.isSpaceChar(it) || it in "\u200B\u200C\u200D\uFEFF"
        }).mapTo(linkedSetOf()) { variant ->
            digest.digest(variant.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        }
    }

    const val QUOTE_MATCH_THRESHOLD = 0.6f

    internal fun parseQuoteRange(value: String?): IntRange? {
        val start = value?.substringBefore('-')?.toIntOrNull() ?: return null
        val end = value.substringAfter('-', "").toIntOrNull() ?: return null
        return (start..end).takeUnless { it.isEmpty() }
    }

    internal fun quoteRangeOverlap(a: IntRange, b: IntRange): Float {
        val overlap = (minOf(a.last, b.last).toLong() - maxOf(a.first, b.first) + 1).coerceAtLeast(0)
        val shorter = minOf(a.last.toLong() - a.first + 1, b.last.toLong() - b.first + 1)
        return overlap.toFloat() / shorter
    }

    fun quoteScore(
        a: String?, b: String?, rangeA: String? = null, rangeB: String? = null, sameChapter: Boolean = false,
    ): Float {
        if (sameChapter) {
            val first = parseQuoteRange(rangeA)
            val second = parseQuoteRange(rangeB)
            if (first != null && second != null && quoteRangeOverlap(first, second) >= 0.5f) return 1f
        }
        if (a.isNullOrBlank() || b.isNullOrBlank()) return 0f
        val normalizedA = normalizeAnchorText(a)
        val normalizedB = normalizeAnchorText(b)
        if (normalizedA.isEmpty() || normalizedB.isEmpty()) return 0f
        if (normalizedA == normalizedB) return 0.95f
        val (shorter, longer) = if (normalizedA.length <= normalizedB.length) normalizedA to normalizedB
            else normalizedB to normalizedA
        if (shorter.length < 6) return 0f
        if (shorter in longer) return 0.8f + 0.15f * shorter.length / longer.length
        val required = maxOf(8, (shorter.length + 1) / 2)
        if (required > 400) return 0f
        val shortPrefix = shorter.take(400)
        val lengths = IntArray(shortPrefix.length + 1)
        var best = 0
        for (char in longer.take(400)) {
            for (index in shortPrefix.indices.reversed()) {
                val length = if (char == shortPrefix[index]) lengths[index] + 1 else 0
                lengths[index + 1] = length
                best = maxOf(best, length)
            }
        }
        return if (best >= required) 0.6f + 0.2f * best / shorter.length else 0f
    }

    fun matchesSentenceQuote(
        itemQuote: String?,
        focusQuote: String?,
        itemRange: String? = null,
        focusRange: String? = null,
        sameChapter: Boolean = false,
        paragraphText: String? = null,
    ): Boolean {
        if (focusQuote.isNullOrBlank()) return false
        val focusNorm = normalizeAnchorText(focusQuote)
        if (focusNorm.isEmpty()) return false
        val itemNorm = itemQuote?.let(::normalizeAnchorText).orEmpty()
        val paraNorm = paragraphText?.let(::normalizeAnchorText).orEmpty()
        if (paraNorm.length >= 16 && focusNorm.length < paraNorm.length * 0.82 &&
            itemNorm.length >= paraNorm.length * 0.88 && itemNorm.length > focusNorm.length * 1.45) {
            return false
        }
        if (sameChapter) {
            val first = parseQuoteRange(itemRange)
            val second = parseQuoteRange(focusRange)
            if (first != null && second != null) {
                val overlap = (minOf(first.last, second.last).toLong() - maxOf(first.first, second.first) + 1)
                    .coerceAtLeast(0L)
                val union = (maxOf(first.last, second.last).toLong() - minOf(first.first, second.first) + 1)
                    .coerceAtLeast(1L)
                val iou = overlap.toFloat() / union
                if (overlap == 0L || iou < 0.35f) return false
                if (iou >= 0.55f) return true
            }
        }
        if (itemNorm.isEmpty()) return false
        if (itemNorm == focusNorm) return true
        if (minOf(itemNorm.length, focusNorm.length) >= 80 &&
            (itemNorm.startsWith(focusNorm) || focusNorm.startsWith(itemNorm))) {
            return true
        }
        val lengthRatio = minOf(itemNorm.length, focusNorm.length).toFloat() /
            maxOf(itemNorm.length, focusNorm.length)
        return lengthRatio >= 0.55f && quoteScore(itemQuote, focusQuote) >= QUOTE_MATCH_THRESHOLD
    }

    private const val MAX_MULTI_PARAGRAPH_SPAN = 8
    private const val NGRAM_WIDTH = 4

    private fun isIgnoredAnchorSymbol(cp: Int): Boolean =
        cp in 0x2460..0x2487 || cp in 0x2776..0x2793 || cp in 0x3220..0x3229 || cp in IGNORED_DECORATIVE_SYMBOLS

    private val IGNORED_DECORATIVE_SYMBOLS = setOf(
        '~'.code, '～'.code, '※'.code, '•'.code, '●'.code, '○'.code, '■'.code, '□'.code,
        '◆'.code, '◇'.code, '★'.code, '☆'.code, '†'.code, '‡'.code,
    )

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
        val firstText = nonblank.firstOrNull()?.let { paragraphs[it] }
        val first = firstText?.let(::chapterTitle)
        val normalizedTitle = normalizeAnchorText(chapterTitle)
        val normalizedFirst = firstText?.let(::normalizeAnchorText).orEmpty()
        val repeated = title != null && first != null && (first.key == title.key ||
            first.name.isEmpty() && first.number != null && first.kind == title.kind && first.number == title.number ||
            normalizedTitle.isNotEmpty() && normalizedTitle in normalizedFirst && normalizedFirst.length <= normalizedTitle.length + 6)
        val withoutHeader = if (repeated) nonblank.drop(1) else nonblank
        val body = when (summary.providerId) {
            "jjwxc" -> withoutHeader.takeWhile { !authorNote.containsMatchIn(paragraphs[it].trim()) }
            "qidian", "zongheng" -> withoutHeader.dropLastWhile {
                val text = Normalizer.normalize(paragraphs[it].trim(), Normalizer.Form.NFKC)
                text.length <= 40 && chapterTail.containsMatchIn(text)
            }
            "ihuaben" -> withoutHeader.filterNot { index ->
                val text = paragraphs[index].trim()
                speaker.matchEntire(text) != null || cosplayHeader.matches(text)
            }
            else -> withoutHeader
        }
        val positions = body.withIndex().associate { (position, index) -> index to position }
        val nextParagraph = body.zipWithNext().toMap()
        val indexed = HashMap<Int, IndexedText>()
        fun withoutSpeaker(text: String): String =
            if (summary.providerId == "ihuaben") speaker.replaceFirst(text.trimStart(), "") else text
        fun indexedAt(index: Int): IndexedText {
            checkActive()
            return indexed.getOrPut(index) {
                val raw = paragraphs[index]
                indexText(raw, raw.length - withoutSpeaker(raw).length)
            }
        }
        val byHash by lazy {
            buildMap<String, MutableList<Int>> {
                for (index in body) {
                    checkActive()
                    for (hash in paragraphHashVariants(paragraphs[index])) {
                        for (key in listOf(hash, hash.take(8))) getOrPut(key, ::mutableListOf).add(index)
                    }
                }
            }.mapValues { it.value.distinct() }
        }
        val ngramIndex by lazy {
            buildMap<String, MutableList<Int>> {
                for (index in body) {
                    checkActive()
                    val text = indexedAt(index).text
                    val seen = HashSet<String>()
                    if (text.length >= NGRAM_WIDTH) {
                        for (pos in 0..text.length - NGRAM_WIDTH) {
                            val gram = text.substring(pos, pos + NGRAM_WIDTH)
                            if (seen.add(gram)) getOrPut(gram, ::mutableListOf).add(index)
                        }
                    }
                    val next = nextParagraph[index] ?: continue
                    val following = indexedAt(next).text
                    if (text.isNotEmpty() && following.isNotEmpty()) {
                        val tailStart = (text.length - (NGRAM_WIDTH - 1)).coerceAtLeast(0)
                        val headEnd = minOf(NGRAM_WIDTH - 1, following.length)
                        val bridge = text.substring(tailStart) + following.substring(0, headEnd)
                        if (bridge.length >= NGRAM_WIDTH) {
                            for (pos in 0..bridge.length - NGRAM_WIDTH) {
                                val gram = bridge.substring(pos, pos + NGRAM_WIDTH)
                                if (seen.add(gram)) getOrPut(gram, ::mutableListOf).add(index)
                            }
                        }
                    }
                }
            }
        }
        val sourceMax = summary.paragraphSummaries.mapNotNull { it.paragraphIndex }.maxOrNull()
        val ordinalAllowed = isNativeSource || sourceMax != null && sourceMax >= 0 && body.isNotEmpty() &&
            kotlin.math.abs(body.size - (sourceMax.toLong() + 1)).let { difference ->
                if (body.size < 20) difference <= 1 else difference * 20 <= body.size
            }
        val nativeRawOrdinals = isNativeSource && summary.providerId !in setOf("qidian", "ihuaben", "jjwxc", "zongheng")
        val grouped = linkedMapOf<Int, ParagraphMatches>()
        val unanchored = mutableListOf<ParagraphCommentSummary>()
        val deferred = mutableListOf<ParagraphCommentSummary>()
        val verifiedPositions = linkedMapOf<Int, Int>()
        for ((entryIndex, entry) in summary.paragraphSummaries.withIndex()) {
            checkActive()
            val hint = entry.paragraphIndex?.takeIf { it >= 0 }?.let { remote ->
                if (nativeRawOrdinals) positions[remote] ?: body.count { it < remote } else remote
            }
            fun distance(index: Int): Long = hint?.let { kotlin.math.abs((positions[index] ?: index).toLong() - it) } ?: 0L
            val candidates = if (hint == null) body else body.sortedWith(compareBy<Int> { distance(it) }.thenBy { it })
            val nearby = if (hint == null) candidates else candidates.takeWhile { distance(it) <= 6 }
            val hash = entry.paragraphHash ?: entry.anchorId?.takeIf {
                summary.providerId == "zongheng" && it.length == 32 && it.all { c -> c.digitToIntOrNull(16) != null }
            }
            val hashMatches = hash?.lowercase(Locale.ROOT)?.let { byHash[it] }.orEmpty()
            val exactHash = hashMatches.singleOrNull() ?: candidates.firstOrNull {
                it in hashMatches && hint != null && distance(it) == 0L
            }
            val preview = entry.anchorText ?: entry.hotPreview.takeIf { summary.providerId == "zongheng" }
            val previewQuote = preview.takeIf { summary.providerId == "zongheng" && exactHash == null }
            val quotes = (entry.quotes + listOfNotNull((entry.quoteText ?: previewQuote)?.let { QuoteHeat(it, entry.count) }))
                .map { normalizeAnchorText(withoutSpeaker(it.text)) to it }.distinctBy { it.first }
            val matched = linkedMapOf<Int, ParagraphMatches>()
            for ((quoteIndex, pair) in quotes.withIndex()) {
                val (normalized, quote) = pair
                if (normalized.isEmpty() || entry.exactQuoteOnly && normalized.length < 8) continue
                val location = exactHash?.let(::listOf) ?: candidates
                val truncated = normalized.length >= 12 && (truncation.containsMatchIn(quote.text) ||
                    entry.anchorConfidence == AnchorConfidence.PREFIX)
                var hits = findQuote(normalized, location, nextParagraph, ::indexedAt,
                    ngramIndex.takeIf { exactHash == null && location.size > 16 }, checkActive)
                val confidence = when {
                    hits.isNotEmpty() && exactHash != null -> AnchorConfidence.EXACT_HASH
                    hits.isNotEmpty() && truncated -> AnchorConfidence.PREFIX
                    hits.isNotEmpty() -> AnchorConfidence.QUOTE
                    exactHash != null -> continue
                    entry.exactQuoteOnly -> {
                        if (normalized.length < 14) continue
                        val shortlisted = shortlistByNgrams(normalized, body, ngramIndex, minShared = 3, minRatio = 0.35, limit = 5)
                            .sortedWith(compareBy<Int> { distance(it) }.thenBy { it })
                        if (shortlisted.isEmpty()) continue
                        hits = findFuzzyQuoteIndexed(normalized, shortlisted, nextParagraph, ::indexedAt,
                            minScore = 0.85, minMatchLen = 12, allowMultiParagraph = true, checkActive = checkActive)
                        if (hits.isEmpty()) continue
                        AnchorConfidence.FUZZY
                    }
                    else -> {
                        hits = findFuzzyQuoteIndexed(normalized, nearby, nextParagraph, ::indexedAt,
                            minScore = 0.72, minMatchLen = 6, allowMultiParagraph = false, checkActive = checkActive)
                        AnchorConfidence.FUZZY
                    }
                }
                val key = "${entry.anchorId ?: entryIndex}:$quoteIndex"
                for (hit in hits) {
                    val group = matched.getOrPut(hit.paragraph, ::ParagraphMatches)
                    if (group.summaries.isEmpty() || confidence < group.summaries.single().anchorConfidence) {
                        group.summaries.clear()
                        group.summaries.add(entry.copy(anchorConfidence = confidence))
                    }
                    group.spans.add(QuoteSpan(indexedAt(hit.paragraph).originalRange(hit.start, hit.end),
                        CommentHeat.WARM, key,
                        if (summary.providerId == "weread" && entry.pillKind == PillKind.COMMENT) entry.count else quote.count,
                        quote.text, quote.avatars,
                        providerIds = setOf(summary.providerId).filterTo(linkedSetOf()) { it.isNotBlank() },
                        pillKind = entry.pillKind))
                }
            }
            if (matched.isNotEmpty()) {
                for ((index, result) in matched) {
                    val group = grouped.getOrPut(index, ::ParagraphMatches)
                    group.summaries.addAll(result.summaries)
                    group.spans.addAll(result.spans)
                    group.kind = AnchorKind.QUOTE
                }
                val index = matched.keys.first()
                entry.paragraphIndex?.let { verifiedPositions.putIfAbsent(it, index) }
                continue
            }
            val anchor = normalizeAnchorText(withoutSpeaker(preview.orEmpty()))
            val textMatch = if (anchor.isEmpty() || exactHash != null) null else candidates.mapNotNull { index ->
                val local = indexedAt(index).text
                if (anchor in local || local.length >= 8 && local in anchor) {
                    index to minOf(local.length, anchor.length).toDouble() / maxOf(local.length, anchor.length)
                } else null
            }.maxByOrNull { it.second }?.let {
                it.first to if (anchor.length >= 12 && truncation.containsMatchIn(preview.orEmpty())) AnchorConfidence.PREFIX
                    else AnchorConfidence.QUOTE
            } ?: nearby.mapNotNull { index ->
                val local = indexedAt(index).text
                val score = maxOf(shingleSimilarity(anchor, local, 8), shingleSimilarity(anchor, local, 4) * .84)
                if (score >= .5) index to score else null
            }.maxByOrNull { it.second }?.let { it.first to AnchorConfidence.FUZZY }
            val verified = exactHash?.let { it to AnchorConfidence.EXACT_HASH } ?: textMatch
            if (verified == null) {
                if (hashMatches.isEmpty()) deferred += entry else unanchored += entry
                continue
            }
            val (index, confidence) = verified
            val group = grouped.getOrPut(index, ::ParagraphMatches)
            group.summaries.add(entry.copy(anchorConfidence = confidence))
            if (group.kind != AnchorKind.QUOTE) group.kind = AnchorKind.PARAGRAPH_TEXT
            entry.paragraphIndex?.let { verifiedPositions.putIfAbsent(it, index) }
        }

        val firstBody = body.firstOrNull() ?: 0
        fun deltas(positionOf: (Int) -> Int) = verifiedPositions.map { (remote, local) -> positionOf(local) - remote }.sorted()
        fun median(values: List<Int>) = values.takeIf { it.size >= 3 }?.let { it[it.size / 2] }
        val compactDeltas = deltas(positions::getValue)
        val rawDeltas = deltas { it - firstBody }
        val rawDelta = median(rawDeltas)
        val compactDelta = median(compactDeltas)
        val useRawJjwxc = summary.providerId == "jjwxc" && if (rawDelta != null && compactDelta != null) {
            rawDeltas.sumOf { kotlin.math.abs(it - rawDelta) } < compactDeltas.sumOf { kotlin.math.abs(it - compactDelta) }
        } else rawDeltas.all { it == 0 } && sourceMax != null && body.isNotEmpty() &&
            sourceMax == body.last() - firstBody && sourceMax >= body.size
        for (entry in deferred) {
            val index = entry.paragraphIndex?.let { remote ->
                if (remote < 0 || entry.exactQuoteOnly) null
                else if (useRawJjwxc) (firstBody + remote + (rawDelta ?: 0)).takeIf { it in positions }
                else if (compactDelta != null) body.getOrNull(remote + compactDelta)
                else if (!ordinalAllowed) null
                else if (nativeRawOrdinals) remote.takeIf { it in paragraphs.indices } else body.getOrNull(remote)
            }
            if (index == null) unanchored += entry
            else grouped.getOrPut(index, ::ParagraphMatches).summaries.add(entry.copy(anchorConfidence = AnchorConfidence.ORDINAL))
        }
        val originalOrder = summary.paragraphSummaries.withIndex().associate { (index, entry) ->
            entry.copy(anchorConfidence = AnchorConfidence.QUOTE) to index
        }
        fun entryOrder(entry: ParagraphCommentSummary) =
            originalOrder[entry.copy(anchorConfidence = AnchorConfidence.QUOTE)] ?: Int.MAX_VALUE
        val paragraphsByIndex = grouped.mapValues { (index, group) ->
            val kind = if (group.summaries.any { it.pillKind == PillKind.COMMENT }) PillKind.COMMENT else PillKind.HIGHLIGHT
            val total = group.summaries.filter { it.pillKind == kind }.sumOf { it.count.coerceAtLeast(0).toLong() }
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            val spans = group.spans.sortedWith(compareBy({ it.range.first }, { it.range.last }, { it.key }))
            ResolvedParagraphComments(index, total, group.summaries.sortedBy(::entryOrder), spans.map { it.range }.distinct(),
                spans = spans, kind = group.kind, pillKind = kind, localParagraphText = paragraphs[index])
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
        }, unanchored.sortedBy(::entryOrder))
    }

    private fun shingleSimilarity(first: String, second: String, width: Int): Double {
        val a = first.windowed(width).toSet()
        val b = second.windowed(width).toSet()
        val common = a.count { it in b }
        val union = a.size + b.size - common
        return if (union == 0) 0.0 else common.toDouble() / union
    }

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

    private fun shortlistByNgrams(
        quote: String, body: List<Int>, ngramIndex: Map<String, List<Int>>,
        minShared: Int, minRatio: Double, limit: Int,
    ): List<Int> {
        val needle = quote.take(256)
        if (needle.length < NGRAM_WIDTH) return emptyList()
        val grams = (0..needle.length - NGRAM_WIDTH).mapTo(HashSet()) { needle.substring(it, it + NGRAM_WIDTH) }
        if (grams.isEmpty()) return emptyList()
        val counts = HashMap<Int, Int>()
        for (gram in grams) {
            val hits = ngramIndex[gram] ?: continue
            for (index in hits) counts[index] = (counts[index] ?: 0) + 1
        }
        val threshold = maxOf(minShared, kotlin.math.ceil(grams.size * minRatio).toInt())
        val order = body.withIndex().associate { (pos, idx) -> idx to pos }
        return counts.entries
            .filter { it.value >= threshold }
            .sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { order[it.key] ?: Int.MAX_VALUE })
            .take(limit)
            .map { it.key }
    }

    private fun findQuote(
        quote: String, candidates: List<Int>, nextParagraph: Map<Int, Int>,
        paragraph: (Int) -> IndexedText,
        ngramIndex: Map<String, List<Int>>? = null,
        checkActive: () -> Unit,
    ): List<Hit> {
        val filtered = if (ngramIndex != null && quote.length >= NGRAM_WIDTH && candidates.size > 16) {
            val probes = linkedSetOf(
                quote.substring(0, NGRAM_WIDTH),
                quote.substring((quote.length - NGRAM_WIDTH) / 2, (quote.length - NGRAM_WIDTH) / 2 + NGRAM_WIDTH),
                quote.substring(quote.length - NGRAM_WIDTH),
            )
            val shortlisted = HashSet<Int>()
            for (gram in probes) {
                ngramIndex[gram]?.let(shortlisted::addAll)
            }
            if (shortlisted.isEmpty()) emptyList() else candidates.filter { it in shortlisted }
        } else candidates
        for (index in filtered) {
            checkActive()
            val text = paragraph(index).text
            val start = text.indexOf(quote)
            if (start >= 0) return listOf(Hit(index, start, start + quote.length))
            if (text.isEmpty() || quote.length < 2) continue
            val multiHits = matchMultiParagraphQuote(quote, index, text, nextParagraph, paragraph)
            if (multiHits.isNotEmpty()) return multiHits
        }
        return emptyList()
    }

    private fun matchMultiParagraphQuote(
        quote: String, startIndex: Int, startText: String,
        nextParagraph: Map<Int, Int>, paragraph: (Int) -> IndexedText,
    ): List<Hit> {
        val longestSuffix = minOf(startText.length, quote.lastIndex)
        for (prefixLen in longestSuffix downTo 1) {
            if (!quote.regionMatches(0, startText, startText.length - prefixLen, prefixLen)) continue
            val hits = mutableListOf(Hit(startIndex, startText.length - prefixLen, startText.length))
            var remaining = prefixLen
            var current = startIndex
            var hops = 1
            while (remaining < quote.length && hops < MAX_MULTI_PARAGRAPH_SPAN) {
                val next = nextParagraph[current] ?: break
                val nextText = paragraph(next).text
                val needed = quote.length - remaining
                if (nextText.isEmpty()) {
                    current = next
                    hops++
                    continue
                }
                if (needed <= nextText.length) {
                    if (quote.regionMatches(remaining, nextText, 0, needed)) {
                        hits.add(Hit(next, 0, needed))
                        return hits
                    }
                    break
                } else {
                    if (!quote.regionMatches(remaining, nextText, 0, nextText.length)) break
                    hits.add(Hit(next, 0, nextText.length))
                    remaining += nextText.length
                    current = next
                    hops++
                }
            }
        }
        return emptyList()
    }

    private fun findFuzzyQuoteIndexed(
        quote: String, candidates: List<Int>, nextParagraph: Map<Int, Int>,
        paragraph: (Int) -> IndexedText,
        minScore: Double, minMatchLen: Int, allowMultiParagraph: Boolean,
        checkActive: () -> Unit,
    ): List<Hit> {
        if (quote.length < minMatchLen) return emptyList()
        val needle = quote.take(256)
        var bestScore = 0.0
        var bestHits: List<Hit> = emptyList()
        for (index in candidates) {
            val text = paragraph(index).text
            val editHit = fuzzyFind(needle, text, index, minScore, minMatchLen, checkActive)
            if (editHit != null && editHit.score > bestScore) {
                bestScore = editHit.score
                bestHits = listOf(editHit)
            } else if (editHit == null && !allowMultiParagraph && text.length >= 8) {
                val score = shingleSimilarity(needle, text, 8)
                if (score >= .5 && score > bestScore) {
                    val grams = needle.windowed(8).toSet()
                    val offsets = (0..text.length - 8).filter { text.substring(it, it + 8) in grams }
                    if (offsets.isNotEmpty()) {
                        bestScore = score
                        bestHits = listOf(Hit(index, offsets.first(), offsets.last() + 8, score))
                    }
                }
            }
            if (allowMultiParagraph && bestHits.isEmpty()) {
                val joined = buildJoinedWindow(index, nextParagraph, paragraph, maxParagraphs = 3, maxLength = needle.length + 128)
                if (joined.segments.size >= 2) {
                    val hit = fuzzyFind(needle, joined.text, index, minScore, minMatchLen, checkActive)
                    if (hit != null && hit.score > bestScore) {
                        val mapped = joined.mapRange(hit.start, hit.end, hit.score)
                        if (mapped.isNotEmpty()) {
                            bestScore = hit.score
                            bestHits = mapped
                        }
                    }
                }
            }
        }
        return bestHits
    }

    private data class JoinedSegment(val paragraph: Int, val startInJoined: Int, val endInJoined: Int)
    private data class JoinedWindow(val text: String, val segments: List<JoinedSegment>) {
        fun mapRange(start: Int, end: Int, score: Double): List<Hit> = segments.mapNotNull { seg ->
            val s = maxOf(start, seg.startInJoined)
            val e = minOf(end, seg.endInJoined)
            if (e <= s) null else Hit(seg.paragraph, s - seg.startInJoined, e - seg.startInJoined, score)
        }
    }

    private fun buildJoinedWindow(
        startIndex: Int, nextParagraph: Map<Int, Int>, paragraph: (Int) -> IndexedText,
        maxParagraphs: Int, maxLength: Int,
    ): JoinedWindow {
        val sb = StringBuilder()
        val segments = mutableListOf<JoinedSegment>()
        var current: Int? = startIndex
        while (current != null && segments.size < maxParagraphs && sb.length < maxLength) {
            val text = paragraph(current).text
            if (text.isNotEmpty()) {
                val start = sb.length
                sb.append(text)
                segments.add(JoinedSegment(current, start, sb.length))
            }
            current = nextParagraph[current]
        }
        return JoinedWindow(sb.toString(), segments)
    }

    internal fun fuzzyQuoteRange(quote: String, text: String): IntRange? =
        fuzzyFind(quote, text, 0, minScore = .88, minMatchLen = 10) {}?.let { it.start until it.end }

    /** Edit distance against any substring, retaining the original start for each window. */
    private fun fuzzyFind(
        quote: String, text: String, index: Int,
        minScore: Double = 0.72, minMatchLen: Int = 6,
        checkActive: () -> Unit,
    ): Hit? {
        if (text.isEmpty() || quote.isEmpty()) return null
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
            if (end - start >= minMatchLen && score >= minScore && (best == null || score > best!!.score)) {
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

    internal fun similarity(left: String, right: String): Double {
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
