package com.example.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import com.example.ui.reader.NovelInlineImages
import com.example.ui.reader.readerParagraphBlocks
import com.example.ui.reader.readerParagraphGap
import com.example.ui.reader.measureReaderParagraph
import com.example.ui.reader.readerScrollChunkRanges
import com.example.ui.reader.ReaderParagraphBlock
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.referentialEqualityPolicy
import com.example.data.BookTextSpan
import com.example.data.BookTextStyle
import com.example.data.spansIn
import com.example.ui.theme.AppFonts
import java.lang.ref.WeakReference
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * ANR-free pagination layer backed by real text layout.
 *
 * Every page break is a real line boundary produced by [androidx.compose.ui.text.Paragraph] (the same layout
 * engine Compose's Text uses), so a paragraph split across two pages never loses a line
 * and the last line of a page is always fully visible. Measurement runs on
 * [Dispatchers.Default]; very large chapters are split into ~40k-char chunks, each chunk
 * is measured independently and pages are appended as chunks finish so the first pages
 * appear almost immediately.
 */
object ReaderPaginationCache {
    private val lock = Any()
    private data class Entry(val pages: List<String>, val bytes: Long)
    private val entries = LinkedHashMap<PaginationKey, Entry>(16, 0.75f, true)
    private const val MAX_ENTRIES = 8
    internal const val MAX_BYTES = 8L * 1024 * 1024
    private var bytes = 0L

    fun get(key: PaginationKey): List<String>? = synchronized(lock) { entries[key]?.pages }

    fun put(key: PaginationKey, pages: List<String>) {
        synchronized(lock) {
            // Account for both chapter text and page strings, plus conservative object overhead.
            val size = key.content.length * 2L + key.bookSpans.size * 32L + pages.sumOf { it.length * 2L + 40L } + 128L +
                ((pages as? ReaderPages)?.metadataBytes ?: 0L)
            if (size > MAX_BYTES) return
            bytes -= entries.remove(key)?.bytes ?: 0L
            entries[key] = Entry(pages, size)
            bytes += size
            while (entries.size > MAX_ENTRIES || bytes > MAX_BYTES) {
                val oldest = entries.keys.firstOrNull() ?: break
                bytes -= entries.remove(oldest)!!.bytes
            }
        }
    }

    fun clear() = synchronized(lock) { entries.clear(); bytes = 0L }
    internal fun retainedBytes(): Long = synchronized(lock) { bytes }
}

data class PaginationKey(
    val content: String,
    val widthPx: Int,
    val heightPx: Int,
    val fontSizePx: Float,
    val lineHeightPx: Float,
    val fontFamily: FontFamily,
    val includeFontPadding: Boolean,
    val titleReservePx: Int,
    // Opaque, optional environment retains source compatibility with existing cache callers.
    val layoutEnvironment: Any? = null,
    val bookSpans: List<BookTextSpan> = emptyList()
)

/** Draw-only color/shadow changes must not discard useful text layout work. */
internal class PaginationTextLayout(private val style: TextStyle) {
    override fun equals(other: Any?): Boolean = other is PaginationTextLayout &&
        style.hasSameLayoutAffectingAttributes(other.style)

    override fun hashCode(): Int {
        // A layout-only subset is sufficient for hashing; equals checks every layout field.
        var result = style.fontSize.hashCode()
        result = 31 * result + style.lineHeight.hashCode()
        result = 31 * result + (style.fontFamily?.hashCode() ?: 0)
        result = 31 * result + (style.fontWeight?.hashCode() ?: 0)
        result = 31 * result + style.letterSpacing.hashCode()
        return result
    }
}

internal data class PaginationLayoutEnvironment(
    val textLayout: PaginationTextLayout,
    val density: Float,
    val fontScale: Float,
    val fontResolverToken: Any,
    val paragraphSpacingPx: Int = 0,
    val marginVertical: Int = 16,
    val cjkLatinAutoSpace: Boolean = true,
)

/** Stable identity without making cache entries retain an Activity's font resolver. */
internal object PaginationFontEnvironments {
    private class Entry(val resolver: WeakReference<Any>, val token: Any)
    private val entries = ArrayList<Entry>()

    @Synchronized fun tokenFor(resolver: Any): Any {
        val iterator = entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val retained = entry.resolver.get()
            if (retained == null) iterator.remove()
            else if (retained === resolver) return entry.token
        }
        // Identity metadata is bounded too; eviction causes only a future cache miss.
        if (entries.size >= 64) entries.removeAt(0)
        return Any().also { entries.add(Entry(WeakReference(resolver), it)) }
    }
}

