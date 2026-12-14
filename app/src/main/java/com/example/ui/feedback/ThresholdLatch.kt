package com.example.ui.feedback

/**
 * One latch per pointer stream. Hysteresis governs the release action; the pulse
 * has a longer lifetime so retreating and re-crossing never buzzes twice.
 * The caller supplies physical pixels converted from its local dp threshold.
 */
internal class ThresholdLatch(
    val thresholdPx: Float,
    private val retreatPx: Float = thresholdPx * .8f,
) {
    init {
        require(thresholdPx.isFinite() && thresholdPx > 0f)
        require(retreatPx in 0f..<thresholdPx)
    }

    var armed = false
        private set
    private var pulsed = false

    /** Returns true exactly once, on the first arm of this pointer stream. */
    fun update(distancePx: Float): Boolean {
        armed = distancePx.isFinite() &&
            if (armed) distancePx > retreatPx else distancePx >= thresholdPx
        if (!armed || pulsed) return false
        pulsed = true
        return true
    }
}
