package com.example.ui.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.dp
import com.example.ui.theme.MintGold

/**
 * One distance clock for the visible glyph runs. A newline moves the pen without
 * drawing a diagonal connector. The persistent underline is saved independently:
 * interruption, reflow or leaving the page cannot cancel a confirmed annotation.
 */
internal class ReaderInkTrace(val range: TextRange, val clip: Rect)
internal data class ReaderInkLine(val bounds: Rect, val baseline: Float, val rtl: Boolean)

internal fun readerInkLines(layout: TextLayoutResult, trace: ReaderInkTrace): List<ReaderInkLine> {
    val from = trace.range.min
    val to = trace.range.max
    if (from >= to || from < 0 || to > layout.layoutInput.text.length || trace.clip.isEmpty) return emptyList()
    val first = maxOf(layout.getLineForOffset(from), layout.getLineForVerticalPosition(trace.clip.top))
    val last = minOf(layout.getLineForOffset(to - 1), layout.getLineForVerticalPosition(trace.clip.bottom))
    return buildList {
        for (line in first..last) {
            val a = maxOf(from, layout.getLineStart(line))
            val b = minOf(to, layout.getLineEnd(line, visibleEnd = true))
            if (b <= a) continue
            val bounds = layout.getPathForRange(a, b).getBounds().intersect(trace.clip)
            val baseline = layout.getLineBaseline(line)
            if (bounds.isEmpty || baseline !in trace.clip.top..trace.clip.bottom) continue
            add(ReaderInkLine(bounds, baseline, layout.getBidiRunDirection(a) == ResolvedTextDirection.Rtl))
        }
    }
}

@Composable
internal fun Modifier.readerInkTrace(placement: SelectionPlacement): Modifier {
    val trace = placement.trace ?: return this
    val layout = placement.latest() ?: return this
    val lines = remember(trace, layout) { readerInkLines(layout, trace) }
    val clock = remember(trace) { Animatable(0f) }
    val ink = MintGold
    LaunchedEffect(trace) {
        try {
            clock.animateTo(1f, tween(260, easing = LinearEasing))
        } finally {
            if (placement.trace === trace) placement.trace = null
        }
    }
    return drawWithCache {
        val strokes = lines.map { line ->
            val left = line.bounds.left
            val right = line.bounds.right
            val y = minOf(line.bounds.bottom - .7.dp.toPx(), line.baseline + 2.3.dp.toPx())
            val path = Path().apply {
                moveTo(if (line.rtl) right else left, y)
                lineTo(if (line.rtl) left else right, y)
            }
            PathMeasure().apply { setPath(path, false) }
        }
        val total = strokes.fold(0f) { length, stroke -> length + stroke.length }
        val segment = Path()
        val pen = Stroke(width = 1.65.dp.toPx(), cap = StrokeCap.Round)
        onDrawWithContent {
            drawContent()
            val p = clock.value
            var remaining = total * (p / .78f).coerceAtMost(1f)
            segment.rewind()
            for (stroke in strokes) {
                if (remaining <= 0f) break
                stroke.getSegment(0f, minOf(remaining, stroke.length), segment, true)
                remaining -= stroke.length
            }
            drawPath(segment, ink, alpha = ((1f - p) / .22f).coerceIn(0f, 1f), style = pen)
        }
    }
}
