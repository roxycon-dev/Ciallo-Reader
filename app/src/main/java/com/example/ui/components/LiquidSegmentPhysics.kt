package com.example.ui.components

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tanh

/** Coordinates are dp, so the same springs behave identically at every display density. */
internal class LiquidSegmentPhysics {
    class Spring(var x: Float = 0f, var v: Float = 0f, var target: Float = 0f)
    class Satellite(val anchor: Float, val stiffness: Float, val radius: Float, val offsetY: Float) {
        var x = 0f; var y = 0f; var vx = 0f; var vy = 0f; var r = 0f; var vr = 0f
        val damping = 2f * sqrt(stiffness) * .62f
    }
    val left = Spring()
    val right = Spring()
    val wobble = Spring()
    val press = Spring()
    val pull = CrystalPull()
    val satellites = arrayOf(Satellite(-.3f, 140f, 11f, 3f), Satellite(.15f, 95f, 8f, -4f), Satellite(-.05f, 65f, 5.5f, 1f))
    var width = 0f; private set
    var height = 0f; private set
    var count = 0; private set
    var index = 0; private set
    var dragging = false; private set
    private var previousVelocity = 0f
    private var dragLeft = 0f
    private var dragDistance = 0f
    private var grip = 0f
    val slotWidth get() = ((width - 8f) / count.coerceAtLeast(1)).coerceAtLeast(1f)
    val center get() = (left.x + right.x) * .5f
    val velocity get() = (left.v + right.v) * .5f

    fun resize(w: Float, h: Float, n: Int, selectedIndex: Int) {
        width = w; height = h; count = n
        dragging = false
        press.target = 0f
        select(selectedIndex, snap = true)
    }

    fun select(i: Int, snap: Boolean = false) {
        index = i.coerceIn(0, (count - 1).coerceAtLeast(0))
        left.target = 4f + slotWidth * index
        right.target = left.target + slotWidth
        if (snap) settle()
    }

    fun settle() {
        pull.clear()
        left.x = left.target; right.x = right.target
        left.v = 0f; right.v = 0f; previousVelocity = 0f
        wobble.x = 0f; wobble.v = 0f; press.x = press.target; press.v = 0f
        satellites.forEach { q ->
            q.x = center + q.anchor * slotWidth * .5f; q.y = height * .5f + q.offsetY
            q.vx = 0f; q.vy = 0f; q.r = 0f; q.vr = 0f
        }
    }

    fun beginDrag(originSlot: Float = (left.x - 4f) / slotWidth) {
        dragging = true
        dragLeft = 4f + slotWidth * originSlot
        dragDistance = 0f
        grip = dragLeft
        press.target = 1f
    }

    fun dragBy(distance: Float, speed: Float, reduceMotion: Boolean, dyDp: Float = 0f) {
        if (!dragging) return
        dragDistance += distance
        val limit = 4f + slotWidth * (count - 1).coerceAtLeast(0)
        val raw = dragLeft + dragDistance
        val clamped = raw.coerceIn(4f, limit)
        // A small overscroll cushion, never a capsule lost beyond the edge of the view.
        grip = if (reduceMotion) clamped else clamped + 4f * tanh((raw - clamped) / 16f)
        val v = if (reduceMotion) 0f else speed.coerceIn(-2400f, 2400f)
        if (reduceMotion) pull.clear() else pull.follow(v, dyDp)
        placeEdges()
        left.v = v; right.v = v
        index = ((clamped - 4f) / slotWidth + .5f).toInt().coerceIn(0, (count - 1).coerceAtLeast(0))
    }

    private fun placeEdges() {
        val stretch = min(14f, slotWidth * .22f) * pull.direction
        left.x = max(0f, grip + min(stretch, 0f))
        right.x = min(width, grip + slotWidth + max(stretch, 0f))
    }