/** 渐进分页尚未覆盖整章时，当前“最后一页”只是临时末尾，不能触发全书完成。 */
internal fun shouldCelebrateAfterForwardTurn(
    chapterIndex: Int,
    chapterCount: Int,
    pageIndex: Int,
    pages: List<String>,
    formattedLength: Int
): Boolean = chapterCount > 0 && chapterIndex == chapterCount - 1 && pages.isNotEmpty() &&
    pageIndex >= pages.lastIndex - 1 && pages.sumOf { it.length } == formattedLength

/** Chunk size used for large chapters (measured once per chunk, ~40k chars). */
private const val PAGINATION_CHUNK_CHARS = 40_000

/** Chapters up to this size are paginated in one pass and published at once. */
private const val EAGER_CHAPTER_THRESHOLD = 60_000

/** One chapter, at most one old layout and one pending layout; stale workers cannot publish. */
internal class ChapterPageBuffer(initialKey: PaginationKey, initialPages: List<String>) {
    private val lock = Any()
    private var requestedKey = initialKey
    private var displayedKey = initialKey
    var pages: List<String> by mutableStateOf(initialPages, referentialEqualityPolicy())
        private set

    fun request(key: PaginationKey) = synchronized(lock) { requestedKey = key }
    fun publish(key: PaginationKey, result: List<String>, complete: Boolean = true): Boolean = synchronized(lock) {
        if (requestedKey != key) return false
        // A partial resized layout may not yet contain the reader's current character anchor.
        // Keep the old layout until the complete replacement covers the entire chapter.
        if (!complete && displayedKey != key && pages.isNotEmpty()) return false
        pages = result
        displayedKey = key
        true
    }
}

internal fun pageIndexAtOffset(pages: List<String>, offset: Int): Int {
    var accumulated = 0
    for (index in pages.indices) {
        accumulated += pages[index].length
        if (accumulated > offset || index == pages.lastIndex) return index
    }
    return 0
}

/** Prefix offsets are built once per publication; page turns are O(1), re-anchors O(log n). */
internal class ReaderPageAnchors(pages: List<String>) {
    private val ends = IntArray(pages.size)
    init {
        var offset = 0
        for (index in pages.indices) {
            offset += pages[index].length
            ends[index] = offset
        }
    }
    fun pageAt(offset: Int): Int {
        if (ends.isEmpty()) return 0
        var low = 0
        var high = ends.lastIndex
        while (low < high) {
            val middle = (low + high) ushr 1
            if (ends[middle] > offset) high = middle else low = middle + 1
        }
        return low
    }
    fun startOf(page: Int): Int = if (page <= 0 || ends.isEmpty()) 0 else ends[(page - 1).coerceAtMost(ends.lastIndex)]
}

