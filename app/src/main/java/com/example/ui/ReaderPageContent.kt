@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.example.ui

import com.example.ui.reader.ReaderSpread
import com.example.ui.reader.ReaderLeaves
import com.example.ui.reader.readerColumnPadding
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.getTextLayoutResult
import androidx.compose.ui.semantics.semantics
import com.example.ui.reader.ReaderSelectionSurface
import com.example.ui.reader.readerParagraphBlocks
import com.example.ui.reader.readerParagraphStyle
import com.example.ui.reader.readerParagraphText
import com.example.ui.reader.readerQuoteRule
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import com.example.data.BookTextSpan
import com.example.ui.reader.NovelInlineImage
import com.example.ui.reader.NovelPaper
import com.example.ui.reader.PaperSpineSide
import com.example.ui.reader.novelPaper
import com.example.ui.reader.ReaderChapterOpening
import com.example.ui.reader.ChapterOpeningHeader
import com.example.ui.reader.NovelInlineImages
import com.example.ui.reader.ReaderMark
import com.example.ui.reader.ReaderTextSelection
import com.example.ui.reader.listeningHighlight
import com.example.ui.reader.readerTextLongPress
import com.example.ui.reader.illustrationHold
import com.example.ui.reader.ParagraphBadgeOverlay
import com.example.ui.reader.ReaderCommentOverlay
import com.example.ui.reader.addCommunityHighlights

/** 与章节排版及后台朗读共用同一个规范化器。 */

internal fun formatForReader(text: String, firstLineIndent: Boolean): String =
    com.example.data.formatNovelReadingText(text, firstLineIndent)

/** 把超大章节切成不超过 maxChars 的文本块（优先在换行处切），保持滚动位置语义不变。 */

internal fun chunkForScroll(
    content: String, maxChars: Int = 40_000, cancellationCheck: () -> Unit = {},
): List<String> {
    require(maxChars > 0)
    if (content.length <= maxChars) return listOf(content)
    // All following offsets are UTF-16 offsets in the original formatted content.
    // Dropping a newline here shifted highlights and TTS by one for every boundary.
    return paginationChunkRanges(content, maxChars, cancellationCheck)
        .map { content.substring(it.first, it.last + 1) }.toList()
}

