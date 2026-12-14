package com.example.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.channels.Channel
import kotlin.math.abs

/** Internal values are physical slots, never integer option IDs (-1 can mean MINIMAL). */
@Stable
internal class SegmentControl(
    val ids: List<Int>, val rtl: Boolean, initial: Int, motion: SegmentMotion,
) {
    val model = SegmentDynamics(ids.size, physicalSlot(ids.indexOf(initial), ids.size, rtl), motion)
    val focus = List(ids.size) { FocusRequester() }
    var focused by mutableIntStateOf(-1)
    var frame by mutableLongStateOf(0L)
        private set
    private val requests = Channel<Unit>(Channel.CONFLATED)
    // The caller can decline a change (e.g. mode switches are locked while signing in).
    // Force one reconciliation even if selected itself never changes; never observe draw frames in composition.
    var submission by mutableIntStateOf(0)
        private set
    private var current = initial
    private var clipped = false
    var select: (Int) -> Unit = {}
    var tick: (() -> Unit)? = null

    fun bind(selected: Int, mode: SegmentMotion, observedSubmission: Int) {
        if (observedSubmission != submission) return
        val target = physicalSlot(ids.indexOf(selected), ids.size, rtl)
        val reconcile = !model.dragging && model.index != target
        current = selected
        val modeChanged = model.mode != mode
        if (modeChanged) model.configure(mode)
        if (reconcile) model.select(target)
        if (modeChanged || reconcile) wake()
    }

    private fun wake() {
        frame++
        if (model.mode != SegmentMotion.Snap) requests.trySend(Unit)
    }

    suspend fun frames() {
        while (true) {
            requests.receive()
            var previous = 0L
            do {
                val now = withFrameNanos { it }
                requests.tryReceive()
                val dt = if (previous == 0L) 1f / 120f else (now - previous) / 1e9f
                previous = now
                val moving = model.advance(dt)
                frame++
            } while (moving)
        }
    }

    fun choose(id: Int) {
        if (id != current) select(id)
    }

    fun pressed(value: Boolean) {
        model.press(value)
        if (model.mode == SegmentMotion.Elastic) wake()
    }

    fun move(at: Float, velocity: Float, slot: Float, origin: Float) {
        val crossed = model.drag(at, velocity, slot, origin)
        tick?.let { signal -> repeat(crossed) { signal() } }
        wake()
    }

    fun release(commit: Boolean, velocity: Float, slot: Float) {
        if (!model.dragging) { pressed(false); return }
        val dest = if (commit) model.index else physicalSlot(ids.indexOf(current), ids.size, rtl)
        model.release(dest, if (commit) velocity else 0f, slot)
        wake()
        if (commit) {
            val id = ids[physicalSlot(dest, ids.size, rtl)]
            if (id != current) {
                submission++
                choose(id)
            }
        }
    }

    fun layout(clippedHorizontally: Boolean) { clipped = clippedHorizontally }
    val canPan get() = !clipped && ids.size > 1
}

internal fun Modifier.segmentKeys(state: SegmentControl, index: Int): Modifier =
    focusRequester(state.focus[index])
        .onFocusChanged {
            if (it.isFocused) state.focused = physicalSlot(index, state.ids.size, state.rtl)
            else if (state.focused == physicalSlot(index, state.ids.size, state.rtl)) state.focused = -1
        }
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val next = when (event.key) {
                Key.DirectionRight -> index + if (state.rtl) -1 else 1
                Key.DirectionLeft -> index + if (state.rtl) 1 else -1
                Key.DirectionDown -> index + 1
                Key.DirectionUp -> index - 1
                Key.MoveHome -> 0
                Key.MoveEnd -> state.ids.lastIndex
                else -> return@onPreviewKeyEvent false
            }.coerceIn(state.ids.indices)
            state.focus[next].requestFocus()
            state.choose(state.ids[next])
            true
        }

internal fun Modifier.segmentInput(state: SegmentControl): Modifier =
    onGloballyPositioned {
        // The network toolbox deliberately places a wider rail in a horizontal scroller.
        // Compare in one space: scale/entrance transforms are not horizontal clipping.
        val root = it.findRootCoordinates()
        val full = root.localBoundingBoxOf(it, clipBounds = false)
        val shown = root.localBoundingBoxOf(it, clipBounds = true)
        state.layout(shown.width + 1f < full.width)
    }.pointerInput(state) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val initialSize = size
            val gap = segmentInset(size.width.toFloat(), density)
            val slot = (size.width - 2f * gap) / state.ids.size
            if (!state.canPan || slot <= 0f) return@awaitEachGesture
            val start = (down.position.x - gap) / slot - .5f
            val lens = state.model.center - .5f
            // A grab keeps its offset. A press in a different cell attaches to that cell.
            val origin = if (state.model.index >= 0 && abs(start - lens) < .5f) lens else start
            var captured = false
            var commit = false
            var previous = down
            var speed = 0f
            state.pressed(true)
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.singleOrNull()
                    if (change == null || change.id != down.id) {
                        // Also cancel child radio clicks, including the newly arriving pointer.
                        event.changes.forEach { it.consume() }
                        break
                    }
                    if (change.isConsumed || size != initialSize) break
                    val movement = change.position - down.position
                    if (!captured) {
                        if (!change.pressed) break // The underlying radio handles clicks.
                        val x = abs(movement.x)
                        val y = abs(movement.y)
                        if (y > viewConfiguration.touchSlop && y >= x) break
                        if (x <= viewConfiguration.touchSlop || x <= y) continue
                        captured = true
                    }
                    val dx = change.position.x - previous.position.x
                    val dt = (change.uptimeMillis - previous.uptimeMillis).coerceAtLeast(1L)
                    if (change.position != previous.position) {
                        speed = dx * 1000f / (density * dt)
                        state.move(origin + movement.x / slot, speed, slot / density, origin)
                    } else if (dt > 80L) speed = 0f
                    change.consume()
                    if (!change.pressed) { commit = true; break }
                    previous = change
                }
            } finally {
                state.release(commit, speed, slot / density)
            }
        }
    }
