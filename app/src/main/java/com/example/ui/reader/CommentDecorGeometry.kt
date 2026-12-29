package com.example.ui.reader

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection

internal data class UnderlineSegment(
    val left: Float, val right: Float, val y: Float, val lineTop: Float, val lineBottom: Float,
) {
    fun hitRect(fontPx: Float, inset: Float): Rect {
        val halfGap = ((lineBottom - lineTop - fontPx) / 2f).coerceAtLeast(0f)
        return Rect(left - inset, lineTop - halfGap, right + inset, lineBottom + halfGap)
    }
}

internal fun spanSegments(
    layout: TextLayoutResult, start: Int, end: Int, clipTop: Float, clipBottom: Float,
    fontPx: Float, oneDpPx: Float,
): List<UnderlineSegment> {
    val from = start.coerceAtLeast(0)
    val to = end.coerceAtMost(layout.layoutInput.text.length)
    if (from >= to) return emptyList()
    return buildList {
        for (line in layout.getLineForOffset(from)..layout.getLineForOffset(to - 1)) {
            val top = layout.getLineTop(line)
            val bottom = layout.getLineBottom(line)
            val s = maxOf(from, layout.getLineStart(line))
            val e = minOf(to, layout.getLineEnd(line, visibleEnd = true))
            if (s >= e || bottom <= clipTop || top >= clipBottom) continue
            val leading = layout.getHorizontalPosition(s, usePrimaryDirection = true)
            val first = layout.getBoundingBox(s)
            val last = layout.getBoundingBox(e - 1)
            val rtl = layout.getBidiRunDirection(e - 1) == ResolvedTextDirection.Rtl
            val x0 = if (leading in first.left..first.right) leading
                else if (layout.getBidiRunDirection(s) == ResolvedTextDirection.Rtl) first.right else first.left
            val x1 = if (rtl) last.left else last.right
            val bounds = if (layout.getBidiRunDirection(s) != layout.getBidiRunDirection(e - 1) || x0 == x1)
                layout.getPathForRange(s, e).getBounds() else null
            val left = bounds?.left ?: minOf(x0, x1)
            val right = bounds?.right ?: maxOf(x0, x1)
            val y = minOf(layout.getLineBaseline(line) + .22f * fontPx, bottom - oneDpPx) - clipTop
            if (right > left) add(UnderlineSegment(left, right, y, top - clipTop, bottom - clipTop))
        }
    }
}

internal fun Rect.minimumTouchSize(size: Float): Rect {
    val halfWidth = maxOf(width, size) / 2f
    val halfHeight = maxOf(height, size) / 2f
    return Rect(center.x - halfWidth, center.y - halfHeight, center.x + halfWidth, center.y + halfHeight)
}
