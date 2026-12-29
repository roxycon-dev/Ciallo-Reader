package com.example.ui.reader

import androidx.compose.ui.geometry.Rect

internal enum class PillForm { FULL, COMPACT, GLYPH }
internal enum class PillZone { INLINE, GUTTER, BELOW }

internal data class PillPlacement(val form: PillForm, val zone: PillZone, val rect: Rect)
internal data class LineBox(val glyphLeft: Float, val glyphRight: Float, val top: Float, val bottom: Float)
internal data class PillSizes(val fullWidth: Float, val compactWidth: Float, val height: Float, val dp: Float)

internal fun formatPillCount(count: Int): String = when {
    count >= 10_000 -> "${count / 10_000}w+"
    count >= 1_000 -> "${count / 1_000}k+"
    else -> count.coerceAtLeast(0).toString()
}

/** Reader lanes reserve at least 12 dp after text, including when a line fills its measure. */
internal fun placePill(
    lastLine: LineBox, textRight: Float, screenRight: Float, gapBelow: Float,
    windowTop: Float, windowBottom: Float, sizes: PillSizes,
): PillPlacement {
    val dp = sizes.dp
    val height = minOf(sizes.height, windowBottom - windowTop)
    val tail = textRight - lastLine.glyphRight
    val gutter = screenRight - 2f * dp - textRight

    fun place(form: PillForm, zone: PillZone, x: Float, y: Float, width: Float): PillPlacement {
        val left = x.coerceIn(0f, (screenRight - width).coerceAtLeast(0f))
        val top = y.coerceIn(windowTop, windowBottom - height)
        return PillPlacement(form, zone, Rect(left, top, left + width, top + height))
    }

    val inlineX = lastLine.glyphRight + 3f * dp
    val lineY = (lastLine.top + lastLine.bottom - height) / 2f
    return when {
        tail >= sizes.fullWidth + 3f * dp ->
            place(PillForm.FULL, PillZone.INLINE, inlineX, lineY, sizes.fullWidth)
        tail >= sizes.compactWidth + 3f * dp ->
            place(PillForm.COMPACT, PillZone.INLINE, inlineX, lineY, sizes.compactWidth)
        gutter >= sizes.compactWidth + 2f * dp ->
            place(PillForm.COMPACT, PillZone.GUTTER, textRight + (gutter - sizes.compactWidth) / 2f,
                lineY, sizes.compactWidth)
        gapBelow >= sizes.height * .85f && lastLine.bottom + sizes.height <= windowBottom ->
            place(PillForm.COMPACT, PillZone.BELOW, textRight - sizes.compactWidth, lastLine.bottom,
                sizes.compactWidth)
        else -> {
            val width = (gutter - 2f * dp).coerceIn(10f * dp, 14f * dp)
            place(PillForm.GLYPH, PillZone.GUTTER,
                maxOf(textRight, lastLine.glyphRight) + (gutter - width).coerceAtLeast(0f) / 2f, lineY, width)
        }
    }
}
