package com.example.ui.wenku

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import com.example.ui.components.dockReleaseSpeed
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.yield
import kotlin.math.abs

/**
 * A slot, not a navigation event. Only release commits the selection. During a drag the
 * switcher reads the adjacent pair in composition and the fractional part only in draw.
 */
@Stable
class WenkuPlaneDrag<T : Any> internal constructor(internal val items: List<T>) {
    internal class Track(slot: Float, val direction: Int, val velocity: Float? = null) {
        var slot by mutableFloatStateOf(slot)
    }

    internal var track by mutableStateOf<Track?>(null)
        private set

    internal fun move(position: Float, direction: Int) {
        if (items.size < 2 || !position.isFinite()) return
        val slot = position.coerceIn(0f, items.lastIndex.toFloat())
        val old = track
        if (old == null || old.velocity != null || old.direction != direction) {
            track = Track(slot, direction)
        } else old.slot = slot
    }

    internal fun release(velocity: Float) {
        val held = track ?: return
        if (held.velocity != null) return
        track = Track(held.slot, held.direction, velocity.takeIf { it.isFinite() }
            ?.coerceIn(-WenkuMotion.DOCK_VELOCITY_CLAMP, WenkuMotion.DOCK_VELOCITY_CLAMP) ?: 0f)
    }

    internal fun clear() { track = null }

    /** The actual selection wins if an external request superseded or rejected a release. */
    internal suspend fun settle(running: Track, target: T) {
        val velocity = running.velocity ?: return
        val end = items.indexOf(target).toFloat()
        if (end >= 0f && running.slot != end) {
            val spring = Animatable(running.slot, visibilityThreshold = .001f)
            // Let a release reverse naturally within the current interval. Never overshoot
            // a detent into an unrelated third pane, even for a fast flick.
            val low = minOf(kotlin.math.floor(running.slot), end)
            val high = maxOf(kotlin.math.ceil(running.slot), end)
            spring.updateBounds(low, high)
            spring.animateTo(end, WenkuMotion.spring(.001f), initialVelocity = velocity) {
                if (track === running) running.slot = value
            }
            if (spring.value != end && track === running) {
                spring.animateTo(end, WenkuMotion.spring(.001f)) {
                    if (track === running) running.slot = value
                }
            }
        }
        if (track === running) clear()
    }
}

@Composable
fun <T : Any> rememberWenkuPlaneDrag(items: List<T>): WenkuPlaneDrag<T> =
    remember(items) { WenkuPlaneDrag(items.toList()) }

/** Horizontal travel in logical pages. Vertical content and nested horizontal rows get first refusal. */
@Composable
fun <T : Any> Modifier.wenkuPlaneSwipe(
    drag: WenkuPlaneDrag<T>,
    current: T,
    enabled: Boolean = true,
    onCommit: (T) -> Unit,
): Modifier {
    val access = rememberWenkuAccessibility()
    val reduced = access.reduceMotion || access.highContrast
    val sign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 1 else -1
    val selected by rememberUpdatedState(current)
    val commit by rememberUpdatedState(onCommit)
    if (!enabled || drag.items.size < 2) return this
    return pointerInput(drag, sign, reduced) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val index = drag.items.indexOf(selected)
            if (index < 0) return@awaitEachGesture
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            val width = size.width.coerceAtLeast(1).toFloat()
            var horizontal = false
            var lastX = down.position.x
            var lastMove = down.uptimeMillis
            var lastSpeed = 0f
            try {
                while (true) {
                    // Let nested rails and vertical scrolling claim the gesture first. Once
                    // horizontal travel wins, consume UP before a card can treat it as a tap.
                    val pass = if (horizontal) PointerEventPass.Initial else PointerEventPass.Main
                    val change = awaitPointerEvent(pass).changes.singleOrNull() ?: break
                    if (change.id != down.id || change.isConsumed || selected != drag.items[index]) break
                    val delta = change.position - down.position
                    if (!horizontal) {
                        if (!change.pressed || (abs(delta.y) > viewConfiguration.touchSlop * 0.6f &&
                            abs(delta.y) >= abs(delta.x))) break
                        if (abs(delta.x) <= viewConfiguration.touchSlop * 1.25f ||
                            abs(delta.x) <= abs(delta.y) * 1.4f) continue
                        horizontal = true
                    }
                    change.consume()
                    // A stationary UP after a single MOVE makes quadratic fitting invent a
                    // reversal. Use actual travel only and decay the impulse while holding.
                    if (change.position.x != lastX && change.uptimeMillis > lastMove) {
                        lastSpeed = (change.position.x - lastX) * 1000f / (change.uptimeMillis - lastMove)
                        lastX = change.position.x
                        lastMove = change.uptimeMillis
                        tracker.addPosition(lastMove, change.position)
                    }
                    val distance = (delta.x * sign / width).coerceIn(-1f, 1f)
                    if (!reduced) drag.move(index + distance, sign)
                    if (!change.pressed) {
                        val velocity = dockReleaseSpeed(
                            tracker.calculateVelocity().x, lastSpeed, change.uptimeMillis - lastMove
                        ) * sign / width
                        val next = planeSwipeDestination(index, drag.items.lastIndex, distance, velocity)
                        if (!reduced) drag.release(velocity)
                        if (next != index) commit(drag.items[next])
                        break
                    }
                }
            } finally {
                // No-op for a released track. Multi-touch, disposal and pointer cancellation
                // all return to the real selection, never to a nearest preview.
                if (horizontal && !reduced) drag.release(0f)
            }
        }
    }
}

internal fun planeSwipeDestination(index: Int, last: Int, distance: Float, velocity: Float): Int {
    if (!distance.isFinite() || last < 1) return index
    val projection = if (velocity.isFinite()) (velocity * .14f).coerceIn(-.24f, .24f) else 0f
    val next = when {
        distance + projection >= .32f -> index + 1
        distance + projection <= -.32f -> index - 1
        else -> index
    }
    return next.coerceIn(0, last)
}

/** Held previews mount real content in CREATED. Postpone one-shot work until the
 * pane is selected. Unlike repeatOnLifecycle, a later resume cannot repeat it.
 * Give lifecycle collectors one frame to replace a stale key before starting I/O. */
internal suspend fun Lifecycle.awaitPaneSelection() {
    while (!currentState.isAtLeast(Lifecycle.State.STARTED)) {
        val state = currentStateFlow.first { it == Lifecycle.State.DESTROYED || it.isAtLeast(Lifecycle.State.STARTED) }
        if (state == Lifecycle.State.DESTROYED) throw kotlinx.coroutines.CancellationException("Pane disposed")
        androidx.compose.runtime.withFrameNanos { }
        yield()
    }
}
