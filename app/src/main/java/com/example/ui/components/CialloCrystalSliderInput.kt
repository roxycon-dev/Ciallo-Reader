package com.example.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.channels.Channel
import kotlin.math.abs

/**
 * Mutable physics is private to this node. Only draw and the popup position provider observe
 * frameTick; input callbacks update without cancelling an in-flight gesture. The drag boundary
 * (not a frame) recomposes the owner so the controlled value wins again on release.
 */
@Stable
internal class CialloSliderState(
    val scale: CrystalScale, val reverse: Boolean, val enabled: Boolean,
    first: Float, last: Float,
) {
    private val requests = Channel<Unit>(Channel.CONFLATED)
    private val values = floatArrayOf(first, last)
    val startLens = CrystalLens(scale.fraction(first))
    val endLens = if (scale.ranged) CrystalLens(scale.fraction(last)) else null
    val startBend = LiquidBendAxis(startLens, reverse)
    val endBend = endLens?.let { LiquidBendAxis(it, reverse) }
    private val visualGap = if (scale.ranged) scale.fraction(scale.lowerEnd(scale.low)) else 0f
    private var tier = RenderQuality.HIGH
    private var reduced = false
    private var heldY = 0f
    private var published = false
    private var lastTick = -100L
    private var edge = 0
    var frameTick by mutableLongStateOf(0L)
        private set
    var dragging by mutableIntStateOf(-1)
        private set
    var preview by mutableFloatStateOf(first)
        private set
    var focused by mutableIntStateOf(-1)
    var onChange: (Float) -> Unit = {}
    var onRangeChange: ((Float, Float) -> Unit)? = null
    var onFinished: (() -> Unit)? = null
    var onCancelled: (() -> Unit)? = null
    var onDragging: ((Boolean) -> Unit)? = null
    var onTick: () -> Unit = {}

    fun lens(thumb: Int) = if (thumb == 0) startLens else checkNotNull(endLens)
    fun bend(thumb: Int) = if (thumb == 0) startBend else checkNotNull(endBend)

    fun bendAtThumb(thumb: Int, lengthDp: Float): Float {
        if (!tier.enhancedMotion) return 0f
        val x = bend(thumb).x(lengthDp)
        return startBend.offset(x, lengthDp) + (endBend?.offset(x, lengthDp) ?: 0f)
    }

    fun value(thumb: Int) = values[thumb]
    fun bounds(thumb: Int) = scale.allowed(thumb, values[1 - thumb])

    fun bind(first: Float, last: Float, reduceMotion: Boolean, quality: RenderQuality = RenderQuality.HIGH) {
        val nextTier = sliderTier(quality, reduceMotion)
        val snap = reduceMotion || nextTier.minimal
        val changed = reduced != snap || tier != nextTier
        if (changed) {
            if (!nextTier.enhancedMotion) {
                startBend.clear()
                endBend?.clear()
            } else if (!tier.enhancedMotion && dragging >= 0) {
                bend(dragging).follow(heldY, 0f)
            }
            if (!nextTier.decorativeEffects) {
                startLens.pull.clear()
                endLens?.pull?.clear()
            }
        }
        tier = nextTier
        reduced = snap
        if (dragging == -1 && (values[0] != first || values[1] != last)) {
            values[0] = first
            values[1] = last
            startLens.moveTo(scale.fraction(first), reduced)
            endLens?.moveTo(scale.fraction(last), reduced)
            wake()
        } else if (changed) wake()
    }

    private fun wake() {
        if (reduced) {
            startLens.finishMotion()
            endLens?.finishMotion()
        } else requests.trySend(Unit)
        frameTick++
    }

    private fun constrainRange() {
        val last = endLens ?: return
        if (last.position - startLens.position + .000001f >= visualGap) return
        if (dragging == 1) {
            last.constrainVisual(visualGap, 1f)
            startLens.constrainVisual(0f, (last.position - visualGap).coerceAtLeast(0f))
        } else {
            startLens.constrainVisual(0f, 1f - visualGap)
            last.constrainVisual((startLens.position + visualGap).coerceAtMost(1f), 1f)
        }
    }

    internal fun advance(dt: Float): Boolean {
        if (reduced) return false
        val first = startLens.advance(dt)
        val last = endLens?.advance(dt) == true
        constrainRange()
        val a = tier.enhancedMotion && startBend.advance(dt)
        val b = tier.enhancedMotion && endBend?.advance(dt) == true
        frameTick++
        return first || last || a || b
    }

    suspend fun runFrames() {
        while (true) {
            requests.receive()
            var previous = 0L
            do {
                val now = withFrameNanos { it }
                // One wake is enough, even for several moves delivered in one display frame.
                requests.tryReceive()
                if (reduced) break
                val dt = if (previous == 0L) 1f / 120f else (now - previous) / 1e9f
                previous = now
                val moving = advance(dt)
            } while (moving)
        }
    }

    fun begin(thumb: Int) {
        dragging = thumb
        preview = values[thumb]
        published = false
        edge = 0
        heldY = 0f
        lens(thumb).touch(true)
        if (tier.enhancedMotion) bend(thumb).follow(0f, 0f)
        wake()
        onDragging?.invoke(true)
    }

    private fun notify(thumb: Int, next: Float) {
        if (!scale.ranged) onChange(next)
        else if (thumb == 0) onRangeChange?.invoke(next, values[1])
        else onRangeChange?.invoke(values[0], next)
    }

    /** Tap, reset, keyboard and TalkBack all commit the same bounded, quantized value. */
    fun commit(thumb: Int, requested: Float): Boolean {
        if (!enabled || dragging != -1 || !requested.isFinite()) return false
        val next = scale.snap(requested).coerceIn(bounds(thumb))
        if (next == values[thumb]) return false
        notify(thumb, next)
        onFinished?.invoke()
        return true
    }

    fun drag(raw: Float, track: CrystalTrack, density: Float, speed: Float, time: Long, dyDp: Float = 0f) {
        val thumb = dragging
        val previous = values[thumb]
        val f = track.magnet(raw, scale.anchorFraction)
        val allowed = bounds(thumb)
        val detent = f == scale.anchorFraction
        val next = (if (detent) scale.anchor!! else scale.at(f)).coerceIn(allowed)
        val limit = when {
            raw <= 0f -> -1
            raw >= 1f -> 1
            else -> 0
        }
        val tick = (limit != 0 && limit != edge) ||
            (previous != next && (scale.steps > 0 || next == scale.anchor))
        edge = limit
        val lens = lens(thumb)
        heldY = dyDp
        if (tier.enhancedMotion) bend(thumb).follow(dyDp, speed)
        if (tier.decorativeEffects) {
            lens.touch(true, speed, abs(raw - raw.coerceIn(0f, 1f)) * track.length / density)
        } else lens.touch(true)
        // Keep the pin under the hand between stops. Only legal values reach consumers;
        // magnetic anchors retain their spring and both handles obey the same minGap.
        val visual = if (detent) scale.fraction(next)
            else f.coerceIn(scale.fraction(allowed.start), scale.fraction(allowed.endInclusive))
        lens.moveTo(visual, immediate = reduced || !detent)
        constrainRange()
        if (tick && time - lastTick >= 38L) {
            lastTick = time
            if (tier.enhancedMotion) bend(thumb).tick()
            else if (tier == RenderQuality.MID) lens.tick()
            onTick()
        }
        if (previous != next) {
            values[thumb] = next
            preview = next
            published = true
            notify(thumb, next)
        }
        wake()
    }

    /** Only opt-in previews discard a published value. Preferences must flush even after cancel. */
    fun release(cancelled: Boolean = false) {
        val thumb = dragging
        if (thumb < 0) return
        lens(thumb).touch(false)
        if (tier.enhancedMotion) bend(thumb).release()
        // A short drag can stay inside one stop without publishing any change.
        lens(thumb).moveTo(scale.fraction(values[thumb]), immediate = reduced)
        dragging = -1
        wake()
        onDragging?.invoke(false)
        if (!published) return
        published = false
        val finish = if (cancelled) onCancelled ?: onFinished else onFinished
        finish?.invoke()
    }
}

