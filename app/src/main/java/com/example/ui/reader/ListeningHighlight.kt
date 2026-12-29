package com.example.ui.reader

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import com.example.data.SpokenParagraph
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.reader.listening.ListeningHighlightAnimator
import com.example.ui.reader.listening.highlightGeometry

internal fun Modifier.listeningHighlight(
    span: SpokenParagraph?, offset: Int, length: Int, color: Color,
    animator: ListeningHighlightAnimator? = null, sentence: SpokenParagraph? = null,
    playing: Boolean = true, layout: () -> TextLayoutResult?,
): Modifier = composed {
    val reduced = LocalReduceMotion.current
    fun local(range: SpokenParagraph?): IntRange? = range?.let {
        val start = (it.start - offset).coerceAtLeast(0)
        val end = (it.end - offset).coerceAtMost(length)
        (start until end).takeUnless { it.isEmpty() }
    }
    val target = local(span)
    val sentenceTarget = local(sentence) ?: target
    var retained by remember { mutableStateOf<ListeningHighlightAnimator?>(null) }
    val holder = animator ?: retained ?: if (target != null || sentenceTarget != null) {
        remember { ListeningHighlightAnimator() }
    } else return@composed Modifier
    LaunchedEffect(holder, sentenceTarget, target, playing, reduced) {
        if (animator == null && (target != null || sentenceTarget != null)) retained = holder
        holder.onTarget(sentenceTarget, target, playing, reduced)
        if (animator == null && target == null && sentenceTarget == null) retained = null
    }
    drawWithCache {
        val textLayout = layout()
        fun geometry(range: IntRange?) = if (range == null || textLayout == null) emptyList() else
            readerGlyphLines(textLayout, range.first, range.last + 1).map { line ->
                val rect = line.bounds
                val index = textLayout.getLineForVerticalPosition((rect.top + rect.bottom) * .5f)
                highlightGeometry(rect.left, rect.top, rect.right, rect.bottom, size.width, density,
                    previousBottom = (index - 1).takeIf { it >= 0 }?.let(textLayout::getLineBottom),
                    nextTop = (index + 1).takeIf { it < textLayout.lineCount }?.let(textLayout::getLineTop))
            }
        val sentenceLines = geometry(holder.sentence.takeUnless { it == holder.clause })
        val previous = geometry(holder.previous)
        val current = geometry(holder.clause)
        onDrawBehind {
            val alpha = color.alpha * holder.presence.value * holder.dim.value
            fun paint(lines: List<com.example.ui.reader.listening.HighlightGeometry>, strength: Float) {
                if (strength <= 0) return
                for (line in lines) {
                    drawRoundRect(color.copy(alpha = strength), Offset(line.left, line.top),
                        Size((line.right - line.left).coerceAtLeast(0f), line.bottom - line.top), CornerRadius(line.radius))
                }
            }
            paint(sentenceLines, alpha * .30f)
            paint(previous, alpha * holder.clauseOut.value)
            paint(current, alpha * holder.clauseIn.value)
        }
    }
}