@Composable
fun rememberChapterPages(
    content: String,
    widthPx: Int,
    heightPx: Int,
    bodyStyle: TextStyle,
    titleReservePx: Int,
    isScrollMode: Boolean,
    bookSpans: List<BookTextSpan> = emptyList(),
    paragraphSpacingDp: Float = 8f,
    marginVertical: Int = 16,
    cjkLatinAutoSpace: Boolean = true,
): List<String> {
    if (isScrollMode || content.isEmpty() || widthPx <= 20 || heightPx <= 20) {
        return listOf(content)
    }

    val density = LocalDensity.current
    val fontFamilyResolver = LocalFontFamilyResolver.current
    val fontSizePx = with(density) { bodyStyle.fontSize.toPx() }.coerceAtLeast(8f)
    // 缓存必须使用实际行高；小于 1.2 倍字号的不同设置也会产生不同排版。
    val lineHeightPx = with(density) { bodyStyle.lineHeight.toPx() }
    val gap = with(density) { paragraphSpacingDp.coerceIn(0f, 24f).dp.roundToPx() }
    val environment = remember(bodyStyle, density, fontFamilyResolver, gap, marginVertical, cjkLatinAutoSpace) {
        PaginationLayoutEnvironment(
            PaginationTextLayout(bodyStyle), density.density, density.fontScale,
            PaginationFontEnvironments.tokenFor(fontFamilyResolver), gap, marginVertical, cjkLatinAutoSpace,
        )
    }
    val key = PaginationKey(
        content = content,
        widthPx = widthPx,
        heightPx = heightPx,
        fontSizePx = fontSizePx,
        lineHeightPx = lineHeightPx,
        fontFamily = bodyStyle.fontFamily ?: AppFonts.Default,
        includeFontPadding = false,
        titleReservePx = titleReservePx,
        layoutEnvironment = environment,
        bookSpans = bookSpans
    )

    val cached = remember(key) { ReaderPaginationCache.get(key) }
    // A different chapter must never inherit the previous chapter's retained text.
    val buffer = remember(content) { ChapterPageBuffer(key, cached ?: emptyList()) }
    SideEffect { buffer.request(key) }

    LaunchedEffect(key) {
        if (cached != null) {
            buffer.publish(key, cached)
            return@LaunchedEffect
        }

        val params = LayoutParams(
            widthPx = widthPx,
            pageHeightPx = heightPx,
            firstPageHeightPx = (heightPx - titleReservePx).coerceAtLeast(1),
            bodyStyle = bodyStyle,
            density = density,
            fontFamilyResolver = fontFamilyResolver,
            bookSpans = bookSpans,
            paragraphSpacingPx = gap, marginVertical = marginVertical, cjkLatinAutoSpace = cjkLatinAutoSpace,
        )

        if (content.length <= EAGER_CHAPTER_THRESHOLD) {
            val computed = withContext(Dispatchers.Default) {
                val computation = currentCoroutineContext()
                paginateChunked(content, params, progressiveSink = null, cancellationCheck = { computation.ensureActive() })
            }
            ReaderPaginationCache.put(key, computed)
            buffer.publish(key, computed)
        } else {
            // Very large chapters: measure the first chunk right away so the reader gets
            // pages almost instantly, then append the remaining chunks in the background.
            val full = withContext(Dispatchers.Default) {
                val computation = currentCoroutineContext()
                paginateChunked(content, params, progressiveSink = { partial ->
                    computation.ensureActive()
                    buffer.publish(key, partial, complete = false)
                }, cancellationCheck = { computation.ensureActive() })
            }
            ReaderPaginationCache.put(key, full)
            buffer.publish(key, full)
        }
    }

    return cached ?: buffer.pages
}

private class LayoutParams(
    val widthPx: Int,
    val pageHeightPx: Int,
    val firstPageHeightPx: Int,
    val bodyStyle: TextStyle,
    val density: androidx.compose.ui.unit.Density,
    val fontFamilyResolver: androidx.compose.ui.text.font.FontFamily.Resolver,
    val bookSpans: List<BookTextSpan>,
    val paragraphSpacingPx: Int,
    val marginVertical: Int,
    val cjkLatinAutoSpace: Boolean,
) {
    val imageSpacingPx = with(density) { 11.dp.roundToPx() }

    // This is one pagination job. Width, typeface, density and line height never
    // change inside it. Position-dependent book spans disable text-only memoization.
    val lines = if (bookSpans.isEmpty()) LinkedHashMap<String, IntArray>() else null
}

/** Bounded per-layout cache; never retain Paragraph, native resources or a Resolver. */
internal class PageHeightMemo {
    private val heights = LinkedHashMap<String, Int>(16, .75f, true)
    private var units = 0

