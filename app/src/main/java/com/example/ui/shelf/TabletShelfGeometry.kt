package com.example.ui.shelf

/** Width of the grid itself; outer margins and navigation rail have already been deducted. */
internal fun adaptiveShelfColumns(netWidth: Float, landscape: Boolean, hinged: Boolean, gap: Float = 12f): Int {
    val target = if (landscape) 154f else 148f
    val columns = ((netWidth.coerceAtLeast(0f) + gap) / (target + gap)).toInt().coerceIn(2, 8)
    return if (hinged) columns - columns % 2 else columns
}

/**
 * Landscape split archive only. Keep its 18dp spines separated without spreading
 * them out on larger windows or jumping between pitches as the split resizes.
 */
internal fun shelfDisplayPitch(viewportDp: Float): Float =
    (viewportDp / 14f).coerceIn(50f, 58f)

internal fun shelfSearchColumns(width: Float, tablet: Boolean, landscape: Boolean): Int =
    if (!tablet) 1 else if (landscape) ((width + 12f) / 352f).toInt().coerceIn(2, 3) else 2

/** Leave room for the existing drag-lift animation's maximum 1.08x scale. */
internal fun shelfGhostScale(width: Float, height: Float, density: Float): Float =
    minOf(1f, 110f * density / (1.08f * width.coerceAtLeast(1f)), 152f * density / (1.08f * height.coerceAtLeast(1f)))

internal data class HingeShelfGrid(val left: Float, val right: Float, val gap: Float)

/** Center the middle grid gutter on the physical hinge after rail and insets are removed. */
internal fun hingeShelfGrid(width: Float, hingeLeft: Float, hingeRight: Float, minEdge: Float): HingeShelfGrid? {
    if (hingeLeft <= minEdge || hingeRight < hingeLeft || hingeRight >= width - minEdge) return null
    val center = (hingeLeft + hingeRight) / 2f
    val half = minOf(center, width - center) - minEdge
    val gap = maxOf(12f, hingeRight - hingeLeft + 4f)
    if (half * 2f - gap < 160f) return null
    return HingeShelfGrid(center - half, width - center - half, gap)
}
