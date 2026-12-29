package com.example.ui.reader.listening

internal data class HighlightGeometry(val left: Float, val top: Float, val right: Float, val bottom: Float, val radius: Float)

internal fun highlightGeometry(
    left: Float, top: Float, right: Float, bottom: Float, width: Float, density: Float,
    previousBottom: Float? = null, nextTop: Float? = null,
): HighlightGeometry {
    val y = 1.5f * density
    val bandTop = maxOf(top - y, previousBottom?.let { (it + top) * .5f } ?: top - y)
    val bandBottom = minOf(bottom + y, nextTop?.let { (it + bottom) * .5f } ?: bottom + y)
        .coerceAtLeast(bandTop)
    return HighlightGeometry(
        (left - 3 * density).coerceAtLeast(-2 * density), bandTop,
        (right + 3 * density).coerceAtMost(width + 2 * density), bandBottom,
        minOf(6 * density, (bandBottom - bandTop) / 2.6f),
    )
}