    fun record(text: String, height: Int) {
        if (text.length > 4_096 || heights.put(text, height) != null) return
        units += text.length
        while (units > 16_384 || heights.size > 32) {
            val first = heights.keys.first()
            units -= first.length
            heights.remove(first)
        }
    }

    fun measured(text: String, compute: () -> Int): Int =
        heights[text] ?: compute().also { record(text, it) }
}

/**
 * Splits [content] into ~40k-char chunks (preferring newline boundaries) and paginates
 * each chunk with a real [Paragraph] layout, appending pages so the concatenation is
 * byte-for-byte identical to [content].
 *
 * When [progressiveSink] is provided it receives intermediate chunks. The caller publishes
 * the returned complete list once, without copying and publishing the last chunk twice.
 */
private fun paginateChunked(
    content: String,
    params: LayoutParams,
    progressiveSink: ((List<String>) -> Unit)?,
    cancellationCheck: () -> Unit
): List<String> {
    cancellationCheck()
    val allPages = mutableListOf<ReaderPageSlice>()
    fun publish() = ReaderPages(allPages.toList(), params.marginVertical, params.cjkLatinAutoSpace)
    for (range in readerScrollChunkRanges(content, PAGINATION_CHUNK_CHARS, cancellationCheck)) {
        cancellationCheck()
        val chunk = content.substring(range.first, range.last + 1)
        allPages += paginateChunk(chunk, range.first, params, reserveTitle = range.first == 0, hasMore = range.last < content.lastIndex, cancellationCheck = cancellationCheck)
        // The original <=40k path returned directly; it does not need a duplicate snapshot.
        if (range.last < content.lastIndex) progressiveSink?.invoke(publish())
    }
    return publish()
}

/**
 * Lazy ranges avoid retaining a second copy of the entire chapter before measurement.
 * Newline cuts include the newline; hard cuts keep UTF-16 pairs, CRLF and image tokens
 * whole so concatenated pages retain the original text and reading offsets.
 */
internal fun paginationChunkRanges(
    content: String,
    maxChars: Int = PAGINATION_CHUNK_CHARS,
    cancellationCheck: () -> Unit = {}
): Sequence<IntRange> = sequence {
    require(maxChars > 0)
    cancellationCheck()
    val tokens = if (NovelInlineImages.hasImages(content)) {
        paginationImageTokenRanges(content, cancellationCheck).iterator()
    } else null
    var token = if (tokens?.hasNext() == true) tokens.next() else null
    var start = 0
    while (start < content.length) {
        cancellationCheck()
        var end = start + minOf(content.length - start, maxChars)
        if (end < content.length) {
            // Search only this chunk's latter half, never rescan earlier chapter text.
            val earliestNewline = start + maxChars / 2
            var newline = end
            while (newline >= earliestNewline && content[newline] != '\n') {
                if ((newline and 1023) == 0) cancellationCheck()
                newline--
            }
            if (newline >= earliestNewline) end = newline + 1
            while (token != null && token.last < start) {
                token = if (tokens?.hasNext() == true) tokens.next() else null
            }
            while (token != null && token.first < end) {
                if (token.last >= end) {
                    end = if (token.first > start) token.first else token.last + 1
                    break
                }
                token = if (tokens?.hasNext() == true) tokens.next() else null
            }
            if (end < content.length && end > start &&
                ((content[end - 1].isHighSurrogate() && content[end].isLowSurrogate()) ||
                    (content[end - 1] == '\r' && content[end] == '\n'))
            ) {
                end = if (end - 1 > start) end - 1 else end + 1
            }
        }
        yield(start until end)
        start = end
    }
}

/**
 * Linear equivalent of TOKEN_REGEX for chunk-boundary protection only. A failed path
 * candidate and prefixes nested in that path share the same first delimiter and failure;
 * resume at that failure instead of backtracking over the same long malformed path.
 * The image parsing/rendering protocol continues to use NovelInlineImages.TOKEN_REGEX.
 */
