@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.example.ui

import androidx.compose.animation.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.Paragraph
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
import com.example.data.*
import com.example.data.BookTextSpan
import com.example.ui.reader.NovelInlineImage
import com.example.ui.reader.NovelInlineImages
import com.example.ui.reader.ReaderMark
import com.example.ui.reader.ReaderTextSelection
import com.example.ui.reader.addBookSpans
import com.example.ui.reader.addListeningHighlight
import com.example.ui.reader.addReaderMarks
import com.example.ui.reader.readerTextLongPress
import java.util.*

/** 首行缩进格式化（与旧逻辑一致）。 */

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

/**
 * Measures how much vertical space the chapter title occupies on the first page so the
 * pagination and RenderSinglePage agree on the same first-page height. Returns 0 when
 * there is no title, and is capped so a very long title can never starve the body text.
 */

internal fun measureTitleReservePx(
    title: String?,
    widthPx: Int,
    maxHeightPx: Int,
    titleStyle: TextStyle,
    density: androidx.compose.ui.unit.Density,
    fontFamilyResolver: androidx.compose.ui.text.font.FontFamily.Resolver

): Int {
    if (title.isNullOrEmpty() || widthPx <= 0) return 0
    val fontSizePx = with(density) { titleStyle.fontSize.toPx() }.coerceAtLeast(8f)
    val lineHeightPx = with(density) { titleStyle.lineHeight.toPx() }.coerceAtLeast(fontSizePx * 1.2f)
    val style = titleStyle.copy(
        fontSize = TextUnit(fontSizePx, TextUnitType.Sp),
        lineHeight = TextUnit(lineHeightPx, TextUnitType.Sp)
    )
    val paragraph = Paragraph(
        text = title,
        style = style,
        constraints = Constraints(maxWidth = widthPx),
        density = density,
        fontFamilyResolver = fontFamilyResolver
    )
    val titleHeight = if (paragraph.lineCount == 0) {
        lineHeightPx
    } else {
        paragraph.getLineBottom(paragraph.lineCount - 1) - paragraph.getLineTop(0)
    }.toInt()
    val blockPaddingPx = with(density) { TITLE_BLOCK_PADDING_DP.dp.toPx().toInt() }
    return (titleHeight + blockPaddingPx).coerceIn(0, (maxHeightPx * 0.4f).toInt().coerceAtLeast(60))

}

@Composable

internal fun RenderSinglePage(
    pageIndex: Int,
    pageText: String,
    chapterTitle: String?,
    bgColor: Color,
    contentWidthPx: Float,
    maxImageHeightPx: Float,
    onImageClick: (String) -> Unit,
    textColor: Color,
    bodyStyle: TextStyle,
    titleStyle: TextStyle,
    titleReservePx: Int,
    marginHorizontal: Int,
    showBars: Boolean,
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
    spokenColor: Color = Color.Transparent

) {
    // 本页成为"当前页"时更新命中表的页标识：翻页后残留矩形（引擎保留的旧层）
    // 自动失效 —— 修复"图片下一页相同位置点击仍打开前面那张图"
    if (registerImageHit) {
        NovelInlineImages.ImageHitRegistry.setActivePage(pageText)
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
            .padding(horizontal = marginHorizontal.dp, vertical = PAGE_VERTICAL_PADDING_DP.dp)
    ) {
        if (pageIndex == 0 && !chapterTitle.isNullOrEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(with(LocalDensity.current) { titleReservePx.toDp() })
                    .clipToBounds()
            ) {
                Text(
                    text = chapterTitle,
                    style = titleStyle,
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds()
                )
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            // 块驱动渲染：文本块用 BasicText（含搜索高亮标注），图片块按长宽高
            // 独立占空间（宽=内容宽、高=按长宽比收敛）—— 不再走文本流内联占位，
            // 彻底避开占位失效导致的叠绘 / novel_img_N 字面 / 点击命中错位
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .padding(bottom = PAGE_TEXT_BOTTOM_PADDING_DP.dp)
                    .clipToBounds()
            ) {
                val blockDensity = LocalDensity.current
                fun annotatedBlock(text: String, offset: Int) = buildAnnotatedString {
                    append(text)
                    addBookSpans(bookSpans, offset, text.length)
                    addReaderMarks(marks, offset, text.length)
                    spokenParagraph?.let { addListeningHighlight(it, offset, text.length, spokenColor) }
                    if (!highlightQuery.isNullOrBlank() && highlightStyle != null) {
                        var at = text.indexOf(highlightQuery, ignoreCase = true)
                        while (at >= 0) {
                            addStyle(highlightStyle, at, at + highlightQuery.length)
                            at = text.indexOf(highlightQuery, at + highlightQuery.length, ignoreCase = true)
                        }
                    }
                }
                var blockOffset = pageOffset
        remember(pageText, contentWidthPx, maxImageHeightPx, blockDensity.density) {
            NovelInlineImages.splitIntoBlocks(pageText, contentWidthPx, maxImageHeightPx, blockDensity.density)
        }.forEachIndexed { blockIndex, block ->
                    val offset = blockOffset
                    blockOffset += block.raw.length
                    when (block) {
                        is com.example.ui.reader.NovelInlineImages.InlineBlock.Image -> {
                            if (registerImageHit) {
                                // 注册真实屏幕矩形：翻页手势宿主按位置命中插图（点击打开全屏而非翻页）。
                                // id 用稳定随机串 —— 同一张图在正文多处引用/多层叠放时互不覆盖
                                val regId = remember(pageText, blockIndex) {
                                    "img_${blockIndex}_${java.util.UUID.randomUUID()}"
                                }
                                androidx.compose.runtime.DisposableEffect(regId) {
                                    onDispose { NovelInlineImages.ImageHitRegistry.unregister(regId) }
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(with(blockDensity) { block.heightPx.toDp() })
                                        .clipToBounds()
                                        .onGloballyPositioned { coords ->
                                            NovelInlineImages.ImageHitRegistry.register(
                                                regId, block.path, coords.boundsInWindow(), pageText
                                            )
                                        }
                                ) {
                                    NovelInlineImage(path = block.path, onTap = { onImageClick(block.path) }, enabled = interactive)
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(with(blockDensity) { block.heightPx.toDp() })
                                        .clipToBounds()
                                ) {
                                    NovelInlineImage(path = block.path, onTap = { onImageClick(block.path) }, enabled = interactive)
                                }
                            }
                        }
                        is com.example.ui.reader.NovelInlineImages.InlineBlock.Text -> {
                            var selectionLayout by remember(block.text) { mutableStateOf<TextLayoutResult?>(null) }
                            BasicText(
                        text = remember(block.text, offset, bookSpans, marks, spokenParagraph, spokenColor, highlightQuery, highlightStyle) {
                            annotatedBlock(block.text, offset)
                        },
                                style = bodyStyle,
                                onTextLayout = if (onSelect == null) null else { result: TextLayoutResult -> selectionLayout = result },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .readerTextLongPress(block.text, offset, { selectionLayout }, onSelect)
                                    .clipToBounds()
                            )
                        }
                    }
                }
            }
        }
    }

}
