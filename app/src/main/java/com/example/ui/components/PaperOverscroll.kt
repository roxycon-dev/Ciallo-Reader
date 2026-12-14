package com.example.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.example.ui.feedback.HapticKind
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.feedback.rememberAppHaptics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sign

private const val Compliance = .55f
private const val Omega = 19f

internal fun rubberBandDisplacement(raw: Float, extent: Float): Float {
    if (extent <= 0f || !extent.isFinite() || !raw.isFinite()) return 0f
    val tension = abs(raw) * Compliance
    return sign(raw) * extent * (tension / (extent + tension))
}

/** Exact critically damped solution, not an Euler step. With x0 = 0 it has one peak at 1/ω. */
internal fun paperSpringAt(x0: Float, velocity: Float, seconds: Float): Float =
    (x0 + (velocity + Omega * x0) * seconds) * exp(-Omega * seconds)

/**
 * One vertical overscroll owner. The child scrolls first. Only its unconsumed finger
 * distance can stretch the edge; fling animation deltas never create repeated impacts.
 * The offset is read in the layer block only, not by the lazy content or measure policy.
 */
internal class RubberBandOverscrollEffect(
    private val scope: CoroutineScope,
    private val tickPx: Float,
    private val allowStart: Boolean,
    private val allowEnd: Boolean,
    private val tick: () -> Unit,
) : NestedScrollConnection {
    var offset by mutableFloatStateOf(0f)
        private set

    private var extent = 0f
    private var raw = 0f
    private var pulsed = false
    private var motion: Job? = null
    private var pendingRelease: Job? = null

    fun resize(height: Float) {
        if (extent != height) {
            reset()
            extent = height
        }
    }

    fun reset() {
        motion?.cancel()
        motion = null
        pendingRelease?.cancel()
        pendingRelease = null
        raw = 0f
        offset = 0f
        pulsed = false
    }

    private fun allowed(y: Float): Boolean =
        extent > 0f && y.isFinite() && (if (y > 0f) allowStart else y < 0f && allowEnd)

    private fun update(distance: Float) {
        offset = distance
        if (!pulsed && abs(distance) >= tickPx) {
            pulsed = true
            tick()
        }
    }

    private fun interruptSpring() {
        if (motion?.isActive != true) return
        motion?.cancel()
        motion = null
        // Invert the rubber-band mapping so a new touch continues from the displayed
        // position, even if the previous fling is still halfway through its return.
        raw = offset / (Compliance * (1f - abs(offset) / extent).coerceAtLeast(.001f))
        pulsed = abs(offset) >= tickPx
    }

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        val dy = available.y
        if (source != NestedScrollSource.UserInput || !dy.isFinite() ||
            dy == 0f || abs(available.x) > abs(dy)) return Offset.Zero
        pendingRelease?.cancel()
        interruptSpring()
        if (raw * dy >= 0f) return Offset.Zero
        // Reverse in *finger space*. The remainder belongs to the child in this frame.
        val take = sign(dy) * minOf(abs(dy), abs(raw))
        raw += take
        update(rubberBandDisplacement(raw, extent))
        return Offset(0f, take)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        val dy = available.y
        if (source != NestedScrollSource.UserInput || !allowed(dy) ||
            abs(available.x) + abs(consumed.x) > abs(dy) + abs(consumed.y)) return Offset.Zero
        interruptSpring()
        raw += dy
        update(rubberBandDisplacement(raw, extent))
        return Offset(0f, dy)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        pendingRelease?.cancel()
        if (raw == 0f) {
            pulsed = false
            return Velocity.Zero
        }
        val outward = if (available.y * raw > 0f && available.y.isFinite()) available.y else 0f
        release(outward)
        return Velocity(0f, outward)
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        val dy = available.y
        if (!allowed(dy) || abs(available.x) + abs(consumed.x) > abs(dy) + abs(consumed.y) ||
            motion?.isActive == true) return Velocity.Zero
        release(dy)
        return Velocity(0f, dy)
    }

    // Wheel scrolling and a cancelled child may finish without the nested-fling callbacks.
    // Observe only the final pass; never claim a pointer or race the sheet/back recognizers.
    fun releaseIfOrphaned() {
        if (raw == 0f) {
            if (motion?.isActive != true) pulsed = false
            return
        }
        if (pendingRelease?.isActive == true) return
        pendingRelease = scope.launch {
            withFrameNanos { }
            if (raw != 0f) release(0f)
        }
    }

    private fun release(velocity: Float) {
        motion?.cancel()
        val initial = offset
        raw = 0f
        val maxPeak = minOf(extent * .10f, tickPx * (32f / 12f))
        val limit = maxPeak * Omega * 2.718282f
        // Project the finger velocity through the derivative of the displacement curve.
        val room = (1f - abs(initial) / extent).coerceIn(0f, 1f)
        val speed = (velocity * Compliance * room * room).coerceIn(-limit, limit)
        if (abs(initial) < .25f && abs(speed) < 12f) {
            offset = 0f
            pulsed = false
            return
        }
        motion = scope.launch {
            val started = withFrameNanos { it }
            do {
                val seconds = withFrameNanos { (it - started) * 1e-9f }
                val x = paperSpringAt(initial, speed, seconds)
                update(x)
            } while (seconds < 1f && (seconds < 1f / Omega || abs(x) > .25f))
            offset = 0f
            pulsed = false
        }
    }
}

/** Disable an edge that belongs to a parent gesture, e.g. a previous/next chapter. */
@Composable
internal fun Modifier.paperOverscroll(
    enabled: Boolean = true,
    allowStart: Boolean = true,
    allowEnd: Boolean = true,
): Modifier {
    if (!enabled || !(allowStart || allowEnd) || LocalReduceMotion.current) return this
    val scope = rememberCoroutineScope()
    val haptics by rememberUpdatedState(rememberAppHaptics())
    val tick = with(LocalDensity.current) { 12.dp.toPx() }
    val effect = remember(scope, tick, allowStart, allowEnd) {
        RubberBandOverscrollEffect(scope, tick, allowStart, allowEnd) {
            haptics.perform(HapticKind.SELECTION)
        }
    }
    DisposableEffect(effect) { onDispose { effect.reset() } }
    return onSizeChanged { effect.resize(it.height.toFloat()) }
        .nestedScroll(effect)
        .pointerInput(effect) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    if (event.type == PointerEventType.Scroll || event.changes.none { it.pressed }) {
                        effect.releaseIfOrphaned()
                    }
                }
            }
        }
        .clipToBounds()
        .graphicsLayer { translationY = effect.offset }
}
