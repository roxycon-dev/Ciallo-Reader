package com.example.ui.components

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal enum class SegmentMotion { Snap, Critical, Elastic }

/** Motion is always in *physical* cells. IDs are independent of both direction and index. */
internal fun physicalSlot(index: Int, count: Int, rtl: Boolean): Int =
    if (index !in 0 until count) -1 else if (rtl) count - 1 - index else index

internal fun segmentDivider(distance: Float, slot: Float): Float {
    if (slot <= 0f) return 0f
    val t = (distance / (.42f * slot)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal fun segmentInset(width: Float, density: Float) = min(3.5f * density, width / 4f)

/** Reusable pixel geometry. The two rims, glyph clipping and separator fade use the same bounds. */
internal class SegmentGeometry(val width: Float, val height: Float, val density: Float, count: Int) {
    val gap = segmentInset(width, density)
    val outerRadius = min(.42f * height, 20f * density)
    val innerRadius = (outerRadius - gap).coerceAtLeast(0f)
    val slot = (width - 2f * gap) / count.coerceAtLeast(1)
    val restHeight = (height - 2f * gap).coerceAtLeast(0f)
    var left = 0f; private set
    var right = 0f; private set
    var top = 0f; private set
    var bottom = 0f; private set
    val w get() = right - left
    val h get() = bottom - top

    fun update(s: SegmentDynamics) {
        val span = s.right - s.left
        val stretch = (span - 1f).coerceIn(0f, .5f)
        val compression = (1f - span).coerceIn(0f, .32f)
        val appear = .76f + .24f * s.presence
        val bodyW = (span * slot * (1f + .025f * s.press)).coerceIn(0f, width - 2f * gap)
        val bodyH = restHeight * (1f - .14f * stretch + .22f * compression) * (1f - .06f * s.press)
        // Translate the whole shape at the wall rather than clipping off its rounded end.
        val center = (gap + slot * s.center).coerceIn(gap + bodyW / 2f, max(gap + bodyW / 2f, width - gap - bodyW / 2f))
        left = center - bodyW * appear * .5f
        right = center + bodyW * appear * .5f
        top = (height - bodyH * appear) * .5f
        bottom = height - top
    }

    fun divider(index: Int, presence: Float): Float {
        val x = gap + slot * index
        return 1f - presence * (1f - segmentDivider(max(left - x, x - right), slot))
    }
}

/**
 * Physical edges in units of one cell. A stable rest state has no clock dependency.
 * The dock still uses LiquidSegmentPhysics; this control has no satellite or wobble state.
 */
internal class SegmentDynamics(val count: Int, initial: Int, initialMotion: SegmentMotion) {
    private class Axis(initial: Float) {
        var x = initial
        var v = 0f
        fun snap(target: Float) { x = target; v = 0f }
        fun step(target: Float, k: Float, damping: Float, dt: Float) {
            v += ((target - x) * k - damping * v) * dt
            x += v * dt
        }
        fun critical(target: Float, dt: Float) {
            val error = x - target
            val a = v + 32f * error
            val e = exp(-32f * dt)
            x = target + (error + a * dt) * e
            v = (v - 32f * a * dt) * e
        }
        fun settle(target: Float): Boolean {
            if (abs(x - target) > .0003f || abs(v) > .003f) return false
            snap(target)
            return true
        }
    }

    private val first = Axis(initial.coerceAtLeast(0).toFloat())
    private val last = Axis(first.x + 1f)
    private val depth = Axis(0f)
    private val opacity = Axis(if (initial < 0) 0f else 1f)
    private var aim = first.x
    private var forward = true
    private var held = false
    private var raw = aim
    private var impulse = 0f
    var mode = initialMotion; private set
    var index = initial; private set
    var dragging = false; private set
    val left get() = first.x
    val right get() = last.x
    val center get() = (left + right) * .5f
    val velocity get() = (first.v + last.v) * .5f
    fun tilt(slotDp: Float): Float {
        // Grip snaps positions to the finger, so spring velocity is zero until release.
        val relative = if (dragging) impulse / min(.25f, 15f / slotDp.coerceAtLeast(1f))
            else velocity * slotDp / 1800f
        return relative.coerceIn(-1f, 1f)
    }
    val press get() = depth.x.coerceIn(0f, 1f)
    val presence get() = opacity.x.coerceIn(0f, 1f)
    private val visible get() = if (index < 0) 0f else 1f
    private val depthTarget get() = if (held && mode == SegmentMotion.Elastic) 1f else 0f

    fun configure(next: SegmentMotion) {
        if (mode == next) return
        mode = next
        impulse = 0f
        depth.snap(depthTarget)
        opacity.snap(visible)
        if (dragging) placeGrip() else snapEdges()
    }

    private fun snapEdges() {
        first.snap(aim)
        last.snap(aim + 1f)
    }

    fun press(down: Boolean) { held = down }

    fun select(next: Int, initialVelocity: Float = 0f) {
        val showing = index < 0 && next >= 0
        dragging = false
        impulse = 0f
        index = next
        if (next >= 0) aim = next.toFloat()
        forward = aim + .5f >= center
        // A new preset appears there, never at the old slot or at the "Off" position.
        if (showing || mode == SegmentMotion.Snap) snapEdges()
        if (mode != SegmentMotion.Elastic) {
            opacity.snap(visible)
            if (next < 0) snapEdges()
        } else if (!showing) {
            first.v = initialVelocity
            last.v = initialVelocity
        }
    }

    /** Returns the number of cell boundaries crossed, even for one batched pointer sample. */
    fun drag(position: Float, velocityDp: Float, slotDp: Float, origin: Float): Int {
        val before = if (dragging) index else origin.roundToInt().coerceIn(0, count - 1)
        dragging = true
        held = true
        raw = position
        index = position.roundToInt().coerceIn(0, count - 1)
        if (mode != SegmentMotion.Elastic) opacity.snap(1f)
        impulse = if (mode == SegmentMotion.Elastic) {
            (velocityDp / 1200f).coerceIn(-1f, 1f) * min(.25f, 15f / slotDp.coerceAtLeast(1f))
        } else 0f
        placeGrip()
        return abs(index - before)
    }

    // At the capped speed a very small cell can be crossed within one frame. Project
    // collisions onto the same compression limit as a wall, keeping centre-of-mass velocity.
    private fun keepEdgesOrdered() {
        if (last.x - first.x >= MIN_SPAN) return
        val midpoint = center
        first.x = midpoint - .5f * MIN_SPAN
        last.x = midpoint + .5f * MIN_SPAN
        if (first.v > last.v) {
            val shared = velocity
            first.v = shared
            last.v = shared
        }
    }

    private fun placeGrip() {
        val at = raw.coerceIn(0f, count - 1f)
        if (raw != at && mode == SegmentMotion.Elastic) {
            val compression = min(1f - MIN_SPAN, abs(raw - at) * .25f)
            first.snap(at + if (raw < 0f) 0f else compression)
            last.snap(at + 1f - if (raw < 0f) compression else 0f)
        } else {
            first.snap(max(0f, at + min(0f, impulse)))
            last.snap(min(count.toFloat(), at + 1f + max(0f, impulse)))
        }
    }

    fun release(next: Int, velocityDp: Float, slotDp: Float) {
        held = false
        select(next, velocityDp.coerceIn(-1800f, 1800f) / slotDp.coerceAtLeast(1f))
    }

    /** One display frame; split slow frames before semi-implicit integration. */
    fun advance(seconds: Float): Boolean {
        if (mode == SegmentMotion.Snap) return false
        var remaining = seconds.coerceIn(0f, .05f)
        while (remaining > 0f) {
            val dt = min(remaining, 1f / 120f)
            remaining -= dt
            if (dragging) {
                impulse *= exp(-17f * dt)
                if (abs(impulse) < .0003f) impulse = 0f
                placeGrip()
            } else if (mode == SegmentMotion.Critical) {
                first.critical(aim, dt)
                last.snap(first.x + 1f)
                last.v = first.v
            } else {
                (if (forward) last else first).step(if (forward) aim + 1f else aim, 580f, LEAD_D, dt)
                (if (forward) first else last).step(if (forward) aim else aim + 1f, 270f, TRAIL_D, dt)
                keepEdgesOrdered()
            }
            if (mode == SegmentMotion.Elastic) {
                depth.step(depthTarget, 640f, 39f, dt)
                opacity.step(visible, 470f, 37f, dt)
            }
        }
        val settled = if (dragging) impulse == 0f else first.settle(aim) && last.settle(aim + 1f)
        val pressRest = depth.settle(depthTarget)
        val presenceRest = opacity.settle(visible)
        return !(settled && pressRest && presenceRest)
    }

    private companion object {
        const val MIN_SPAN = .68f
        val LEAD_D = 2f * .86f * sqrt(580f)
        val TRAIL_D = 2f * .82f * sqrt(270f)
    }
}
