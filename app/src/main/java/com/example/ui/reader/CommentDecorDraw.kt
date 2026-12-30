package com.example.ui.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.comments.AnchorKind
import com.example.comments.CommentHeat
import com.example.comments.PillKind
import com.example.ui.wenku.rememberCommentMotion
import com.example.i18n.tr
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class QuoteInk(
    val target: CommentHitTarget.Quote, val heat: CommentHeat, val segments: List<UnderlineSegment>,
)
private data class PillInk(
    val target: CommentHitTarget.Paragraph, val heat: CommentHeat, val count: Int, val pillKind: PillKind,
)
private data class ParagraphInk(
    val lines: List<UnderlineSegment>, val rail: Rect?, val railAlpha: Float,
    val pill: PillInk?, val endLine: LineBox?, val gapBelow: Float, val located: Boolean,
)

@Composable
internal fun Modifier.commentDecor(
    layout: TextLayoutResult?, decor: CommentDecor?, ink: CommentInk,
    clipTop: Float = 0f, clipHeight: Float = layout?.size?.height?.toFloat() ?: 0f,
    textLeft: Float, rightPadding: Float = textLeft, gapBelow: Float = 0f,
    overlay: ReaderCommentOverlay? = null, hitKey: Any = Unit, interactive: Boolean = false,
    animateReveal: Boolean = true,
): Modifier {
    if (layout == null || decor == null || clipHeight <= 0f) return this
    if (!decor.showUnderlines && !decor.showPills && !decor.showHeatRail && overlay?.located == null) return this
    val density = LocalDensity.current
    val font = layout.layoutInput.style.fontSize
    val fontPx = with(density) { (if (font.value.isNaN()) 18.sp else font).toPx() }
    val dp = density.density
    val bottom = clipTop + clipHeight
    val clip = Rect(-textLeft, 0f, layout.size.width + rightPadding, clipHeight)
    val location = overlay?.located?.takeIf { it.chapter == decor.chapterIndex }
    val quotes = remember(layout, decor, clipTop, clipHeight, density) {
        if (!decor.showUnderlines) emptyList() else decor.paragraphs.flatMap { (index, paragraph) ->
            if (paragraph.kind != AnchorKind.QUOTE) return@flatMap emptyList()
            val offset = decor.paragraphOffsets.getValue(index)
            paragraph.spans.mapNotNull { span ->
                val segments = spanSegments(layout, offset + span.range.first, offset + span.range.last + 1,
                    clipTop, bottom, fontPx, dp)
                if (segments.isEmpty()) null else QuoteInk(
                    CommentHitTarget.Quote(decor.chapterIndex, index, decor.paragraphText[index].orEmpty(),
                        span.key, span.quoteText), span.heat, segments,
                )
            }
        }
    }
    val paragraphs = remember(layout, decor, clipTop, clipHeight, density, textLeft, gapBelow, location) {
        decor.paragraphs.mapNotNull { (index, paragraph) ->
            val start = decor.paragraphOffsets.getValue(index)
            val excerpt = decor.paragraphText[index] ?: layout.layoutInput.text.text.drop(start.coerceAtLeast(0))
            val end = start + excerpt.length
            val lineEnd = minOf(end, layout.layoutInput.text.length)
            if (lineEnd <= maxOf(0, start)) return@mapNotNull null
            val last = layout.getLineForOffset(lineEnd - 1)
            val lineTop = layout.getLineTop(last) - clipTop
            val lineBottom = layout.getLineBottom(last) - clipTop
            val placed = decor.showPills && paragraph.totalCount > 0 &&
                end <= layout.layoutInput.text.length && lineTop < clipHeight && lineBottom > 0f
            val rail = decor.showHeatRail && paragraph.kind != AnchorKind.QUOTE &&
                paragraph.heat != CommentHeat.WARM && textLeft >= 10f * dp
            val located = location?.paragraph == index
            val lines = if (rail || located) spanSegments(layout, start, end, clipTop, bottom, fontPx, dp)
                else emptyList()
            val railRect = if (rail && lines.isNotEmpty()) {
                val first = lines.first()
                val final = lines.last()
                val top = (first.lineTop + (first.lineBottom - first.lineTop - fontPx).coerceAtLeast(0f) / 4f)
                    .coerceIn(0f, clipHeight)
                val endY = (final.lineBottom - (final.lineBottom - final.lineTop - fontPx).coerceAtLeast(0f) / 4f)
                    .coerceIn(top, clipHeight)
                Rect(-6f * dp, top, -4f * dp, endY)
            } else null
            val nextTop = if (last + 1 < layout.lineCount) {
                // The scroll shaper represents paragraph spacing as a zero-width line.
                val next = last + 1
                val nextStart = layout.getLineStart(next)
                val emptySeparator = nextStart == layout.getLineEnd(next, visibleEnd = true) ||
                    layout.layoutInput.text.text.getOrNull(nextStart) == '\u200B'
                val following = if (emptySeparator &&
                    next + 1 < layout.lineCount) next + 1 else next
                layout.getLineTop(following) - clipTop
            } else lineBottom + gapBelow
            val pill = if (placed) PillInk(CommentHitTarget.Paragraph(decor.chapterIndex, index, excerpt),
                paragraph.heat, paragraph.totalCount, paragraph.pillKind) else null
            val line = if (placed) LineBox(layout.getLineLeft(last) + textLeft,
                layout.getLineRight(last) + textLeft, lineTop, lineBottom) else null
            ParagraphInk(lines, railRect, if (paragraph.heat == CommentHeat.BLAZING) .55f else .35f,
                pill, line, (nextTop - lineBottom).coerceAtLeast(0f), located)
        }
    }

    val measurer = rememberTextMeasurer()
    val pills = remember(paragraphs, measurer, density, ink, clip, textLeft) {
        paragraphs.mapNotNull { paragraph ->
            val pill = paragraph.pill ?: return@mapNotNull null
            val style = TextStyle(
                color = pill.tint(ink),
                fontSize = (10f / density.fontScale.coerceAtLeast(1f)).sp,
                fontFeatureSettings = "tnum",
                fontWeight = when (pill.heat) {
                    CommentHeat.WARM -> FontWeight.Normal
                    CommentHeat.HOT -> FontWeight.Medium
                    CommentHeat.BLAZING -> FontWeight.SemiBold
                },
            )
            val label = measurer.measure(formatPillCount(pill.count), style, maxLines = 1)
            val sizes = PillSizes(label.size.width + 22f * dp, label.size.width + 10f * dp, 16f * dp, dp)
            val placement = placePill(checkNotNull(paragraph.endLine), textLeft + layout.size.width,
                textLeft + clip.right, paragraph.gapBelow, 0f, clipHeight, sizes)
            DrawPill(pill, placement.form, placement.rect.translate(Offset(-textLeft, 0f)), label)
        }
    }
    val hitBoxes = remember(quotes, pills, fontPx, dp) {
        quotes.flatMap { quote -> quote.segments.map { HitBox(it.hitRect(fontPx, 4f * dp), quote.target, 1) } } +
            pills.map { HitBox(it.rect.minimumTouchSize(44f * dp), it.ink.target, 2, it.rect) }
    }
    val targets = remember(quotes, pills) { quotes.map { it.target } + pills.map { it.ink.target } }
    val motion = rememberCommentMotion()
    val animated = animateReveal && motion.decorative && (interactive || overlay == null)
    val history = overlay?.history ?: remember { CommentRevealHistory() }
    val animations = remember(decor.chapterId, targets, animated, history) {
        targets.associateWith { AnchorAnimation(if (animated && !history.hasSeen(decor.chapterId, it)) 0f else 1f) }
    }
    LaunchedEffect(animations, animated) {
        if (!animated) {
            if (interactive) targets.forEach { history.begin(decor.chapterId, it) }
            return@LaunchedEffect
        }
        coroutineScope {
            var stagger = 0
            for ((target, animation) in animations) {
                if (!history.begin(decor.chapterId, target)) {
                    launch { animation.reveal.snapTo(1f) }
                    continue
                }
                val index = if (target is CommentHitTarget.Quote) stagger++ else 0
                launch {
                    if (target is CommentHitTarget.Quote) {
                        animation.reveal.animateTo(1f, motion.reveal(index))
                    } else {
                        animation.reveal.animateTo(1f, motion.pillPop())
                        if (pills.any { it.ink.target == target && it.ink.heat == CommentHeat.BLAZING }) {
                            animation.glow.animateTo(.10f, motion.glow())
                            animation.glow.animateTo(0f, motion.glow())
                        }
                    }
                }
            }
        }
    }
    val press = overlay?.hits?.pressed?.takeIf { it in targets }
    val previousPress = remember { arrayOfNulls<CommentHitTarget>(1) }
    if (press != null) androidx.compose.runtime.SideEffect { previousPress[0] = press }
    val pressAlpha = animateFloatAsState(if (press == null) 0f else .16f, motion.press(), label = "comment press wash")
    val pulse = remember(location) { Animatable(if (location == null) 0f else .22f) }
    LaunchedEffect(location, motion.decorative) {
        if (location != null) {
            pulse.snapTo(.22f)
            if (motion.decorative) pulse.animateTo(0f, motion.locate())
            else {
                delay(1500)
                pulse.snapTo(0f)
            }
        }
    }

    val registration = if (interactive && overlay != null && hitBoxes.isNotEmpty()) {
        val owner = remember { Any() }
        val coordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
        DisposableEffect(overlay.hits, owner, hitKey, clip, hitBoxes) {
            overlay.hits.register(owner, hitKey, { coordinates[0] }, clip, hitBoxes)
            onDispose { overlay.hits.unregister(owner) }
        }
        Modifier.onGloballyPositioned { coordinates[0] = it }
            .semantics {
                customActions = targets.distinct().map { target ->
                    val label = when (target) {
                        is CommentHitTarget.Quote -> target.quoteText
                        is CommentHitTarget.Paragraph -> {
                            val paragraph = decor.paragraphs.getValue(target.paragraphIndex)
                            val action = tr(if (paragraph.pillKind == PillKind.HIGHLIGHT) "查看划线" else "查看段评")
                            "$action ${formatPillCount(paragraph.totalCount)}"
                        }
                    }
                    CustomAccessibilityAction(label) { overlay.open(target); true }
                }
            }
    } else Modifier

    return then(registration).drawWithCache {
        val measure = PathMeasure()
        val trimmed = Path()
        val strokes = quotes.map { quote ->
            quote to quote.segments.map { segment ->
                Path().apply { moveTo(segment.left, segment.y); lineTo(segment.right, segment.y) }
            }
        }
        val warmDash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.5.dp.toPx()))
        val hotDash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()))
        val secondDash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()), 1.5.dp.toPx())
        val radius = CornerRadius(2.dp.toPx())
        onDrawWithContent {
            clipRect(clip.left, clip.top, clip.right, clip.bottom) {
                for (paragraph in paragraphs) {
                    paragraph.rail?.let { drawCapsule(ink.rail.copy(alpha = paragraph.railAlpha), it, dp) }
                    if (paragraph.located && pulse.value > 0f) {
                        for (line in paragraph.lines) drawLineWash(line, ink.wash.copy(alpha = pulse.value), radius, fontPx)
                    }
                }
                val active = press ?: previousPress[0]
                for (quote in quotes) {
                    if (quote.heat == CommentHeat.BLAZING) {
                        for (line in quote.segments) drawLineWash(line, ink.wash, radius, fontPx)
                    }
                    if (quote.target == active && pressAlpha.value > 0f) {
                        for (line in quote.segments) {
                            drawLineWash(line, ink.wash.copy(alpha = pressAlpha.value), radius, fontPx)
                        }
                    }
                }
                if (active is CommentHitTarget.Paragraph && pressAlpha.value > 0f) {
                    pills.firstOrNull { it.ink.target == active }?.let {
                        drawCapsule(ink.pillText.copy(alpha = pressAlpha.value), it.rect, it.rect.height / 2f)
                    }
                }
            }
            drawContent()
            clipRect(clip.left, clip.top, clip.right, clip.bottom) {
                for ((quote, paths) in strokes) {
                    var remaining = quote.segments.sumOf { (it.right - it.left).toDouble() }.toFloat() *
                        (animations[quote.target]?.reveal?.value ?: 1f)
                    for ((index, path) in paths.withIndex()) {
                        if (remaining <= 0f) break
                        val line = quote.segments[index]
                        val width = line.right - line.left
                        val visible = minOf(remaining, width)
                        val strokePath = if (visible < width) {
                            trimmed.rewind()
                            measure.setPath(path, false)
                            measure.getSegment(0f, visible, trimmed, true)
                            trimmed
                        } else path
                        val color = ink.underline.copy(alpha = ink.underline.alpha * quote.heat.strokeAlpha)
                        drawPath(strokePath, color, style = Stroke(
                            if (quote.heat == CommentHeat.WARM) 1.25.dp.toPx() else 1.5.dp.toPx(),
                            cap = StrokeCap.Round, pathEffect = if (quote.heat == CommentHeat.WARM) warmDash else hotDash,
                        ))
                        if (quote.heat == CommentHeat.BLAZING) {
                            drawLine(color, Offset(line.left, line.y + 2.dp.toPx()),
                                Offset(line.left + visible, line.y + 2.dp.toPx()), .75.dp.toPx(),
                                cap = StrokeCap.Round, pathEffect = secondDash)
                        }
                        remaining -= width
                    }
                }
                for (pill in pills) {
                    val animation = animations[pill.ink.target]
                    val progress = animation?.reveal?.value ?: 1f
                    val glow = animation?.glow?.value ?: 0f
                    val opacity = progress.coerceIn(0f, 1f)
                    scale(.85f + .15f * opacity, pivot = pill.rect.center) {
                        drawPill(pill, ink, opacity, glow, dp)
                    }
                }
            }
        }
    }
}

