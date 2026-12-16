@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.example.ui

import com.example.ui.reader.ReaderSpread
import com.example.ui.reader.ReaderLeaves
import com.example.ui.reader.readerColumnPadding
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.animation.*
import androidx.compose.foundation.Image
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.example.data.*
import com.example.data.BookTextSpan
import com.example.ui.reader.NovelInlineImage
import com.example.ui.reader.NovelPaper
import com.example.ui.reader.novelPaper
import com.example.ui.reader.ReaderChapterOpening
import com.example.ui.reader.ChapterOpeningHeader
import com.example.ui.reader.NovelInlineImages
import com.example.ui.reader.ReaderMark
import com.example.ui.reader.ReaderTextSelection
import com.example.ui.reader.addBookSpans
import com.example.ui.reader.addListeningHighlight
import com.example.ui.reader.addReaderMarks
import com.example.ui.reader.readerTextLongPress
import com.example.ui.reader.illustrationHold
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
    facingText: String? = null

) {
    // Both leaves belong to a single hit-test generation. The right leaf must not evict the
    // left leaf's inline images; precomposed turn previews still register nothing.
    val hitKey: Any = if (spread != null && registerImageHit) {
        remember(pageIndex, pageText, facingText, pageOffset) { Any() }
    } else pageText
    if (registerImageHit) NovelInlineImages.ImageHitRegistry.setActivePage(hitKey)
    ReaderLeaves(spread, bodyStyle.color) { side ->
        val leafText = if (side == 0) pageText else facingText ?: return@ReaderLeaves
        val leafIndex = pageIndex + side
        val leafOffset = if (side == 0) pageOffset else pageOffset + pageText.length
        BoxWithConstraints(Modifier.fillMaxSize().novelPaper(paper)) {
            val sidePadding = if (spread == null) readerColumnPadding(maxWidth, marginHorizontal.dp) else marginHorizontal.dp
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = sidePadding, vertical = PAGE_VERTICAL_PADDING_DP.dp)
            ) {
                val firstPageOpening = opening?.takeIf { leafIndex == 0 }
                if (firstPageOpening != null) ChapterOpeningHeader(firstPageOpening)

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
                        var blockOffset = leafOffset
                        // The first full-height illustration must fit *below* the title as well.
                        val imageLimit = (maxImageHeightPx - (firstPageOpening?.reservePx ?: 0)).coerceAtLeast(1f)
                        remember(leafText, contentWidthPx, imageLimit, blockDensity.density) {
                            NovelInlineImages.splitIntoBlocks(leafText, contentWidthPx, imageLimit, blockDensity.density)
                        }.forEachIndexed { blockIndex, block ->
                            val offset = blockOffset
                            blockOffset += block.raw.length
                            when (block) {
                                is com.example.ui.reader.NovelInlineImages.InlineBlock.Image -> {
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
                                                .height(with(blockDensity) { block.heightPx.toDp() })
                                                .clipToBounds()
                                                .illustrationHold(block.path) { onImageClick(block.path) }
                                                .onGloballyPositioned { coords ->
                                                    NovelInlineImages.ImageHitRegistry.register(
                                                        regId, block.path, coords.boundsInWindow(), hitKey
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
    }

}