internal fun paginationImageTokenRanges(
    content: String,
    cancellationCheck: () -> Unit = {}
): Sequence<IntRange> = sequence {
    var search = 0
    while (search <= content.length - 5) {
        cancellationCheck()
        var start = search
        while (start <= content.length - 5 && !content.regionMatches(start, "[IMG:", 0, 5)) {
            if ((start and 1023) == 0) cancellationCheck()
            start++
        }
        if (start > content.length - 5) break
        var cursor = start + 5
        val pathStart = cursor
        while (cursor < content.length && content[cursor] != '|' && content[cursor] != ']') {
            if ((cursor and 1023) == 0) cancellationCheck()
            cursor++
        }
        if (cursor == content.length) break
        if (cursor == pathStart || content[cursor] != '|') {
            search = cursor
            continue
        }
        cursor++
        val widthStart = cursor
        while (cursor < content.length && content[cursor] in '0'..'9') {
            if ((cursor and 1023) == 0) cancellationCheck()
            cursor++
        }
        if (cursor == content.length) break
        if (cursor == widthStart || content[cursor] != '|') {
            search = cursor
            continue
        }
        cursor++
        val heightStart = cursor
        while (cursor < content.length && content[cursor] in '0'..'9') {
            if ((cursor and 1023) == 0) cancellationCheck()
            cursor++
        }
        if (cursor == content.length) break
        if (cursor == heightStart || content[cursor] != ']') {
            search = cursor
            continue
        }
        yield(start..cursor)
        search = cursor + 1
    }
}

/** Primitive line metadata: the source text already owns every character. */
internal class PaginationItems(initialCapacity: Int) {
    private var images = BooleanArray(initialCapacity)
    private var ends = IntArray(initialCapacity)
    private var heights = FloatArray(initialCapacity)
    var size = 0
        private set

    fun add(end: Int, height: Float, image: Boolean = false) {
        if (size == ends.size) {
            ends = ends.copyOf(size * 2)
            images = images.copyOf(size * 2)
            heights = heights.copyOf(size * 2)
        }
        images[size] = image
        ends[size] = end
        heights[size] = height
        size++
    }

    fun isImage(index: Int) = index in 0 until size && images[index]
    fun endAt(index: Int): Int = ends[index]
    fun heightAt(index: Int): Float = heights[index]
}

// A narrow heuristic for plain-text headings. EPUB heading spans take precedence.
private val readerSectionTitle = Regex(
    """^(?:第[〇零一二三四五六七八九十百千万两\d０-９]+[篇章节部卷幕回]|(?:chapter|part|section)\s+[\divxlcdm]+\b|序章|尾声|番外|后记|引子)""",
    RegexOption.IGNORE_CASE,
)

/**
 * Keep a heading with its first body line and avoid splitting off a single line of a
 * paragraph. Never scan a whole large chapter: inspect the immediate neighbours and
 * at most four trailing heading lines. Images are atomic barriers. A one-line window
 * always makes progress even when the ideal break is physically impossible.
 */
internal fun protectedReaderBreak(
    text: String, lines: PaginationItems, start: Int, proposed: Int,
    offset: Int = 0, spans: List<BookTextSpan> = emptyList(),
): Int {
    if (proposed >= lines.size || proposed <= start + 1) return proposed
    fun before(i: Int) = if (i == 0) 0 else lines.endAt(i - 1)
    fun boundary(i: Int): Boolean = i <= 0 || i >= lines.size || lines.isImage(i) ||
        lines.isImage(i - 1) || text[before(i) - 1] == '\n'
    fun heading(i: Int): Boolean {
        if (lines.isImage(i)) return false
        val a = before(i)
        val b = lines.endAt(i)
        if (spans.isNotEmpty() && spansIn(spans, a + offset, b + offset).any {
                it.style and BookTextStyle.Heading != 0
            }) return true
        if (!boundary(i) || !boundary(i + 1) || b - a > 48) return false
        val line = text.substring(a, b).trim()
        return line.isNotEmpty() && readerSectionTitle.containsMatchIn(line)
    }

    var cut = proposed
    if (!boundary(cut)) {
        // Orphan: one line of a new paragraph would hang at the foot of this page.
        if (boundary(cut - 1)) cut--
        // Widow: one last line would be alone at the head of the following page.
        else if (boundary(cut + 1)) {
            if (boundary(cut - 2) && cut - 2 > start) cut -= 2
            else if (!boundary(cut - 2)) cut--
        }
    }
    // An orphan correction may itself have left the preceding subheading on its own.
    var inspected = 0
    while (cut > start + 1 && inspected++ < 4 && heading(cut - 1)) cut--
    // Do not leave a lone paragraph line on an otherwise empty page to "fix" a widow.
    if (cut == start + 1 && !boundary(cut)) return proposed
    return cut
}

