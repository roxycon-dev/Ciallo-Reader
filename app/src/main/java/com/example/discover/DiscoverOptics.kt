package com.example.discover

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min

/**
 * Logical slots/second, independent of density and refresh rate. The leading edge
 * accelerates quickly. The wake follows it, and drains more slowly on release.
 * This state never drives selection or layout: the measured mark remains the anchor.
 */
internal data class RailTravel(val lead: Float = 0f, val wake: Float = 0f) {
    val moving get() = lead != 0f || wake != 0f

    fun step(delta: Float, seconds: Float): RailTravel {
        if (!delta.isFinite() || !seconds.isFinite() || seconds <= 0f || seconds > .25f) return RailTravel()
        val dt = seconds.coerceAtLeast(1f / 240f)
        val target = (delta / (dt * 5.4f)).coerceIn(-1f, 1f)
        val nextLead = target + (lead - target) * exp(-dt / .026f)
        val nextWake = nextLead + (wake - nextLead) * exp(-dt / .064f)
        if (delta == 0f && abs(nextLead) < .001f && abs(nextWake) < .001f) return RailTravel()
        return RailTravel(nextLead, nextWake)
    }
}

internal data class CrystalMark(val left: Float, val width: Float, val height: Float)

/** W × H is preserved for the moving capsule. Only the filament is allowed to gain area. */
internal fun elasticDiscoverMark(
    center: Float, width: Float, height: Float, track: Float,
    motion: RailTravel, rtl: Boolean, filament: Boolean, slot: Float,
): CrystalMark {
    val sign = if (rtl) -1f else 1f
    val fraction = slot - kotlin.math.floor(slot)
    // Keep the fine line taut only *between* detents. 24dp is restored on the exact landing frame.
    val tension = if (filament) min(1f, min(fraction, 1f - fraction) * 8f) else 1f
    val head = motion.lead * sign * width * (if (filament) 1.40f else .17f) * tension
    val tail = motion.wake * sign * width * (if (filament) .67f else .11f) * tension
    val left = (center - width * .5f + minOf(head, 0f) - maxOf(tail, 0f)).coerceAtLeast(0f)
    val right = (center + width * .5f + maxOf(head, 0f) - minOf(tail, 0f)).coerceAtMost(track)
    val span = (right - left).coerceAtLeast(.001f)
    val squash = (width / span).coerceIn(0f, 1f)
    return CrystalMark(left, span, height * if (filament) maxOf(.59f, squash) else squash)
}

internal const val DiscoverCoverZoom = 1.08f

/** Never translate past the available crop. Offscreen items never need a second scroll observer. */
internal fun discoverParallax(
    top: Int, coverHeight: Float, viewportStart: Int, viewportEnd: Int, limit: Float,
): Float {
    if (viewportEnd <= viewportStart || coverHeight <= 0f || !coverHeight.isFinite() ||
        limit <= 0f || !limit.isFinite()) return 0f
    val distance = (viewportStart.toFloat() + viewportEnd - 2f * top - coverHeight) /
        (viewportEnd.toFloat() - viewportStart)
    return distance.coerceIn(-1f, 1f) * min(limit, coverHeight * (DiscoverCoverZoom - 1f) * .5f)
}

/** Only the ranking tab, never an underlying native feed remembered from that tab. */
internal fun discoverPodiumCount(dimension: DiscoverDimension, native: Boolean, count: Int): Int =
    if (dimension == DiscoverDimension.RANKING && !native && count >= 3) 3 else 0