internal fun Modifier.crystalInput(state: CialloSliderState): Modifier {
    if (!state.enabled) return this
    return pointerInput(state) {
        var lastTap = -1L
        var lastTapAt = Offset.Zero
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.isConsumed || size.width <= 0 || size.height <= 0) return@awaitEachGesture
            val initialSize = size
            val track = CrystalTrack(size.width.toFloat(), density, state.reverse)
            val x = down.position.x
            val start = state.startLens.position
            val end = state.endLens?.position
            var thumb = if (end == null) 0 else track.nearest(x, start, end)
            val grab = track.onThumb(x, state.lens(thumb).position)
            val initial = state.scale.fraction(state.value(thumb))
            val slop = viewConfiguration.touchSlop
            var previous = down
            var horizontal = false
            var released = false
            val doubleTap = lastTap >= 0L &&
                down.uptimeMillis - lastTap in viewConfiguration.doubleTapMinTimeMillis..viewConfiguration.doubleTapTimeoutMillis &&
                (down.position - lastTapAt).getDistance() <= 2f * slop
            lastTap = -1L
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    // Never transfer ownership to another pointer, even if the first lifts.
                    val change = event.changes.singleOrNull() ?: break
                    if (change.id != down.id || change.isConsumed || size != initialSize) break
                    val dx = change.position.x - x
                    val dy = change.position.y - down.position.y
                    if (!horizontal) {
                        if (abs(dy) > slop && abs(dy) >= abs(dx)) break
                        if (abs(dx) > slop && abs(dx) > abs(dy)) {
                            horizontal = true
                            // Both lenses can occupy the very same pixel. Direction decides
                            // which one can expand the range on the first horizontal move.
                            if (end != null && start == end && grab) thumb = if (track.delta(dx) > 0f) 1 else 0
                            state.begin(thumb)
                        }
                    }
                    if (horizontal) {
                        change.consume()
                        val raw = if (grab) initial + track.delta(dx) else track.raw(change.position.x)
                        val dt = (change.uptimeMillis - previous.uptimeMillis).coerceAtLeast(1L)
                        val speed = (change.position.x - previous.position.x) * 1000f / (density * dt)
                        // Slop uses displacement from DOWN; only the locked rail follows
                        // the finger's absolute height relative to the track's centre.
                        val dyDp = (change.position.y - size.height * .5f) / density
                        state.drag(raw, track, density, speed, change.uptimeMillis, dyDp)
                    } else if (!change.pressed) {
                        change.consume()
                        if (!grab) {
                            state.commit(thumb, state.scale.at(track.raw(change.position.x)))
                        } else if (state.scale.anchor != null &&
                            change.uptimeMillis - down.uptimeMillis <= viewConfiguration.longPressTimeoutMillis
                        ) {
                            if (doubleTap) {
                                if (state.commit(thumb, state.scale.anchor)) state.onTick()
                            } else {
                                lastTap = change.uptimeMillis
                                lastTapAt = change.position
                            }
                        }
                    }
                    if (!change.pressed) {
                        released = true
                        break
                    }
                    previous = change
                }
            } finally {
                if (horizontal) state.release(cancelled = !released)
            }
        }
    }
}
