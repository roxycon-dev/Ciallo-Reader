package com.example.ui.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.lerp
import com.example.ui.components.LocalRenderQuality
import com.example.ui.feedback.LocalReduceMotion
import androidx.compose.ui.unit.dp
import com.example.ui.theme.MintGold

/**
 * One distance clock for the visible glyph runs. A newline moves the pen without
 * drawing a diagonal connector. The persistent underline is saved independently:
 * interruption, reflow or leaving the page cannot cancel a confirmed annotation.
 */
internal class ReaderInkTrace(
    val range: TextRange, val clip: Rect, val lead: Float = 0f, val total: Float = 0f,
)
internal data class ReaderInkLine(val bounds: Rect, val baseline: Float, val rtl: Boolean)

internal fun readerInkLines(layout: TextLayoutResult, trace: ReaderInkTrace): List<ReaderInkLine> =
    readerGlyphLines(layout, trace.range.min, trace.range.max, trace.clip)
        .filter { it.baseline in trace.clip.top..trace.clip.bottom }

@Composable
internal fun Modifier.readerInkTrace(placement: SelectionPlacement, marks: List<ReaderMark>): Modifier {
    val trace = placement.trace ?: return this
    val layout = placement.latest()
    if (layout == null || LocalReduceMotion.current || !LocalRenderQuality.current.enhancedMotion) {
        SideEffect { if (placement.trace === trace) placement.trace = null }
        return this
    }
    val lines = remember(trace, layout) { readerInkLines(layout, trace) }
    val clock = remember(trace) { Animatable(0f) }
    val wetInk = MintGold
    val ink = marks.firstOrNull { it.underline &&
        (it.start - placement.offset).coerceAtLeast(0) == trace.range.min &&
        (it.end - placement.offset).coerceAtMost(placement.text.length) == trace.range.max
    }?.color ?: Color(0xff71ccba)
    val duration = (260 + trace.total / LocalDensity.current.density * .36f).toInt().coerceIn(260, 490)
    LaunchedEffect(trace) {
        try {
            clock.animateTo(1f, tween(duration, easing = CubicBezierEasing(.25f, .06f, .22f, 1f)))
        } finally {
            if (placement.trace === trace) placement.trace = null
        }
    }
    return drawWithCache {
        val strokes = lines.map { line ->
            val left = line.bounds.left
            val right = line.bounds.right
            val y = line.underlineY(density)
            val path = Path().apply {
                moveTo(if (line.rtl) right else left, y)
                lineTo(if (line.rtl) left else right, y)
            }
            PathMeasure().apply { setPath(path, false) }
        }
        val total = trace.total.takeIf { it > 0f } ?: strokes.fold(0f) { length, stroke -> length + stroke.length }
        val segment = Path()
        val thin = .95.dp.toPx().coerceAtLeast(1f)
        val wide = 1.55.dp.toPx()
        onDrawWithContent {
            drawContent()
            val p = clock.value
            var remaining = total * (p / .91f).coerceAtMost(1f) - trace.lead
            segment.rewind()
            var nib: Offset? = null
            for (stroke in strokes) {
                if (remaining <= 0f) break
                val drawn = minOf(remaining, stroke.length)
                stroke.getSegment(0f, drawn, segment, true)
                if (drawn < stroke.length) nib = stroke.getPosition(drawn)
                remaining -= stroke.length
            }
            val settle = ((p - .65f) / .35f).coerceIn(0f, 1f)
            val color = lerp(wetInk, ink, settle)
            drawPath(segment, color.copy(alpha = .78f), style = Stroke(
                width = wide + (thin - wide) * settle, cap = StrokeCap.Round))
            nib?.let { drawCircle(color, wide * .82f, it) }
        }
    }
}
