package com.example.ui.shelf

import androidx.compose.runtime.withFrameNanos
import kotlin.math.abs
import kotlin.math.sign

private const val EdgeBandDp = 96f
private const val DwellNs = 200_000_000L
private const val MaxStepNs = 50_000_000L
private const val RampSeconds = .60f

/** Signed px/s. Convert the density-independent speed once, when the pointer moves. */
internal fun shelfEdgeVelocity(y: Float, top: Float, bottom: Float, density: Float): Float {
    if (!y.isFinite() || bottom <= top || density <= 0f || !density.isFinite()) return 0f
    val band = minOf(EdgeBandDp * density, (bottom - top) / 2f)
    val distance = when {
        y < top + band -> y - (top + band)
        y > bottom - band -> y - (bottom - band)
        else -> return 0f
    }
    val depth = (abs(distance) / band).coerceIn(0f, 1f)
    return sign(distance) * density * (80f + 280f * depth * depth * (3f - 2f * depth))
}

/** Integral of a 24%-to-100% smoothstep ramp. Equal elapsed time => equal distance. */
private fun integratedRamp(ns: Long): Float {
    val t = (ns - DwellNs).coerceAtLeast(0L) * 1e-9f
    val u = (t / RampSeconds).coerceAtMost(1f)
    return .24f * t + .76f * (RampSeconds * u * u * u * (1f - .5f * u) +
        (t - RampSeconds).coerceAtLeast(0f))
}

/**
 * Run only while a pointer stays inside the same edge band. Stop requesting frames
 * at an actual boundary; the host wakes us only on a new edge or a direction change.
 */
internal suspend fun scrollShelfEdge(
    direction: Int,
    velocity: () -> Float,
    scrollBy: suspend (Float) -> Float,
) {
    if (direction == 0) return
    val started = withFrameNanos { it }
    var previous = 0L
    while (true) {
        val now = withFrameNanos { it - started }
        val speed = velocity()
        if (!speed.isFinite() || speed * direction <= 0f) return
        if (now <= previous) continue
        // Cap frame gaps so resuming a paused window cannot teleport the dragged book.
        val from = maxOf(previous, now - MaxStepNs)
        previous = now
        val step = speed * (integratedRamp(now) - integratedRamp(from))
        if (step == 0f) continue
        val consumed = scrollBy(step)
        if (!consumed.isFinite() || consumed * direction <= 0f) return
    }
}
