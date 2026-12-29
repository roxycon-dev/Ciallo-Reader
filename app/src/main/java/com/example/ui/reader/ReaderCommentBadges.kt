package com.example.ui.reader

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.tr
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.rememberWenkuAccessibility
import kotlin.math.roundToInt

/** UI-thread hit table scoped to one reader. A spread shares one generation across both leaves. */
internal class ReaderCommentBadgeHits {
    data class Target(val chapter: Int, val paragraph: CommentSheetTarget.Paragraph)
    private data class Entry(val rect: Rect, val target: Target)
    private val entries = linkedMapOf<Any, Entry>()
    private var active: Any? = null

    fun activate(hitKey: Any) {
        if (active != hitKey) {
            entries.clear()
            active = hitKey
        }
    }

    fun deactivate(hitKey: Any) {
        if (active == hitKey) {
            entries.clear()
            active = null
        }
    }

    fun register(id: Any, hitKey: Any, rect: Rect, target: Target, interactive: Boolean) {
        if (interactive && active == hitKey) entries[id] = Entry(rect, target)
    }

    fun unregister(id: Any) { entries.remove(id) }

    fun hit(position: Offset): Target? = entries.values.asSequence()
        .filter { it.rect.contains(position) }
        .minByOrNull { it.rect.width * it.rect.height }?.target
}

internal data class ReaderCommentOverlay(
    val chapter: Int,
    val comments: ReaderChapterComments?,
    val showBadges: Boolean,
    val hits: ReaderCommentBadgeHits,
    val open: (ReaderCommentBadgeHits.Target) -> Unit,
) {
    fun ranges(offset: Int, length: Int): List<IntRange> {
        if (!showBadges) return emptyList()
        val data = comments ?: return emptyList()
        if (data.bundle.paragraphs.isEmpty()) return emptyList()
        return data.index.inRange(offset, offset + length).flatMap { paragraph ->
            data.bundle.paragraphs[paragraph.index]?.highlightRanges.orEmpty().asSequence().mapNotNull { range ->
                val start = maxOf(0, paragraph.offset + range.first - offset)
                val end = minOf(length, paragraph.offset + range.last + 1 - offset)
                (start until end).takeIf { start < end }
            }
        }.toList()
    }

    fun badges(offset: Int, length: Int): List<ParagraphCommentBadge> {
        val data = comments ?: return emptyList()
        if (!showBadges || data.bundle.paragraphs.isEmpty()) return emptyList()
        val end = offset + length
        return data.index.inRange(offset, end).mapNotNull { paragraph ->
            val count = data.bundle.paragraphs[paragraph.index]?.totalCount ?: 0
            if (paragraph.end > end || count <= 0) return@mapNotNull null
            ParagraphCommentBadge(paragraph.end - offset, count, ReaderCommentBadgeHits.Target(
                chapter, CommentSheetTarget.Paragraph(paragraph.index, paragraph.text),
            ))
        }.toList()
    }
}

internal data class ParagraphCommentBadge(
    val endChar: Int, val count: Int, val target: ReaderCommentBadgeHits.Target,
)

internal val commentHighlightAccent = Color(0xffc4944c)

internal fun AnnotatedString.Builder.addCommunityHighlights(ranges: List<IntRange>, ink: Color) {
    if (ranges.isEmpty() || ink == Color.Unspecified) return
    val tint = SpanStyle(background = commentHighlightAccent.copy(alpha = .11f), textDecoration = TextDecoration.Underline)
    for (range in ranges) addStyle(tint, range.first, range.last + 1)
}

internal data class CommentBadgePlacement(val x: Float, val width: Float, val compact: Boolean)

/** Prefer the reading-order end, then either exterior edge. A full line with a narrow
 * gutter uses a smaller capsule within the same free space. */
internal fun placeCommentBadge(
    left: Float, right: Float, measure: Float, gutter: Float, gap: Float,
    normalWidth: Float, minimumWidth: Float, rtl: Boolean,
): CommentBadgePlacement? {
    val after = maxOf(0f, right) + gap
    val before = minOf(measure, left) - gap
    val leftExtent = -gutter
    val rightExtent = measure + gutter
    val roomAfter = rightExtent - after
    val roomBefore = before - leftExtent
    val onLeft = when {
        rtl && roomBefore >= normalWidth -> true
        roomAfter >= normalWidth -> false
        roomBefore >= normalWidth -> true
        else -> roomBefore > roomAfter || (rtl && roomBefore == roomAfter)
    }
    val width = minOf(normalWidth, if (onLeft) roomBefore else roomAfter)
    if (width < minimumWidth) return null
    return CommentBadgePlacement(if (onLeft) before - width else after, width, width < normalWidth)
}