/**
 * Plain strings remain the reader's public UTF‑16 coordinate space. The parallel immutable
 * windows remember exactly which lines of each original paragraph were measured. They do
 * not retain Paragraphs, a resolver, an Activity or selection state.
 */
internal class ReaderPages(
    val slices: List<ReaderPageSlice>, val marginVertical: Int, val cjkLatinAutoSpace: Boolean,
) : AbstractList<String>() {
    override val size: Int get() = slices.size
    override fun get(index: Int) = slices[index].text
    val metadataBytes: Long by lazy {
        slices.sumOf { page -> 80L + page.blocks.sumOf { block ->
            112L + (if (block.topPx == 0) block.text.length * 2L else 0L) +
                (block.image?.raw?.length ?: 0) * 4L
        } }
    }
}

internal data class ReaderPageSlice(
    val text: String, val startOffset: Int, val endsMidParagraph: Boolean,
    val blocks: List<ReaderPageBlock>,
) {
    val heightPx = blocks.sumOf { it.heightPx + it.beforePx }
}

internal data class ReaderPageBlock(
    val text: String, val offset: Int, val image: NovelInlineImages.InlineBlock.Image?,
    val topPx: Int, val heightPx: Int, val beforePx: Int,
    val firstChar: Int, val endChar: Int,
)

/**
 * Interleave line ends and cumulative pixel bottoms. A small bounded local memo avoids
 * reshaping repeated web-novel paragraphs without retaining native layout objects.
 */
private fun measuredLines(block: ReaderParagraphBlock, params: LayoutParams): IntArray {
    params.lines?.get(block.text)?.let { return it }
    val p = measureReaderParagraph(block.text, block.offset, params.bookSpans, params.bodyStyle,
        params.widthPx, params.density, params.fontFamilyResolver, params.cjkLatinAutoSpace)
    val lines = IntArray(p.lineCount * 2)
    for (line in 0 until p.lineCount) {
        lines[line * 2] = p.getLineEnd(line)
        lines[line * 2 + 1] = if (line == p.lineCount - 1) ceil(p.height).toInt()
            else p.getLineTop(line + 1).roundToInt()
    }
    val memo = params.lines
    if (memo != null && block.text.length <= 512 && memo.size < 32) memo[block.text] = lines
    return lines
}

