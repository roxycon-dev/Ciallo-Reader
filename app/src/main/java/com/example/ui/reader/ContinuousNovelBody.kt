package com.example.ui.reader

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import com.example.data.BookTextStyle
import com.example.data.spansIn
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.verticalScrollAxisRange
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.SpokenParagraph
import com.example.i18n.tr
import com.example.ui.components.paperOverscroll
import com.example.ui.design.DesignTokens
import com.example.ui.theme.AppFonts

@Composable
internal fun ContinuousNovelBody(
    window: ContinuousWindow, scroll: ContinuousScrollState, restored: Int?,
    margin: Int, body: TextStyle, ink: Color, marks: Map<Int, List<ReaderMark>>,
    spoken: SpokenParagraph?, spokenColor: Color, searchBlock: Int, query: String?,
    searchStyle: SpanStyle, onChapter: ((Int) -> Unit)?,
    onImage: ((String) -> Unit)?, onSelect: ((ReaderTextSelection) -> Unit)?,
    modifier: Modifier = Modifier,
    textLane: ReaderSpread? = null,
    paper: NovelPaper? = null,
    comments: Map<Int, ReaderCommentOverlay> = emptyMap(),
    badgeKey: Any = Unit,
    commentFooter: (@Composable (Int) -> Unit)? = null,
    spokenSentence: SpokenParagraph? = null,
    spokenPlaying: Boolean = true,
) {
    val active = window.active
    val rail = window.rail
    val interactive = onChapter != null
    val hits = comments[active]?.hits
    if (interactive && hits != null) {
        SideEffect { hits.activate(badgeKey) }
        DisposableEffect(hits, badgeKey) { onDispose { hits.deactivate(badgeKey) } }
    }
    if (interactive) {
        SideEffect { scroll.bind(rail, restored, window.current) }
        val move by rememberUpdatedState(onChapter)
        LaunchedEffect(scroll, rail) {
            snapshotFlow { scroll.visibleKey() to scroll.list.layoutInfo.totalItemsCount }
                .collect {
                    val owner = scroll.loadedChapter() ?: return@collect
                    if (owner != active && rail.sections.any { it.chapter == owner }) {
                        scroll.markCrossing(owner)
                        move?.invoke(owner)
                    }
                }
        }
    }
    val density = LocalDensity.current
    val paperModifier = if (paper != null) {
        Modifier.novelPaper(paper, spineSide = PaperSpineSide.Auto, scrollOffsetY = { scroll.value.toFloat() })
    } else Modifier
    BoxWithConstraints(modifier.then(paperModifier)) {
        val viewport = constraints.maxHeight
        val ltr = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Ltr
        val padding = if (textLane == null) PaddingValues(horizontal = readerColumnPadding(maxWidth, margin.dp))
        else with(density) {
            // Coordinates from the physical hinge are not layout-direction relative.
            val left = (textLane.leftEnd - textLane.leafWidth).coerceAtLeast(0).toDp() + margin.dp
            val right = (constraints.maxWidth - textLane.leftEnd).coerceAtLeast(0).toDp() + margin.dp
            PaddingValues(start = if (ltr) left else right, end = if (ltr) right else left)
        }
        LazyColumn(
            state = scroll.list, userScrollEnabled = interactive,
            modifier = Modifier.fillMaxSize()
                .semantics {
                    // TalkBack and the progress HUD retain the old chapter-local pixel axis.
                    verticalScrollAxisRange = ScrollAxisRange(
                        value = { scroll.value.toFloat() }, maxValue = { scroll.maxValue.toFloat() })
                }
                .paperOverscroll(enabled = interactive, allowStart = active == 0, allowEnd = active == window.last),
            contentPadding = padding,
        ) {
            for (chapter in window.chapters) {
                val section = chapter.section
                val id = section.chapter
                val focused = id == active
                val chapterComments = comments[id]
                item(key = section.key(0), contentType = "opening") {
                    Column(Modifier.fillMaxWidth().padding(top = chapter.marginVertical.dp)) {
                        chapter.opening?.let { ChapterOpeningHeader(it) }
                    }
                }
                items(
                    count = chapter.blocks.size,
                    key = { section.key(it + 1) },
                    contentType = { if (chapter.blocks[it].raw is NovelInlineImages.InlineBlock.Text) "text" else "image" },
                ) { index ->
                    val item = chapter.blocks[index]
                    val spacing = with(density) { item.afterPx.toDp() }
                    when (val block = item.raw) {
                        is NovelInlineImages.InlineBlock.Image -> {
                            Box(Modifier.fillMaxWidth().padding(bottom = spacing)
                                .height(with(density) { (item.heightPx - item.afterPx).toDp() }).clipToBounds()) {
                                NovelInlineImage(path = block.path,
                                    onTap = { onImage?.invoke(block.path) }, enabled = interactive)
                            }
                        }
                        is NovelInlineImages.InlineBlock.Text -> {
                            val ranges = remember(chapterComments?.comments, item.offset, item.text) {
                                chapterComments?.ranges(item.offset, item.text.length).orEmpty()
                            }
                            val badges = remember(chapterComments?.comments, chapterComments?.showBadges, item.offset, item.text) {
                                chapterComments?.badges(item.offset, item.text.length).orEmpty()
                            }
                            val annotated = rememberScrollBlockText(
                                text = item.text, offset = item.offset,
                                spans = chapter.spans, marks = marks[id].orEmpty(),
                                spoken = null, spokenColor = Color.Unspecified,
                                query = if (focused && index == searchBlock) query else null,
                                searchStyle = searchStyle, body = body, gap = chapter.gap, autoSpace = chapter.autoSpace,
                                commentRanges = ranges,
                            )
                            DisposableEffect(chapter, index) {
                                onDispose { chapter.mounted.remove(index) }
                            }
                            Box(Modifier.fillMaxWidth()) {
                                BasicText(
                                    text = annotated, style = body,
                                    onTextLayout = { chapter.mounted[index] = it },
                                    modifier = Modifier.fillMaxWidth().padding(bottom = spacing)
                                        .scrollQuoteRules(chapter, index, body.color)
                                        .listeningHighlight(spoken.takeIf { focused }, item.offset, item.text.length, spokenColor,
                                            sentence = spokenSentence.takeIf { focused }, playing = spokenPlaying) {
                                            chapter.mounted[index]
                                        }
                                        .readerTextLongPress(
                                            item.text, item.offset, { chapter.mounted[index] },
                                            chapter.selectionSurface, marks[id].orEmpty(),
                                            onSelect?.let { select ->
                                                { selected -> select(selected.copy(sourceChapter = id)) }
                                            },
                                        ),
                                )
                                val layout = if (badges.isNotEmpty()) chapter.mounted[index] else null
                                if (layout != null && chapterComments != null && paper != null) {
                                    Box(Modifier.matchParentSize()) {
                                        val direction = androidx.compose.ui.unit.LayoutDirection.Ltr
                                        val gutter = minOf(padding.calculateLeftPadding(direction),
                                            padding.calculateRightPadding(direction))
                                        for (badge in badges) key(badge.target) {
                                            ParagraphBadgeOverlay(badge, layout, 0, gutter, ink, paper.base,
                                                badgeKey, chapterComments, interactive)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                item(key = section.key(section.rows - 1), contentType = "divider") {
                    if (interactive && commentFooter != null) commentFooter(id)
                    else ChapterRibbon(id == window.last, ink)
                }
            }
            // Permit the last, very short chapter to reach the viewport top. Without this,
            // the preceding chapter would own the bookmark even at the end of the book.
            val tail = rail.sections.last()
            if (tail.height < viewport && rail.sections.size > 1) {
                item(key = "bottom-inset", contentType = "inset") {
                    Spacer(Modifier.height(with(density) { (viewport - tail.height).toDp() }))
                }
            }
        }
    }
}

@Composable
private fun ChapterRibbon(final: Boolean, ink: Color) {
    val tint = ink.copy(alpha = .52f)
    Box(
        Modifier.fillMaxWidth().height(56.dp).drawBehind {
            val half = minOf(size.width * .26f, 82.dp.toPx())
            val gap = if (final) minOf(34.dp.toPx(), half) else 9.dp.toPx()
            val center = Offset(size.width / 2, size.height / 2)
            drawLine(tint, center - Offset(half, 0f), center - Offset(gap, 0f), .75.dp.toPx())
            drawLine(tint, center + Offset(gap, 0f), center + Offset(half, 0f), .75.dp.toPx())
            if (!final) rotate(45f, center) {
                val d = 2.2.dp.toPx()
                drawRect(tint, center - Offset(d, d), Size(2 * d, 2 * d))
            }
        }, contentAlignment = Alignment.Center,
    ) {
        if (final) BasicText(tr("全书完"),
            style = TextStyle(fontFamily = AppFonts.Serif, fontSize = 11.sp, color = tint))
    }
}

private fun Modifier.scrollQuoteRules(chapter: ContinuousChapter, index: Int, color: Color): Modifier {
    if (chapter.spans.isEmpty() || color == Color.Unspecified) return this
    val item = chapter.blocks[index]
    val end = item.offset + item.text.length
    if (spansIn(chapter.spans, item.offset, end).none { it.style and BookTextStyle.Quote != 0 }) return this
    return drawWithCache {
        val layout = chapter.mounted[index]
        val lines = sortedSetOf<Int>()
        if (layout != null) for (span in spansIn(chapter.spans, item.offset, end)) {
            if (span.style and BookTextStyle.Quote == 0) continue
            val from = (span.start - item.offset).coerceAtLeast(0)
            val to = (span.end - item.offset).coerceAtMost(item.text.length)
            if (to <= from) continue
            for (i in layout.getLineForOffset(from)..layout.getLineForOffset(to - 1)) lines.add(i)
        }
        val x = 2.dp.toPx()
        val muted = color.copy(alpha = color.alpha * .26f)
        onDrawBehind {
            if (layout != null) for (i in lines) {
                if (item.text.getOrNull(layout.getLineStart(i)) == '\n') continue
                drawLine(muted, Offset(x, layout.getLineTop(i)), Offset(x, layout.getLineBottom(i)), x)
            }
        }
    }
}
