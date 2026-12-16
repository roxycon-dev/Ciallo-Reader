package com.example.ui.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.isSpecified
import kotlin.math.min

/**
 * Android selection paths include the remainder of a wrapped line and sometimes a sliver
 * of the next one. Their bounding rectangle is not a glyph run. Use the actual BasicText
 * boxes on one physical line and one bidi run at a time, for both live and saved marks.
 */
internal fun readerGlyphLines(
    layout: TextLayoutResult, start: Int, end: Int,
    clip: Rect = Rect(0f, 0f, layout.size.width.toFloat(), layout.size.height.toFloat()),
): List<ReaderInkLine> {
    val text = layout.layoutInput.text.text
    if (start !in text.indices || end !in (start + 1)..text.length || clip.isEmpty) return emptyList()
    val first = maxOf(layout.getLineForOffset(start), layout.getLineForVerticalPosition(clip.top))
    val last = minOf(layout.getLineForOffset(end - 1), layout.getLineForVerticalPosition(clip.bottom))
    val font = layout.layoutInput.style.fontSize
    val em = if (font.isSpecified && font.isSp) with(layout.layoutInput.density) { font.toPx() } else Float.MAX_VALUE
    return buildList {
        for (line in first..last) {
            var from = maxOf(start, layout.getLineStart(line))
            var to = minOf(end, layout.getLineEnd(line))
            while (from < to && text[from].isReaderSpace()) from++
            while (to > from && text[to - 1].isReaderSpace()) to--
            if (from >= to) continue
            val top = layout.getLineTop(line)
            val bottom = layout.getLineBottom(line)
            val base = layout.getLineBaseline(line)
            if (top >= clip.bottom || bottom <= clip.top) continue
            val cell = min(em, bottom - top)
            val y1 = maxOf(top + cell * .025f, base - .89f * cell)
            val y2 = minOf(bottom - cell * .025f, base + .24f * cell)
            // A mixed LTR/RTL range can select two islands with unselected text between them.
            var i = from
            while (i < to) {
                val direction = layout.getBidiRunDirection(i)
                var left = Float.POSITIVE_INFINITY
                var right = Float.NEGATIVE_INFINITY
                do {
                    val box = layout.getBoundingBox(i)
                    if (box.right > box.left && box.bottom > top && box.top < bottom) {
                        left = minOf(left, box.left)
                        right = maxOf(right, box.right)
                    }
                    i += Character.charCount(text.codePointAt(i))
                } while (i < to && layout.getBidiRunDirection(i) == direction)
                if (right <= left) continue
                val band = Rect(left, y1, right, y2).intersect(clip)
                if (!band.isEmpty) add(ReaderInkLine(band, base, direction == ResolvedTextDirection.Rtl))
            }
        }
    }
}

internal fun Char.isReaderSpace(): Boolean = isWhitespace() || this == '\u200B' || this == '\uFEFF'

/** One closed, consistently wound contour per run. Combine contours of one colour in
 * a single fill: overlapping marks cannot double the alpha. The small bevel and uneven
 * pressure stay inside the measured glyph band and never shimmer on recomposition. */
internal fun Path.addMarkerBand(box: Rect, density: Float) {
    if (box.isEmpty) return
    val l = box.left
    val r = box.right
    val t = box.top
    val b = box.bottom
    val w = box.width
    val bevel = minOf(w * .10f, box.height * .065f, 1.65f * density)
    val ripple = minOf(box.height * .055f, 1.15f * density)
    val pressure = if (((t / density).toInt() / 3) % 2 == 0) .76f else .34f
    val mid = l + w * .52f
    moveTo(l + bevel, t + ripple)
    cubicTo(l + .16f * w, t, l + .34f * w, t + ripple, mid, t + ripple * pressure)
    cubicTo(l + .72f * w, t, l + .86f * w, t + ripple, r - .35f * bevel, t + .40f * ripple)
    lineTo(r, t + 1.5f * ripple)
    lineTo(r - bevel, b - .25f * ripple)
    cubicTo(l + .80f * w, b - ripple, l + .75f * w, b, mid, b - ripple * pressure)
    cubicTo(l + .38f * w, b - ripple, l + .21f * w, b, l + .30f * bevel, b - .45f * ripple)
    lineTo(l, b - 1.35f * ripple)
    close()
}

/** Retain a comfortable breathing space below the baseline without crossing the next line. */
internal fun ReaderInkLine.underlineY(density: Float): Float = minOf(
    bounds.bottom - .45f * density, baseline + maxOf(1.75f * density, bounds.height * .15f),
).coerceAtLeast(bounds.top)
