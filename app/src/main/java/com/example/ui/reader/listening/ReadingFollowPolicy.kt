package com.example.ui.reader.listening

import kotlin.math.abs
import kotlin.math.roundToInt

internal sealed interface FollowDecision {
    data object Hold : FollowDecision
    data class Glide(val target: Int, val durationMs: Int) : FollowDecision
    data class Jump(val target: Int) : FollowDecision
    data object Suspended : FollowDecision
}

/** The line positions are document pixels; the comfort zone is measured in the viewport. */
internal fun followDecision(
    lineTop: Int, lineBottom: Int, viewport: Int, value: Int, maxValue: Int,
    userInteracting: Boolean, msSinceUserScroll: Long, narrationVisible: Boolean,
    userScrolledAway: Boolean = false,
): FollowDecision {
    if (userInteracting || userScrolledAway && !narrationVisible) return FollowDecision.Suspended
    val height = viewport.coerceAtLeast(1)
    if (lineTop - value in (height * .18f).roundToInt()..(height * .60f).roundToInt() &&
        lineBottom - value <= height * .82f) return FollowDecision.Hold
    if (msSinceUserScroll < 4_000) return FollowDecision.Suspended
    val target = (lineTop - (height * .32f).roundToInt()).coerceIn(0, maxValue.coerceAtLeast(0))
    val distance = abs(target.toLong() - value)
    if (distance == 0L) return FollowDecision.Hold
    return if (distance <= 3L * height) FollowDecision.Glide(target,
        (360 + 200.0 * distance / height).roundToInt().coerceIn(360, 640))
    else FollowDecision.Jump(target)
}
