package com.example.ui.comic

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size

/** Crop precedes rotation in ComicImagePipeline.process. Editor coordinates
 * are physical, clockwise on the displayed page. Save uses the inverse. */
internal fun comicCropRotate(crop: FloatArray, degrees: Int): FloatArray {
    if (crop.size != 4 || crop.any { !it.isFinite() || it !in 0f..1f } ||
        crop[2] - crop[0] < .04999f || crop[3] - crop[1] < .04999f)
        return floatArrayOf(0f, 0f, 1f, 1f)
    val (l, t, r, b) = crop
    return when ((degrees % 360 + 360) % 360) {
        90 -> floatArrayOf(1f - b, l, 1f - t, r)
        180 -> floatArrayOf(1f - r, 1f - b, 1f - l, 1f - t)
        270 -> floatArrayOf(t, 1f - r, b, 1f - l)
        else -> crop.copyOf()
    }
}

/** An uncropped, fully visible leaf stays where it is. When a source edge is
 * offscreen (zoom/scroll), preserve the old centre and shrink only as needed
 * to expose every handle. A split/sliced/trimmed source needs the full scan. */
internal fun comicCropFrame(image: Size, safe: Rect, live: Rect?): Rect? {
    if (safe.isEmpty || !safe.isFinite || image.width <= 0f || image.height <= 0f ||
        !image.width.isFinite() || !image.height.isFinite()) return null
    val leaf = live?.takeIf { it.isFinite && !it.isEmpty }
    if (leaf != null && leaf.left >= safe.left && leaf.top >= safe.top &&
        leaf.right <= safe.right && leaf.bottom <= safe.bottom) return leaf
    val width = leaf?.width ?: image.width
    val height = leaf?.height ?: image.height
    val scale = minOf(safe.width / width, safe.height / height, if (leaf == null) Float.MAX_VALUE else 1f)
    val w = (width * scale).coerceAtMost(safe.width)
    val h = (height * scale).coerceAtMost(safe.height)
    val anchor = leaf?.center ?: safe.center
    val x = (anchor.x - w / 2f).coerceIn(safe.left, (safe.right - w).coerceAtLeast(safe.left))
    val y = (anchor.y - h / 2f).coerceIn(safe.top, (safe.bottom - h).coerceAtLeast(safe.top))
    return Rect(x, y, x + w, y + h)
}
