package com.example.ui.reader

/**
 * Convert actual frame intervals to fractional pixels. A user drag, an unmeasured
 * viewport or a background gap must not accumulate debt for the next frame.
 */
internal class ReadingScrollClock(private val pixelsPerSecond: Float) {
    private var previousNanos = Long.MIN_VALUE

    fun delta(frameNanos: Long, paused: Boolean): Float {
        val previous = previousNanos
        previousNanos = if (paused) Long.MIN_VALUE else frameNanos
        val dt = if (paused || previous == Long.MIN_VALUE) 0L else frameNanos - previous
        if (dt !in 1L..250_000_000L) return 0f
        return pixelsPerSecond * (minOf(dt, 50_000_000L) / 1_000_000_000f)
    }
}

/** A steady half-second at the end of a strip, independent of display refresh rate. */
internal class ScrollEndDwell {
    private var stationarySince = Long.MIN_VALUE
    private var lastAdvance = Long.MIN_VALUE

    fun shouldAdvance(frameNanos: Long, atEnd: Boolean): Boolean {
        if (!atEnd) {
            stationarySince = Long.MIN_VALUE
            return false
        }
        if (stationarySince == Long.MIN_VALUE) stationarySince = frameNanos
        if (frameNanos - stationarySince < 500_000_000L) return false
        if (lastAdvance != Long.MIN_VALUE && frameNanos - lastAdvance < 3_000_000_000L) return false
        stationarySince = Long.MIN_VALUE
        lastAdvance = frameNanos
        return true
    }
}
