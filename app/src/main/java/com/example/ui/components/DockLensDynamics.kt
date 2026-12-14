package com.example.ui.components

import kotlin.math.abs
import kotlin.math.min

/**
 * Left and right store displacements of the two rims in slot units, excluding
 * their rest offsets. They therefore converge on the same integer at rest.
 */
internal class DockLensDynamics(initial: Float) {
    val left = LiquidSegmentPhysics.Spring(initial, 0f, initial)
    val right = LiquidSegmentPhysics.Spring(initial, 0f, initial)
    val center get() = (left.x + right.x) * .5f
    val extension get() = right.x - left.x

    fun aim(slot: Float, initialVelocity: Float? = null, snap: Boolean = false) {
        if (!slot.isFinite()) return
        left.target = slot
        right.target = slot
        if (snap) {
            left.x = slot
            right.x = slot
            left.v = 0f
            right.v = 0f
        } else if (initialVelocity != null && initialVelocity.isFinite()) {
            left.v = initialVelocity
            right.v = initialVelocity
        }
    }

    /** Returns false when both edges are asleep; the owner removes its frame callback. */
    fun step(seconds: Float): Boolean {
        var remaining = seconds.coerceIn(0f, 1f / 30f)
        while (remaining > 0f) {
            val dt = min(remaining, 1f / 120f)
            remaining -= dt
            stepLiquidEdges(left, right, dt)
        }
        if (abs(left.v) < .005f && abs(right.v) < .005f &&
            abs(left.x - left.target) < .0005f && abs(right.x - right.target) < .0005f) {
            aim(left.target, snap = true)
            return false
        }
        return true
    }
}

internal data class DockLensBounds(
    val centerX: Float,
    val width: Float,
    val height: Float,
    val iconX: Float,
    val bridge: Float,
)

/** A quartic superellipse has constant area factor, so conserving width * height suffices. */
internal fun dockLensBounds(
    width: Float, height: Float, density: Float, count: Int, rtl: Boolean, collapse: Float,
    center: Float, extension: Float, target: Float,
): DockLensBounds {
    val n = count.coerceAtLeast(1)
    val slot = width / n
    val baseW = (slot - 8f * density).coerceAtLeast(1f)
    val baseH = (height - (8f + 4f * collapse.coerceIn(0f, 1f)) * density).coerceAtLeast(1f)
    fun physical(value: Float): Float {
        val x = (value.coerceIn(0f, n - 1f) + .5f) * slot
        return if (rtl) width - x else x
    }
    val x = physical(center)
    // Compression never exceeds the height budget; even a four-slot jump is kept
    // inside the dock at both ends. Clamp the *stretch*, not the fingertip position.
    val maxWidth = (2f * min(x, width - x) - 4f * density).coerceAtLeast(baseW)
    val stretch = (1f + extension).coerceIn(.95f, 1.42f).coerceAtMost(maxWidth / baseW)
    val approach = abs(center - target)
    val bridge = (1f - abs(approach - .48f) / .48f).coerceIn(0f, 1f)
    return DockLensBounds(x, baseW * stretch, baseH / stretch, physical(target), bridge)
}
