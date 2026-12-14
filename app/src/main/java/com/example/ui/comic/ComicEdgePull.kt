package com.example.ui.comic

import com.example.ui.feedback.ThresholdLatch
import kotlin.math.abs

/** A physical edge, never the reading direction or the app locale. */
internal class ComicEdgePull private constructor(
    val direction: Float,
    private val slop: Float,
    private val latch: ThresholdLatch,
) {
    var active = false
        private set
    var rejected = false
        private set
    var progress = 0f
        private set
    val armed: Boolean get() = active && !rejected && latch.armed

    /** Absolute motion since DOWN, in the untransformed parent coordinate system. */
    fun update(dx: Float, dy: Float): Boolean {
        if (rejected) return false
        val inward = dx * direction
        if (!inward.isFinite() || !dy.isFinite()) {
            rejected = true
            return false
        }
        if (!active) {
            if (maxOf(abs(inward), abs(dy)) <= slop) return false
            if (inward <= slop || inward <= abs(dy) * 1.5f) {
                rejected = true
                return false
            }
            active = true
        }
        progress = (inward / latch.thresholdPx).coerceIn(0f, 1f)
        return latch.update(inward)
    }

    companion object {
        fun begin(x: Float, width: Float, density: Float, slop: Float): ComicEdgePull? {
            if (width <= 0f || !width.isFinite() || x !in 0f..width || !density.isFinite() || density <= 0f) return null
            if (minOf(x, width - x) > 24f * density) return null
            return ComicEdgePull(if (x <= width / 2f) 1f else -1f, slop, ThresholdLatch(64f * density))
        }
    }
}