@Composable
internal fun RenderSinglePage(
    pageIndex: Int,
    pageText: String,
    opening: ReaderChapterOpening?,
    paper: NovelPaper,
    contentWidthPx: Float,
    maxImageHeightPx: Float,
    onImageClick: (String) -> Unit,
    bodyStyle: TextStyle,
    marginHorizontal: Int,
    // 是否把本页插图注册进命中表（仅当前页；next/prev/scrubber 层不注册，
    // 否则 PageCurl 同屏叠放的多层会互相干扰，点击打开前面某层的图）
    registerImageHit: Boolean = false,
    // 本页插图是否可点击（仅当前页；PageCurl 把 prev 页组合在最顶层，其
    // clickable 会拦截所有点击 —— 非当前层必须禁用让触摸穿透）
    interactive: Boolean = true,
    highlightQuery: String? = null,
    highlightStyle: SpanStyle? = null,
    spokenParagraph: com.example.data.SpokenParagraph? = null,
    pageOffset: Int = 0,
    bookSpans: List<BookTextSpan> = emptyList(),
    marks: List<ReaderMark> = emptyList(),
    onSelect: ((ReaderTextSelection) -> Unit)? = null,
    spokenColor: Color = Color.Transparent,
    spread: ReaderSpread? = null,
    facingText: String? = null,
    pages: List<String>? = null,
    comments: ReaderCommentOverlay? = null,
    spokenSentence: com.example.data.SpokenParagraph? = null,
    spokenPlaying: Boolean = true,
) {
    // Both leaves belong to a single hit-test generation. The right leaf must not evict the
    // left leaf's inline images; precomposed turn previews still register nothing.
    val measured = pages as? ReaderPages
    val hitKey: Any = if (spread != null && registerImageHit) {
        remember(pageIndex, pageText, facingText, pageOffset) { Any() }
    } else pageText
    if (registerImageHit) NovelInlineImages.ImageHitRegistry.setActivePage(hitKey)
    val registerBadgeHit = registerImageHit && interactive
    val badgeKey = remember(hitKey, comments?.chapter, measured) { Any() }
    if (registerBadgeHit && comments != null) {
        SideEffect { comments.hits.activate(badgeKey) }
        DisposableEffect(comments.hits, badgeKey) { onDispose { comments.hits.deactivate(badgeKey) } }
    }
    ReaderLeaves(spread, bodyStyle.color) { side ->
        val leafText = if (side == 0) pageText else facingText ?: return@ReaderLeaves
        val leafIndex = pageIndex + side
        val leafOffset = if (side == 0) pageOffset else pageOffset + pageText.length
        val selectionSurface = remember(leafIndex, leafText, leafOffset) {
            ReaderSelectionSurface(leafText, leafOffset)
        }
        val spineSide = when {
            spread != null && spread.paired -> if (side == 0) PaperSpineSide.Right else PaperSpineSide.Left
            else -> PaperSpineSide.Auto
        }
        BoxWithConstraints(Modifier.fillMaxSize().novelPaper(paper, spineSide = spineSide, bleedSeed = leafIndex)) {
            val sidePadding = if (spread == null) readerColumnPadding(maxWidth, marginHorizontal.dp) else marginHorizontal.dp
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = sidePadding, vertical = (measured?.marginVertical ?: 16).dp)
            ) {
                val firstPageOpening = opening?.takeIf { leafIndex == 0 }
                if (firstPageOpening != null) ChapterOpeningHeader(firstPageOpening)

                val pageClip = if (comments?.showBadges == true && comments.comments?.bundle?.paragraphs?.isNotEmpty() == true) {
                    Modifier.drawWithContent {
                        val gutter = sidePadding.toPx()
                        clipRect(left = -gutter, right = size.width + gutter) { this@drawWithContent.drawContent() }
                    }
                } else Modifier.clipToBounds()
                Box(modifier = Modifier.weight(1f).fillMaxWidth().then(pageClip)) {
                    val blockDensity = LocalDensity.current
                    val slice = measured?.slices?.getOrNull(leafIndex)?.takeIf { it.text == leafText }
                    val blocks = slice?.blocks ?: remember(leafText, leafOffset, contentWidthPx, maxImageHeightPx) {
                        // Initial tiny/unmeasured windows and illustration previews may have no page list.
                        val limit = (maxImageHeightPx - (firstPageOpening?.reservePx ?: 0)).coerceAtLeast(1f)
                        readerParagraphBlocks(leafText, leafOffset, contentWidthPx, limit, blockDensity.density)
                            .map { part -> ReaderPageBlock(part.text, part.offset, part.image, 0,
                                part.image?.heightPx?.toInt()?.coerceAtLeast(1) ?: 0, 0, 0, part.text.length) }
                    }
                    // Accessibility sees exactly the visible leaf, never the carried prefix or
                    // suffix of a split paragraph. Image buttons keep their own actions.
                    val textOnly = blocks.all { it.image == null }
                    val layouts = remember(blocks) { arrayOfNulls<TextLayoutResult>(blocks.size) }
                    val semantics = if (textOnly) Modifier.semantics {
                        text = AnnotatedString(leafText)
                        getTextLayoutResult { out ->
                            layouts.filterNotNullTo(out)
                            out.isNotEmpty()
                        }
                    } else Modifier
                    Column(Modifier.fillMaxWidth().then(semantics)) {
                        blocks.forEachIndexed { blockIndex, window ->
                            if (window.beforePx > 0) Spacer(Modifier.height(with(blockDensity) { window.beforePx.toDp() }))
                            val block = window.image
                            if (block != null) {
                                if (registerImageHit) {
                                    // 注册真实屏幕矩形：翻页手势宿主按位置命中插图（点击打开全屏而非翻页）。
                                    // id 用稳定随机串 —— 同一张图在正文多处引用/多层叠放时互不覆盖
                                    val regId = remember(hitKey, leafIndex, blockIndex) {
                                        "img_${blockIndex}_${java.util.UUID.randomUUID()}"
                                    }
                                    androidx.compose.runtime.DisposableEffect(regId) {
                                        onDispose { NovelInlineImages.ImageHitRegistry.unregister(regId) }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(with(blockDensity) { window.heightPx.toDp() })
                                            .clipToBounds()
                                            .illustrationHold(block.path) { onImageClick(block.path) }
                                            .onGloballyPositioned { coords ->
                                                NovelInlineImages.ImageHitRegistry.register(
                                                    regId, block.path, coords.boundsInWindow(), hitKey
                                                )
                                            }
                                    ) {
                                        // The page-turn host owns current-page image taps.
                                        NovelInlineImage(path = block.path, onTap = { onImageClick(block.path) }, enabled = false)
                                    }
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(with(blockDensity) { window.heightPx.toDp() })
                                            .clipToBounds()
                                    ) {
                                        NovelInlineImage(path = block.path, onTap = { onImageClick(block.path) }, enabled = interactive)
                                    }
                                }
                            } else {
                                val offset = window.offset
                                val text = window.text
                                val paragraphStyle = readerParagraphStyle(bodyStyle, bookSpans, offset, text.length)
                                var selectionLayout by remember(text, offset) { mutableStateOf<TextLayoutResult?>(null) }
                                val ranges = remember(comments?.comments, offset, text.length) {
                                    comments?.ranges(offset, text.length).orEmpty()
                                }
                                val badge = remember(comments?.comments, comments?.showBadges, offset, text.length, window.endChar) {
                                    if (window.endChar == text.length) comments?.badges(offset, text.length)?.lastOrNull()
                                        ?.takeIf { it.endChar == window.endChar }
                                    else null
                                }
                                val annotated = remember(text, offset, bookSpans,
                                    highlightQuery, highlightStyle, paragraphStyle, measured?.cjkLatinAutoSpace, ranges, bodyStyle.color) {
                                    buildAnnotatedString {
                                        append(readerParagraphText(text, paragraphStyle, bookSpans, offset,
                                            measured?.cjkLatinAutoSpace ?: true))
                                        addCommunityHighlights(ranges, bodyStyle.color)
                                        if (!highlightQuery.isNullOrBlank() && highlightStyle != null) {
                                            var at = text.indexOf(highlightQuery, ignoreCase = true)
                                            while (at >= 0) {
                                                addStyle(highlightStyle, at, at + highlightQuery.length)
                                                at = text.indexOf(highlightQuery, at + highlightQuery.length, ignoreCase = true)
                                            }
                                        }
                                    }
                                }
                                // Measure the *original* paragraph and move it behind a clipped
                                // viewport. Android keeps the same suffix, hyphenation, line
                                // balancing and justification. No anchor glyph enters selection.
                                Box(Modifier.fillMaxWidth()) {
                                    Box(Modifier.fillMaxWidth().clipToBounds().layout { measurable, constraints ->
                                        val child = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                                        val h = if (window.heightPx > 0) window.heightPx else child.height
                                        layout(child.width, h.coerceAtMost(constraints.maxHeight)) {
                                            child.place(0, -window.topPx)
                                        }
                                    }) {
                                        BasicText(
                                            text = annotated, style = paragraphStyle,
                                            onTextLayout = { result ->
                                                selectionLayout = result
                                                layouts[blockIndex] = result
                                            },
                                            modifier = Modifier.fillMaxWidth().clearAndSetSemantics {
                                                if (!textOnly) this.text = AnnotatedString(
                                                    text.substring(window.firstChar, window.endChar))
                                            }.readerQuoteRule(bookSpans, offset, text.length, bodyStyle.color)
                                                .listeningHighlight(spokenParagraph, offset, text.length, spokenColor,
                                                    sentence = spokenSentence, playing = spokenPlaying) { selectionLayout }
                                                .readerTextLongPress(text, offset, { selectionLayout },
                                                    selectionSurface, marks, onSelect)
                                        )
                                    }
                                    val layout = if (badge != null) selectionLayout else null
                                    if (badge != null && layout != null && comments != null) {
                                        // matchParentSize keeps the capsule out of the paragraph measurement.
                                        Box(Modifier.matchParentSize()) {
                                            ParagraphBadgeOverlay(badge, layout, window.topPx, sidePadding,
                                                bodyStyle.color, paper.base, badgeKey, comments, registerBadgeHit)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