private fun paginateChunk(
    chunk: String, chunkOffset: Int, params: LayoutParams, reserveTitle: Boolean, hasMore: Boolean,
    cancellationCheck: () -> Unit,
): List<ReaderPageSlice> {
    val items = PaginationItems((chunk.length / 32 + 1).coerceIn(1, 128))
    val blocks = ArrayList<ReaderParagraphBlock>()
    val starts = ArrayList<Int>()
    val gaps = ArrayList<Int>()
    // Limit extreme, newline-free input to bounded, grapheme-safe layout runs. On a
    // one-glyph-wide accessibility window a 40k-character BasicText could exceed Compose's
    // pixel constraints. Such cuts are continuations, never new paragraph indents/gaps.
    val maxLine = with(params.density) { maxOf(params.bodyStyle.lineHeight.toPx(), params.bodyStyle.fontSize.toPx() * 1.5f) }
    val glyphWidth = with(params.density) { params.bodyStyle.fontSize.toPx() }.coerceAtLeast(1f)
    val columns = (params.widthPx / (glyphWidth * 1.6f)).toInt().coerceAtLeast(1)
    val budget = if (maxLine.isFinite() && maxLine > 0)
        (80_000f / maxLine * columns).toInt().coerceIn(128, PAGINATION_CHUNK_CHARS) else 1280
    for (range in readerScrollChunkRanges(chunk, budget, cancellationCheck)) {
        val input = chunk.substring(range.first, range.last + 1)
        for (block in readerParagraphBlocks(input, chunkOffset + range.first, params.widthPx.toFloat(),
            params.pageHeightPx.toFloat(), params.density.density, cancellationCheck)) {
            cancellationCheck()
            val prior = blocks.lastOrNull()
            val gap = if (prior == null) 0 else readerParagraphGap(prior.image != null, block.image != null,
                prior.end > prior.offset + prior.text.length, params.paragraphSpacingPx, params.imageSpacingPx)
            starts.add(items.size)
            blocks.add(block)
            gaps.add(gap)
            val image = block.image
            if (image != null) {
                val limit = if (items.size == 0 && reserveTitle) params.firstPageHeightPx else params.pageHeightPx
                items.add(block.end - chunkOffset, image.heightPx.roundToInt().coerceIn(1, limit).toFloat(), true)
            } else {
                val lines = measuredLines(block, params)
                var previous = 0
                for (at in lines.indices step 2) {
                    if (at and 255 == 0) cancellationCheck()
                    val end = if (at + 2 == lines.size) block.end else block.offset + lines[at]
                    items.add(end - chunkOffset, (lines[at + 1] - previous).coerceAtLeast(1).toFloat())
                    previous = lines[at + 1]
                }
            }
        }
    }
    if (items.size == 0) return if (chunk.isEmpty()) emptyList()
        else listOf(ReaderPageSlice(chunk, chunkOffset, false, emptyList()))

    val pages = mutableListOf<ReaderPageSlice>()
    var start = 0
    var startBlock = 0
    var cropTop = 0
    var startChar = 0
    while (start < items.size) {
        cancellationCheck()
        val limit = if (reserveTitle && pages.isEmpty()) params.firstPageHeightPx else params.pageHeightPx
        var proposed = start
        var occupied = 0
        var nextBlock = startBlock + 1
        while (proposed < items.size) {
            val gap = if (nextBlock < blocks.size && starts[nextBlock] == proposed) gaps[nextBlock++] else 0
            val height = items.heightAt(proposed).toInt() + gap
            if (proposed > start && occupied + height > limit) break
            occupied += height
            proposed++
        }
        val end = protectedReaderBreak(chunk, items, start, proposed, chunkOffset, params.bookSpans)
        val windows = ArrayList<ReaderPageBlock>()
        var cursor = start
        while (cursor < end) {
            val source = blocks[startBlock]
            val blockEnd = starts.getOrNull(startBlock + 1) ?: items.size
            val stop = minOf(end, blockEnd)
            var height = 0
            for (i in cursor until stop) height += items.heightAt(i).toInt()
            val firstChar = if (cursor == starts[startBlock]) 0
                else items.endAt(cursor - 1) + chunkOffset - source.offset
            val endChar = (items.endAt(stop - 1) + chunkOffset - source.offset).coerceAtMost(source.text.length)
            windows.add(ReaderPageBlock(source.text, source.offset, source.image, cropTop, height,
                if (cursor == start) 0 else gaps[startBlock], firstChar, endChar))
            if (stop == blockEnd) {
                startBlock++
                cropTop = 0
            } else cropTop += height
            cursor = stop
        }
        val endChar = if (end == items.size) chunk.length else items.endAt(end - 1)
        val mid = cropTop > 0 || (end == items.size && hasMore && !chunk.endsWith('\n') &&
            !chunk.endsWith('\r') && windows.last().image == null)
        pages.add(ReaderPageSlice(chunk.substring(startChar, endChar), chunkOffset + startChar, mid, windows))
        startChar = endChar
        start = end
    }
    return pages
}
