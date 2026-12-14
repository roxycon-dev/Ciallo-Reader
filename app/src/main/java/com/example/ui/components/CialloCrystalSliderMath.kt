package com.example.ui.components

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.tanh

/** Visual dimensions in dp. The interactive row always reserves a 48dp hit target. */
enum class CrystalSliderVariant(
    internal val visualHeight: Float,
    internal val track: Float, internal val pressedTrack: Float,
    internal val width: Float, internal val height: Float,
    internal val pressedWidth: Float, internal val pressedHeight: Float,
) {
    Standard(48f, 6f, 8f, 28f, 20f, 34f, 23f),
    Compact(40f, 5f, 7f, 24f, 17f, 29f, 20f),
    Scrubber(44f, 4f, 7f, 14f, 14f, 22f, 16f),
    Range(48f, 6f, 8f, 26f, 19f, 31f, 22f),
}

/**
 * One numeric domain for touch, accessibility and keyboard. "steps" is the number of
 * *intermediate* stops, not the number of intervals, and is unrelated to drawn tick count.
 * Compute stops in Double: a value slightly below an integer breaks callers using toInt().
 */
internal class CrystalScale(
    range: ClosedFloatingPointRange<Float>, steps: Int, val ranged: Boolean,
    minGap: Float, anchorValue: Float?,
) {
    val low = range.start.takeIf { it.isFinite() } ?: 0f
    val high = range.endInclusive.takeIf { it.isFinite() && it > low } ?: low
    val steps = steps.coerceAtLeast(0)
    private val span = high.toDouble() - low
    private val intervals = this.steps + 1L
    val usable get() = high > low
    val gap = if (ranged && minGap.isFinite()) minGap.toDouble().coerceIn(0.0, span).toFloat() else 0f
    val anchor = anchorValue?.takeIf { !ranged && it.isFinite() && it in low..high }?.let(::snap)
    val anchorFraction = anchor?.let(::fraction)
    val markerCount get() = when {
        steps == 0 -> 0
        steps <= 16 -> steps + 2
        anchor != null -> 0
        else -> 5
    }

    private fun safe(value: Float) = if (value.isNaN()) low else value.coerceIn(low, high)
    private fun normalized(value: Float) = if (!usable) 0.0 else (safe(value).toDouble() - low) / span
    fun fraction(value: Float) = normalized(value).toFloat()
    private fun index(value: Float) = (normalized(value) * intervals).roundToLong()
    private fun stop(index: Long): Float = when {
        index <= 0L -> low
        index >= intervals -> high
        else -> (low + span * index / intervals).toFloat()
    }

    fun snap(value: Float): Float = if (steps == 0) safe(value) else stop(index(value))
    fun at(fraction: Float): Float = when {
        fraction.isNaN() || fraction <= 0f -> low
        fraction >= 1f -> high
        steps > 0 -> stop((fraction.toDouble() * intervals).roundToLong())
        else -> (low + span * fraction).toFloat()
    }

    // Compute separation in whole intervals rather than subtracting two Float values:
    // 0.7f - 0.3f lies just below 0.4f and would otherwise skip a perfectly valid stop.
    private val gapIntervals = if (!usable || steps == 0) 0L else {
        val nearest = (gap.toDouble() * intervals / span).roundToLong()
        if ((nearest * span / intervals).toFloat() < gap) nearest + 1L else nearest
    }

    // Clamp *on* the stop grid, never round through the minimum separation afterwards.
    fun upperStart(end: Float): Float {
        return if (steps == 0) safe(end - gap) else stop(index(end) - gapIntervals)
    }

    fun lowerEnd(start: Float): Float {
        return if (steps == 0) safe(start + gap) else stop(index(start) + gapIntervals)
    }

    fun allowed(thumb: Int, other: Float) = when {
        !ranged -> low..high
        thumb == 0 -> low..upperStart(other)
        else -> lowerEnd(other)..high
    }

    fun intermediateStops(bounds: ClosedFloatingPointRange<Float>) = if (steps == 0) 0 else
        (index(bounds.endInclusive) - index(bounds.start) - 1L).coerceAtLeast(0L).toInt()

    fun increment(value: Float, direction: Int): Float = if (steps > 0) stop(index(value) + direction)
        else safe((value + span * direction / 20.0).toFloat())
}

/** Drawing and hit testing share the same physical (not locale-relative) coordinate system. */
internal class CrystalTrack(width: Float, private val density: Float, private val reverse: Boolean) {
    val inset = min(26f * density, width / 3f)
    val length = (width - 2f * inset).coerceAtLeast(1f)
    fun x(fraction: Float) = inset + (if (reverse) 1f - fraction else fraction) * length
    fun raw(x: Float): Float {
        val t = (x - inset) / length
        return if (reverse) 1f - t else t
    }
    fun delta(dx: Float) = (if (reverse) -dx else dx) / length
    fun onThumb(at: Float, fraction: Float) = abs(at - x(fraction)) <= min(28f * density, length * .45f)
    fun nearest(at: Float, first: Float, end: Float): Int {
        val a = abs(at - x(first))
        val b = abs(at - x(end))
        return if (b < a || (abs(a - b) < .01f && raw(at) > first)) 1 else 0
    }

