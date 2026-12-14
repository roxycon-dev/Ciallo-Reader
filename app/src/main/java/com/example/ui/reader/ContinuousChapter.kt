package com.example.ui.reader

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.Paragraph
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.data.BookTextSpan
import com.example.data.Chapter
import com.example.data.Highlight
import com.example.ui.ReaderChapterLayout
import com.example.ui.design.DesignTokens
import com.example.ui.paginationChunkRanges
import com.example.ui.prepareChapterLayout
import com.example.ui.reader.NovelInlineImages.InlineBlock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Keep the three keyed compositions in ONE loop so a prefetched layout (and an in-flight
 * worker) moves into the active slot. No global cache can leak a previous book or font.
 */
@Composable
internal fun rememberReaderWindow(
    chapters: List<Chapter>, ready: Set<Int>, active: Int, indent: Boolean,
): Map<Int, ReaderChapterLayout> {
    val layouts = mutableMapOf<Int, ReaderChapterLayout>()
    // No continue/break outside the movable group: Compose otherwise inserts a
    // replaceable group per iteration and cannot migrate the neighbour across slots.
    val available = ((active - 1)..(active + 1)).filter { it in chapters.indices && it in ready }
    for (index in available) {
        val chapter = chapters[index]
        key(index, chapter, indent) {
            // Retain the launch policy across a turn. A speculative neighbour does not
            // compete for main-thread time; once it becomes current its exact result is reused.
            val immediate = remember { index == active && chapter.content.length <= 8_192 &&
                chapter.formatting.orEmpty().length <= 4_096 }
            val layout = if (immediate) {
                remember { prepareChapterLayout(chapter, indent, prefetch = true) }
            } else {
                produceState<ReaderChapterLayout?>(null) {
                    value = withContext(Dispatchers.Default) {
                        val job = currentCoroutineContext()
                        prepareChapterLayout(chapter, indent, prefetch = true) { job.ensureActive() }
                    }
                }.value
            }
            if (layout != null) layouts[index] = layout
        }
    }
    return layouts
}

internal class RailBlock(
    val raw: InlineBlock, val offset: Int, val text: String, val heightPx: Int,
)

internal class ContinuousChapter(
    val section: ReaderSection, val opening: ReaderChapterOpening?,
    val blocks: List<RailBlock>, val spans: List<BookTextSpan>,
) {
    // Only mounted LazyColumn rows retain text layouts. Their indexes are chapter-local.
    val mounted = mutableStateMapOf<Int, TextLayoutResult>()
    fun blockAt(offset: Int): Int {
        val match = blocks.binarySearchBy(offset) { it.offset }
        return (if (match >= 0) match else -match - 2).coerceIn(0, blocks.lastIndex.coerceAtLeast(0))
    }
    fun offsetAt(pixel: Int): Int {
        if (pixel < section.top(1) || blocks.isEmpty()) return 0
        val index = (section.rowAt(pixel) - 1).coerceIn(0, blocks.lastIndex)
        val block = blocks[index]
        val text = mounted[index] ?: return block.offset
        return block.offset + text.getLineStart(text.getLineForVerticalPosition(
            (pixel - section.top(index + 1)).toFloat().coerceAtLeast(0f)))
    }
}

internal class ContinuousWindow(
    val chapters: List<ContinuousChapter>, val active: Int, val last: Int,
) {
    val rail = ReaderRail(chapters.map { it.section }, active)
    val current = chapters.first { it.section.chapter == active }
}

/**
 * Preserve the paged reader's existing ranges everywhere except a grapheme cut by
 * a scroll-row boundary. One lazy character iterator per chapter, not per row.
 * Carry any extra units into the next start; offsets remain in the original string.
 */
internal fun readerScrollChunkRanges(
    text: String, maxChars: Int, checkActive: () -> Unit = {},
): Sequence<IntRange> = sequence {
    val stops by lazy(LazyThreadSafetyMode.NONE) { SelectionStops(text) }
    var from = 0
    for (range in paginationChunkRanges(text, maxChars, checkActive)) {
        val end = range.last + 1
        if (end <= from) continue
        val to = if (end == text.length || text[end - 1] == '\n') end
            else stops.scrollBoundary(end, checkActive)
        yield(from until to)
        from = to
    }
}

/**
 * Measure only compact block heights, not a native Paragraph tree for an entire chapter.
 * This keeps existing local/online pixel bookmarks, the chapter slider and TTS on the same
 * axis even when the destination is a lazy row many screens away. Images retain the token's
 * UTF-16 length in text space and the exact rendered height in pixel space.
 */