@Composable
internal fun ParagraphBadgeOverlay(
    badge: ParagraphCommentBadge, layout: TextLayoutResult, cropTop: Int,
    gutter: Dp, ink: Color, paper: Color, hitKey: Any,
    comments: ReaderCommentOverlay, registerBadgeHit: Boolean,
) {
    val density = LocalDensity.current
    val hot = badge.count >= 99
    val label = if (hot) "99+" else badge.count.toString()
    val width = (8 + 5 * label.length).dp
    val line = layout.getLineForOffset(badge.endChar - 1)
    val top = layout.getLineTop(line) - cropTop
    val bottom = layout.getLineBottom(line) - cropTop
    val rtl = layout.getParagraphDirection(badge.endChar - 1) == androidx.compose.ui.text.style.ResolvedTextDirection.Rtl
    val placement = with(density) {
        placeCommentBadge(layout.getLineLeft(line), layout.getLineRight(line), layout.size.width.toFloat(),
            (gutter.toPx() - 1.dp.toPx()).coerceAtLeast(0f), 2.dp.toPx(), width.toPx(), 6.dp.toPx(), rtl)
    }
    if (placement == null) return
    val dot = with(density) { placement.width < (3 + 3.5f * label.length).dp.toPx() || bottom - top < 12.dp.toPx() }
    val height = if (dot) 6.dp else if (placement.compact) 12.dp else 14.dp
    val heightPx = with(density) { height.roundToPx() }
    if (bottom - top < heightPx) return
    val y = ((top + bottom - heightPx) / 2).coerceAtLeast(0f)
    val id = remember(hitKey, badge.target) { Any() }
    val motion = rememberWenkuAccessibility().decorativeMotion
    var shown by remember(id) { mutableStateOf(!motion) }
    LaunchedEffect(id) { shown = true }
    val scale by animateFloatAsState(if (shown || !motion) 1f else .82f,
        if (motion) WenkuMotion.spring() else snap(), label = "paragraph badge bloom")
    val opacity by animateFloatAsState(if (shown || !motion) 1f else 0f,
        if (motion) tween(220, easing = WenkuMotion.ease) else snap(), label = "paragraph badge opacity")
    val interaction = if (registerBadgeHit) {
        DisposableEffect(comments.hits, id) { onDispose { comments.hits.unregister(id) } }
        Modifier.onGloballyPositioned { coordinates ->
            comments.hits.register(id, hitKey, coordinates.boundsInWindow(), badge.target, interactive = true)
        }.clearAndSetSemantics {
            role = Role.Button
            contentDescription = tr("查看段评（%d）").format(badge.count)
            onClick { comments.open(badge.target); true }
        }
    } else Modifier.clearAndSetSemantics { }
    val size = if (dot) height else with(density) { placement.width.toDp() }
    val x = if (dot && placement.x < layout.getLineLeft(line)) placement.x + placement.width - heightPx else placement.x
    val darkPaper = paper.luminance() < .35f
    val accent = if (hot) lerp(commentHighlightAccent, if (darkPaper) Color.White else Color.Black,
        if (darkPaper) .2f else .34f) else ink
    val fill = if (dot) accent.copy(alpha = if (hot) .70f else .42f)
        else lerp(paper, accent, if (hot) .14f else .035f)
    Box(
        Modifier.absoluteOffset { IntOffset(x.roundToInt(), y.roundToInt()) }.size(size, height)
            .then(interaction).graphicsLayer {
                scaleX = if (motion) scale else 1f
                scaleY = scaleX
                alpha = if (motion) opacity else 1f
            }.background(fill, CircleShape)
            .border(if (hot) .75.dp else .5.dp, accent.copy(alpha = if (hot) .54f else .20f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (!dot) BasicText(label, style = TextStyle(
            color = if (hot) lerp(ink, accent, .28f) else ink.copy(alpha = .78f),
            fontWeight = FontWeight.Medium,
            fontSize = ((if (placement.compact) 8f else 9f) / density.fontScale.coerceAtLeast(1f)).sp,
            textGeometricTransform = if (placement.compact) TextGeometricTransform(scaleX = .82f) else null,
        ), maxLines = 1)
    }
}