    // Compress either side gently into a 7dp detent. Outside the detent the entire
    // numeric range remains reachable, including the stops immediately next to zero.
    fun magnet(raw: Float, anchor: Float?): Float {
        val f = raw.coerceIn(0f, 1f)
        if (anchor == null || f == 0f || f == 1f) return f
        val side = if (f < anchor) anchor else 1f - anchor
        val band = min(7f * density / length, side * .5f)
        val distance = abs(f - anchor)
        if (distance <= band) return anchor
        val adjusted = (distance - band) * side / (side - band)
        return if (f < anchor) anchor - adjusted else anchor + adjusted
    }
}

/**
 * A captured drag has two independent components: a signed impulse in screen X and
 * a bounded elastic pull in screen Y. Neither one changes the logical direction or
 * the value. A still hand can hold a bend indefinitely without a running frame loop.
 */
internal class CrystalPull {
    var direction = 0f
        private set
    var vertical = 0f
        private set
    private var returnVelocity = 0f

    fun follow(speedDp: Float, displacementDp: Float) {
        // Do not low-pass through a reversal: the leading edge switches on this event.
        if (speedDp != 0f) direction = (speedDp / 1100f).coerceIn(-1f, 1f)
        vertical = tanh(displacementDp / 15f)
        returnVelocity = 0f
    }

    fun clear() {
        direction = 0f
        vertical = 0f
        returnVelocity = 0f
    }

    fun advance(dt: Float, held: Boolean): Boolean {
        direction *= exp(-14f * dt)
        if (abs(direction) < .002f) direction = 0f
        if (!held && (vertical != 0f || returnVelocity != 0f)) {
            // A short underdamped return. Substep slow frames just like the two pill edges.
            var remaining = dt
            while (remaining > 0f) {
                val step = min(remaining, 1f / 120f)
                remaining -= step
                returnVelocity += (-760f * vertical - 33f * returnVelocity) * step
                vertical += returnVelocity * step
            }
            if (abs(vertical) < .002f && abs(returnVelocity) < .03f) {
                vertical = 0f
                returnVelocity = 0f
            }
        }
        return direction != 0f || (!held && (vertical != 0f || returnVelocity != 0f))
    }
}

/** Critically damped position response. No timer and no per-frame allocations. */
internal class CrystalLens(initial: Float) {
    var position = initial
        private set
    private var target = initial
    var velocity = 0f
        private set
    var press = 0f
        private set
    val pull = CrystalPull()
    val stretch get() = abs(pull.direction)
    var edge = 0f
        private set
    var pulse = 0f
        private set
    private var edgeTarget = 0f
    var active = false
        private set

    fun moveTo(fraction: Float, immediate: Boolean) {
        target = fraction.coerceIn(0f, 1f)
        if (immediate) {
            position = target
            velocity = 0f
        }
    }

    fun touch(pressed: Boolean, speedDpPerSecond: Float = 0f, overrunDp: Float = 0f, dyDp: Float = 0f) {
        active = pressed
        edgeTarget = if (pressed) (overrunDp / 24f).coerceIn(0f, 1f) else 0f
        if (pressed) pull.follow(speedDpPerSecond, dyDp)
    }

    // An immediately grabbed handle can catch its neighbour while it is still settling.
    // Move only the visible position; the published stop and destination stay untouched.
    fun constrainVisual(low: Float, high: Float) {
        val bounded = position.coerceIn(low, high)
        if (bounded != position) {
            position = bounded
            velocity = 0f
        }
    }

    fun tick() { pulse = 1f }

    fun finishMotion(keepHold: Boolean = false) {
        position = target
        velocity = 0f
        press = if (active) 1f else 0f
        if (!keepHold) pull.clear()
        edge = 0f
        pulse = 0f
    }

    /** Returns true only while another frame is needed, including when held stationary. */
    fun advance(seconds: Float): Boolean {
        val dt = seconds.coerceIn(0f, .05f)
        val error = position - target
        val coefficient = velocity + 34f * error
        val damping = exp(-34f * dt)
        position = (target + (error + coefficient * dt) * damping).coerceIn(0f, 1f)
        velocity = (velocity - 34f * coefficient * dt) * damping
        val desired = if (active) 1f else 0f
        press += (desired - press) * (1f - exp(-27f * dt))
        val pulling = pull.advance(dt, active)
        edge += (edgeTarget - edge) * (1f - exp(-30f * dt))
        pulse = (pulse - dt / .17f).coerceAtLeast(0f)
        if (abs(target - position) > .00005f || abs(velocity) > .001f ||
            abs(desired - press) > .002f || pulling || abs(edgeTarget - edge) > .002f || pulse > 0f
        ) return true
        finishMotion(keepHold = active)
        edge = edgeTarget
        return false
    }
}