internal fun buildContinuousChapter(
    index: Int, layout: ReaderChapterLayout, opening: ReaderChapterOpening?,
    width: Int, density: Density, resolver: FontFamily.Resolver, style: TextStyle,
    checkActive: () -> Unit = {},
): ContinuousChapter {
    val blocks = mutableListOf<RailBlock>()
    val content = layout.formatted
    val constraints = Constraints(maxWidth = width.coerceAtLeast(1))
    val heights = LinkedHashMap<String, Int>()
    fun measure(text: String, offset: Int): Int {
        if (layout.spans.isEmpty()) heights[text]?.let { return it }
        val paragraph = Paragraph(
            text = text, style = style, constraints = constraints,
            spanStyles = bookSpanRanges(layout.spans, offset, text.length),
            density = density, fontFamilyResolver = resolver,
        )
        val h = ceil(paragraph.height).toInt().coerceAtLeast(1)
        if (layout.spans.isEmpty() && heights.size < 32) heights[text] = h
        return h
    }
    // Also bound pathological narrow split windows with large accessibility text.
    val rowBudget = with(density) { maxOf(style.lineHeight.toPx(), style.fontSize.toPx() * 1.5f) }
    val blockSize = if (rowBudget.isFinite() && rowBudget > 0) (100_000f / rowBudget).toInt().coerceIn(128, 1_280)
        else 1_280
    for (range in readerScrollChunkRanges(content, blockSize, checkActive)) {
        val input = content.substring(range.first, range.last + 1)
        val parts = NovelInlineImages.splitIntoBlocks(input, width.toFloat(), Float.MAX_VALUE, density.density)
        var offset = range.first
        for ((part, block) in parts.withIndex()) {
            checkActive()
            val end = offset + block.raw.length
            // A newline used as a lazy boundary must advance ONE line, not append an
            // extra empty Text line. Keep the original newline in offsets and raw content.
            val text = if (block is InlineBlock.Text) {
                if (part == parts.lastIndex && end < content.length && block.text.endsWith('\n'))
                    block.text.dropLast(1).removeSuffix("\r") else block.text
            } else ""
            val height = when (block) {
                is InlineBlock.Image -> block.heightPx.roundToInt().coerceIn(1, 120_000)
                is InlineBlock.Text -> measure(text, offset)
            }
            blocks += RailBlock(block, offset, text, height)
            offset = end
        }
    }
    val rows = IntArray(blocks.size + 2)
    rows[0] = with(density) { DesignTokens.SpaceLg.roundToPx() } + (opening?.reservePx ?: 0)
    for (i in blocks.indices) rows[i + 1] = blocks[i].heightPx
    rows[rows.lastIndex] = with(density) { 56.dp.roundToPx() }
    return ContinuousChapter(ReaderSection(index, rows), opening, blocks, layout.spans)
}

@Composable
internal fun rememberContinuousWindow(
    chapters: List<Chapter>, prepared: Map<Int, ReaderChapterLayout>, active: Int,
    width: Int, height: Int, style: TextStyle, ink: Color, writing: String,
): ContinuousWindow? {
    val density = LocalDensity.current
    val resolver = LocalFontFamilyResolver.current
    val slots = mutableListOf<ContinuousChapter>()
    val eligible = prepared.filter { (index, layout) ->
        val mode = chapters[index].writingMode
        index == active || (layout.formatted.isNotBlank() &&
            (writing != "auto" || mode != "vertical-rl" && mode != "vertical-lr"))
    }
    for ((index, layout) in eligible) {
        val chapter = chapters[index]
        key(index) {
            val opening = rememberChapterOpening(chapter.title, index + 1, width, height, style, ink, scrolling = true)
            val entry = key(layout, opening, width, density, resolver, style) {
                // Typical short chapters are immediately addressable, even on the first
                // frame. A long chapter's measurement is cancellable and never runs on main.
                val immediate = remember {
                    index == active && layout.formatted.length <= 3_072 && layout.spans.size < 48 &&
                        !NovelInlineImages.hasImages(layout.formatted)
                }
                if (immediate) {
                    remember { buildContinuousChapter(index, layout, opening, width, density, resolver, style) }
                } else {
                    produceState<ContinuousChapter?>(null) {
                        value = withContext(Dispatchers.Default) {
                            val job = currentCoroutineContext()
                            buildContinuousChapter(index, layout, opening, width, density, resolver, style) {
                                job.ensureActive()
                            }
                        }
                    }.value
                }
            }
            if (entry != null) slots += entry
        }
    }
    if (slots.none { it.section.chapter == active }) return null
    return remember(slots, active, chapters.lastIndex) { ContinuousWindow(slots, active, chapters.lastIndex) }
}

@Composable
internal fun rememberRailMarks(
    window: ContinuousWindow, chapters: List<Chapter>,
    layouts: Map<Int, ReaderChapterLayout>, highlights: List<Highlight>,
): Map<Int, List<ReaderMark>> = remember(window, chapters, layouts, highlights) {
    window.chapters.associate { entry ->
        val index = entry.section.chapter
        val chapter = chapters[index]
        val coordinates = layouts.getValue(index).coordinates
        index to highlights.asSequence().filter { it.chapterIndex == index }
            .mapNotNull { it.toReaderMark(chapter.content, coordinates) }.toList()
    }
}
