package com.example.ui.reader

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.example.comments.ResolvedParagraphComments

@Immutable
internal data class CommentDecor(
    val chapterId: String,
    val chapterIndex: Int,
    val paragraphs: Map<Int, ResolvedParagraphComments>,
    val paragraphOffsets: Map<Int, Int>,
    val revision: Int,
    val showUnderlines: Boolean = true,
    val showPills: Boolean = true,
    val showHeatRail: Boolean = true,
    val paragraphText: Map<Int, String> = emptyMap(),
)

@Immutable
internal data class CommentInk(
    val underline: Color,
    val wash: Color,
    val pillFill: Color,
    val pillText: Color,
    val rail: Color,
    val ink: Color = pillText,
)

internal sealed interface CommentHitTarget {
    val chapter: Int
    val paragraphIndex: Int
    val excerpt: String

    data class Paragraph(
        override val chapter: Int, override val paragraphIndex: Int, override val excerpt: String,
    ) : CommentHitTarget

    data class Quote(
        override val chapter: Int, override val paragraphIndex: Int, override val excerpt: String,
        val key: String, val quoteText: String,
    ) : CommentHitTarget
}

internal fun contrastRatio(foreground: Color, paper: Color): Float {
    val a = foreground.compositeOver(paper).luminance()
    val b = paper.luminance()
    return (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
}

internal fun commentInkFor(paper: Color, ink: Color): CommentInk {
    val luminance = paper.luminance()
    val dark = luminance < .2f
    val accent = when {
        luminance > .6f -> Color(0xFFC8792A)
        dark -> Color(0xFFE0A15A)
        else -> Color(0xFFA8612A)
    }
    val toward = if (dark) Color.White else Color.Black
    val alpha = if (dark) .85f else 1f
    var step = 0
    var underline = accent.copy(alpha = alpha)
    while (contrastRatio(underline, paper) < 3f && step < 8) {
        step++
        underline = lerp(accent, toward, step * .08f).copy(alpha = alpha)
    }
    if (contrastRatio(underline, paper) < 3f) underline = toward
    val pigment = underline.copy(alpha = 1f)
    return CommentInk(underline, pigment.copy(alpha = if (dark) .14f else .10f),
        pigment.copy(alpha = .14f), pigment, pigment, ink)
}

/** Retained for the open book, including recycled text blocks. */
internal class CommentRevealHistory {
    private data class Anchor(val chapter: String, val paragraph: Int, val quote: String?)
    private val seen = mutableSetOf<Anchor>()

    private fun key(chapter: String, target: CommentHitTarget) =
        Anchor(chapter, target.paragraphIndex, (target as? CommentHitTarget.Quote)?.key)

    fun hasSeen(chapter: String, target: CommentHitTarget): Boolean = key(chapter, target) in seen
    fun begin(chapter: String, target: CommentHitTarget): Boolean = seen.add(key(chapter, target))
}
