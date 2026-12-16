package com.example.ui.reader

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.BookTextSpan
import com.example.i18n.readerStringResource
import com.example.i18n.tr
import com.example.ui.RenderSinglePage
import com.example.ui.design.DesignTokens
import com.example.ui.feedback.LocalReduceMotion
import kotlinx.coroutines.delay

/**
 * Immutable values only: no cached composition, ImageView, coroutine or Activity. In
 * particular, retaining a screen lambda here would read the NEW chapter's mutable state.
 */
internal class ReaderPaintFrame(
    val index: Int, val total: Int, val title: String,
    val page: Int, val count: Int, val text: String, val pageOffset: Int,
    val opening: ReaderChapterOpening?, val window: ContinuousWindow?,
    val spans: List<BookTextSpan>, val marks: Map<Int, List<ReaderMark>>,
    val textWidth: Int, val textHeight: Int, val bodyStyle: TextStyle,
    val margin: Int, val ink: Color, val paper: NovelPaper, val folio: Boolean,
    val localProgress: Float,
    val spread: ReaderSpread? = null,
    val facingText: String? = null,
    val pages: List<String>? = null,
)

@Composable
internal fun RetainedReaderPage(frame: ReaderPaintFrame, scroll: ContinuousScrollState) = with(frame) {
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val edge = if (spread?.paired == true) margin.dp else readerColumnPadding(maxWidth, margin.dp)
        Column(Modifier.fillMaxSize()) {
            if (folio) {
                Row(Modifier.fillMaxWidth().padding(horizontal = edge, vertical = DesignTokens.SpaceCompact)) {
                    BasicText(title, modifier = Modifier.weight(1f).padding(end = 8.dp),
                        style = TextStyle(fontSize = DesignTokens.TypeMicro, color = ink.copy(alpha = .64f)),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    ReaderMinuteClock(ink)
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                if (window != null) {
                    ContinuousNovelBody(
                        window, scroll, null, margin, bodyStyle, ink, marks,
                        spoken = null, spokenColor = Color.Transparent, searchBlock = -1, query = null,
                        searchStyle = SpanStyle(), onChapter = null, onImage = null, onSelect = null,
                        modifier = Modifier.fillMaxSize(),
                        textLane = spread, paper = paper,
                    )
                } else {
                    RenderSinglePage(
                        pageIndex = page, pageText = text, opening = opening, paper = paper,
                        contentWidthPx = textWidth.toFloat(), maxImageHeightPx = textHeight.toFloat(),
                        onImageClick = {}, bodyStyle = bodyStyle, marginHorizontal = margin,
                        interactive = false, pageOffset = pageOffset, bookSpans = spans, marks = marks[index].orEmpty(),
                        spread = spread, facingText = facingText, pages = pages,
                    )
                }
            }
            if (folio) {
                val label = if (window != null)
                    readerStringResource(R.string.reader_chapter_progress, index + 1, total)
                else readerStringResource(R.string.reader_page_progress, page + 1, count, index + 1, total)
                ReaderFolio(label = label, ink = ink, modifier = Modifier.fillMaxWidth().padding(horizontal = edge),
                    progress = { bookReadFraction(index, total, if (window == null) localProgress
                        else scroll.value.toFloat() / scroll.maxValue.coerceAtLeast(1)) })
            }
        }
    }
}

/** Stable initial load and failed transfer are separate from a fast, cached turn. */
@Composable
internal fun DelayedChapterProgress(target: Int, tint: Color) {
    var visible by remember(target) { mutableStateOf(false) }
    LaunchedEffect(target) {
        delay(READER_HANDOFF_DELAY_MILLIS)
        visible = true
    }
    if (!visible) return
    val loading = tr("正在加载章节")
    val modifier = Modifier.fillMaxWidth().statusBarsPadding().height(2.dp)
        .semantics { contentDescription = loading }
    if (LocalReduceMotion.current) {
        LinearProgressIndicator(progress = { .45f }, modifier = modifier,
            color = tint, trackColor = tint.copy(alpha = .12f))
    } else {
        LinearProgressIndicator(modifier = modifier, color = tint, trackColor = tint.copy(alpha = .12f))
    }
}
