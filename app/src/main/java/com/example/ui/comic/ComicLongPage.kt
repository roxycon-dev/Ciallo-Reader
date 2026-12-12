package com.example.ui.comic

import android.graphics.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** A view of a processed page. Every slice shares the raw page ID, cache entry and image effects. */
data class ComicPageSlice(
    val index: Int,
    val count: Int,
    val top: Float,
    val bottom: Float,
) {
    val progress: Float get() = index.toFloat() / (count - 1)
    fun start(height: Int): Int = floor(top * height).toInt().coerceIn(0, height - 1)
    fun end(height: Int): Int = ceil(bottom * height).toInt().coerceIn(start(height) + 1, height)
    fun rect(width: Int, height: Int) = Rect(0, start(height), width, end(height))

    companion object {
        /** Cover every row. Distribute overlap evenly, including the final short tail. */
        internal fun plan(image: SizeI?, viewport: SizeI?, rotation: Int): List<ComicPageSlice> {
            if (image == null || viewport == null || viewport.width <= 0 || viewport.height <= 0) return emptyList()
            val rotated = rotation % 180 != 0
            val width = if (rotated) image.height else image.width
            val height = if (rotated) image.width else image.height
            if (width <= 0 || height.toLong() < 2L * width) return emptyList()
            val screens = height.toDouble() * viewport.width / width / viewport.height
            if (screens < 1.20) return emptyList()
            // Bound malformed geometry and avoid an extra turn for a rounding error at a page boundary.
            val count = ceil(screens - .015).toInt().coerceIn(2, 256)
            val fraction = maxOf(1.0 / screens, 1.0 / count)
            return List(count) { index ->
                val top = (1.0 - fraction) * index / (count - 1)
                ComicPageSlice(index, count, top.toFloat(), (top + fraction).toFloat())
            }
        }
    }
}

internal fun ComicSlot.displaySize(size: Size): Size {
    val region = slice ?: return size
    val h = size.height.roundToInt().coerceAtLeast(1)
    return Size(size.width, (region.end(h) - region.start(h)).toFloat())
}

internal fun ComicSlot.painter(image: ImageBitmap): BitmapPainter {
    val region = slice ?: return BitmapPainter(image)
    val y = region.start(image.height)
    return BitmapPainter(image, IntOffset(0, y), IntSize(image.width, region.end(image.height) - y))
}