private val CommentHeat.strokeAlpha: Float
    get() = when (this) {
        CommentHeat.WARM -> .60f
        CommentHeat.HOT -> .85f
        CommentHeat.BLAZING -> 1f
    }

private class AnchorAnimation(initial: Float) {
    val reveal = Animatable(initial)
    val glow = Animatable(0f)
}

private data class DrawPill(
    val ink: PillInk, val form: PillForm, val rect: Rect, val label: TextLayoutResult,
)

private fun DrawScope.drawLineWash(line: UnderlineSegment, tint: Color, radius: CornerRadius, fontPx: Float) {
    val top = maxOf(line.lineTop, line.y - 1.14f * fontPx)
    drawRoundRect(tint, Offset(line.left, top),
        Size(line.right - line.left, (minOf(line.lineBottom, line.y + radius.y) - top).coerceAtLeast(0f)), radius)
}

private fun DrawScope.drawCapsule(color: Color, rect: Rect, radius: Float) {
    drawRoundRect(color, rect.topLeft, rect.size, CornerRadius(radius))
}

private fun DrawScope.drawPill(pill: DrawPill, ink: CommentInk, alpha: Float, glow: Float, dp: Float) {
    val rect = pill.rect
    val fill = when (pill.ink.heat) {
        CommentHeat.WARM -> ink.ink.copy(alpha = .08f)
        CommentHeat.HOT -> ink.pillFill
        CommentHeat.BLAZING -> ink.pillFill.copy(alpha = .22f + glow)
    }
    val tint = pill.ink.tint(ink)
    drawCapsule(fill.copy(alpha = fill.alpha * alpha), rect, rect.height / 2f)
    val full = pill.form == PillForm.FULL
    if (pill.form != PillForm.COMPACT) {
        val glyph = if (full) 9f * dp else minOf(9f * dp, rect.width - 2f * dp)
        val center = if (full) Offset(rect.left + 9.5f * dp, rect.center.y) else rect.center
        val color = tint.copy(alpha = tint.alpha * alpha)
        when (pill.ink.pillKind) {
            PillKind.COMMENT -> drawCommentBubble(color, center, glyph)
            PillKind.HIGHLIGHT -> drawHighlightMark(color, center, glyph)
        }
    }
    if (pill.form != PillForm.GLYPH) {
        val left = if (full) rect.left + 17f * dp else rect.center.x - pill.label.size.width / 2f
        drawText(pill.label, topLeft = Offset(left, rect.center.y - pill.label.size.height / 2f), alpha = alpha)
    }
}