    fun silence() {
        press.target = 0f
        settle()
        // Reducing motion while a finger is down must not lose its physical X.
        if (dragging) dragBy(0f, 0f, reduceMotion = true)
    }

    fun endDrag(i: Int = index, reduceMotion: Boolean = false) {
        dragging = false; press.target = 0f
        select(i, reduceMotion)
        // Preserve momentum towards the chosen cell, not past it into another preset.
        val distance = left.target + slotWidth * .5f - center
        val limit = min(1500f, abs(distance) * 22f)
        val carry = if (distance * velocity > 0f) velocity.coerceIn(-limit, limit) else 0f
        left.v = carry; right.v = carry
    }

    /** Returns false after convergence; the renderer then removes its frame callback. */
    fun step(seconds: Float): Boolean {
        var remaining = seconds.coerceIn(0f, 1f / 30f)
        while (remaining > 0f) {
            val dt = min(remaining, 1f / 120f)
            remaining -= dt
            pull.advance(dt, dragging)
            if (!dragging) {
                stepLiquidEdges(left, right, dt)
            } else {
                // A stationary finger must not keep injecting artificial velocity indefinitely.
                left.v *= exp(-12f * dt); right.v = left.v
                placeEdges()
            }
            val v = velocity
            val acceleration = (v - previousVelocity) / dt
            previousVelocity = v
            wobble.v += (-190f * wobble.x - 7.5f * wobble.v - .0036f * acceleration) * dt
            wobble.x = (wobble.x + wobble.v * dt).coerceIn(-.55f, .55f)
            integrate(press, 260f, 22f, dt)
            val halfWidth = (right.x - left.x) * .5f
            val speedFactor = ((abs(v) - 120f) / 900f).coerceIn(0f, 1f)
            satellites.forEach { q ->
                q.vx += (-q.stiffness * (q.x - center - q.anchor * halfWidth) - q.damping * q.vx) * dt
                q.x += q.vx * dt
                q.vy += (-120f * (q.y - height * .5f - q.offsetY) - 12f * q.vy) * dt
                q.y += q.vy * dt
                val bounded = q.x.coerceIn(4f + q.r, max(4f + q.r, width - 4f - q.r))
                if (bounded != q.x) { q.x = bounded; q.vx = 0f }
                val far = ((hypot(q.x - center, q.y - height * .5f) - halfWidth * .55f) / 26f).coerceIn(0f, 1f)
                val targetRadius = q.radius * max(speedFactor, far)
                q.vr += (-220f * (q.r - targetRadius) - 22f * q.vr) * dt
                q.r = max(0f, q.r + q.vr * dt)
            }
        }
        val calm = (dragging || (abs(left.v) < 2f && abs(right.v) < 2f && abs(left.x - left.target) < .1f && abs(right.x - right.target) < .1f)) &&
            (dragging || pull.vertical == 0f) && pull.direction == 0f &&
            abs(velocity) < 2f && abs(wobble.x) < .002f && abs(wobble.v) < .02f &&
            abs(press.x - press.target) < .002f && abs(press.v) < .02f &&
            satellites.all { it.r < .05f && abs(it.vx) < 1f && abs(it.vy) < 1f && abs(it.vr) < .05f }
        if (calm && !dragging) settle()
        return !calm
    }

}

private fun integrate(s: LiquidSegmentPhysics.Spring, stiffness: Float, damping: Float, dt: Float) {
    s.v += (-stiffness * (s.x - s.target) - damping * s.v) * dt
    s.x += s.v * dt
}

/** Both selectors share one semi-implicit integrator, in either dp or logical slots. */
internal fun stepLiquidEdges(left: LiquidSegmentPhysics.Spring, right: LiquidSegmentPhysics.Spring, dt: Float) {
    val movingRight = right.target > right.x || left.target > left.x
    integrate(if (movingRight) right else left, 520f, 30f, dt)
    integrate(if (movingRight) left else right, 230f, 21f, dt)
}