private fun PillInk.tint(ink: CommentInk): Color = when {
    pillKind == PillKind.HIGHLIGHT -> ink.underline.copy(alpha = ink.underline.alpha * .85f)
    heat == CommentHeat.WARM -> ink.ink.copy(alpha = .62f)
    else -> ink.pillText
}

private fun DrawScope.drawHighlightMark(color: Color, center: Offset, width: Float) {
    val origin = center - Offset(width / 2f, width / 2f)
    fun point(x: Float, y: Float) = origin + Offset(x * width, y * width)
    val tip = point(.08f, .91f)
    val body = Path().apply {
        moveTo(tip.x, tip.y)
        listOf(point(.19f, .58f), point(.71f, .06f), point(.94f, .29f), point(.42f, .81f))
            .forEach { lineTo(it.x, it.y) }
        close()
    }
    drawPath(body, color, style = Stroke(width * .10f, cap = StrokeCap.Round))
    drawLine(color, point(.61f, .16f), point(.84f, .39f), width * .10f, StrokeCap.Round)
}

internal fun DrawScope.drawCommentBubble(color: Color, center: Offset, width: Float) {
    val left = center.x - width / 2f
    val top = center.y - width * .40f
    val path = Path().apply {
        moveTo(left + width * .18f, top)
        lineTo(left + width * .82f, top)
        quadraticTo(left + width, top, left + width, top + width * .18f)
        lineTo(left + width, top + width * .51f)
        quadraticTo(left + width, top + width * .68f, left + width * .82f, top + width * .68f)
        lineTo(left + width * .49f, top + width * .68f)
        lineTo(left + width * .22f, top + width * .87f)
        lineTo(left + width * .22f, top + width * .68f)
        quadraticTo(left, top + width * .68f, left, top + width * .50f)
        lineTo(left, top + width * .18f)
        quadraticTo(left, top, left + width * .18f, top)
        close()
    }
    drawPath(path, color, style = Stroke(width * .10f, cap = StrokeCap.Round))
}

@Composable
internal fun CommentBubble(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(12.dp)) { drawCommentBubble(color, center, size.minDimension * .86f) }
}
