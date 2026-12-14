package com.example.ui.reader

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.dp
import com.example.ui.components.rubberBandDisplacement
import com.example.ui.feedback.HapticKind
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.feedback.rememberAppHaptics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/** Finger space determines intent. Only the rendered translation is rubber-banded. */
@Stable
internal class ReaderBoundaryPull {
    var raw by mutableFloatStateOf(0f)
        private set
    val direction get() = -raw.sign.toInt()
    var offset by mutableFloatStateOf(0f)
        private set
    private var rebound: Job? = null

    fun drag(distance: Float, height: Float, reduced: Boolean) {
        rebound?.cancel()
        rebound = null
        raw = distance
        offset = if (reduced) 0f else rubberBandDisplacement(distance, height)
    }

    fun reset() {
        rebound?.cancel()
        rebound = null
        raw = 0f
        offset = 0f
    }

    fun release(scope: CoroutineScope, animateBack: Boolean) {
        val initial = offset
        reset()
        if (animateBack && initial != 0f) {
            offset = initial
            rebound = scope.launch {
                animate(initial, 0f, animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                )) { value, _ -> offset = value }
            }
        }
    }
}

/**
 * The list has first refusal everywhere except an unloaded chapter boundary.
 * Observe the Initial pass there: LazyColumn can consume a perfectly normal UP on
 * Main. Android CANCEL is translated into an already-consumed synthetic release.
 */
@Composable
internal fun Modifier.readerBoundaryPull(
    pull: ReaderBoundaryPull,
    scroll: ContinuousScrollState,
    chapter: Int,
    last: Int,
    zones: List<TouchZone>?,
    threshold: Float,
    enabled: () -> Boolean,
    switch: (Int) -> Unit,
): Modifier {
    val reduced = LocalReduceMotion.current
    val haptics by rememberUpdatedState(rememberAppHaptics())
    val canPull by rememberUpdatedState(enabled)
    val turn by rememberUpdatedState(switch)
    val scope = rememberCoroutineScope()
    DisposableEffect(pull, chapter, reduced) { onDispose { pull.reset() } }
    return graphicsLayer { translationY = if (reduced) 0f else pull.offset }
        .pointerInput(pull, scroll, chapter, last, zones, threshold, reduced) {
            val tick = 12.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (down.isConsumed || currentEvent.changes.size != 1 || !canPull() ||
                    !zones.zoneAt(down.position, size).allowsNativeSwipe()) return@awaitEachGesture
                var distance = 0f
                var pulsed = false
                var released = false
                var committed = false
                fun boundary(direction: Int): Boolean = scroll.owns(chapter) && when (direction) {
                    1 -> chapter < last && !scroll.canScrollForward
                    -1 -> chapter > 0 && !scroll.canScrollBackward
                    else -> false
                }
                try {
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed || !canPull()) break
                        if (!change.pressed) {
                            released = change.changedToUp()
                            if (released && abs(distance) >= threshold && boundary(pull.direction)) {
                                change.consume()
                                committed = true
                                turn(pull.direction)
                            }
                            break
                        }
                        val delta = change.position - down.position
                        if (abs(delta.x) > maxOf(viewConfiguration.touchSlop, abs(delta.y))) break
                        val dy = change.positionChange().y
                        if (dy == 0f || !dy.isFinite()) continue
                        if (distance == 0f) {
                            if (!boundary(-dy.sign.toInt())) continue
                        } else if (!boundary(-distance.sign.toInt())) break
                        if (distance * (distance + dy) < 0f) break
                        distance += dy
                        if (pull.direction == 0 && abs(distance) <= viewConfiguration.touchSlop) continue
                        change.consume()
                        pull.drag(distance, size.height.toFloat(), reduced)
                        // The outer paper effect only owns the physical book edges.
                        if (!pulsed && !reduced && abs(pull.offset) >= tick) {
                            pulsed = true
                            haptics.perform(HapticKind.SELECTION)
                        }
                    }
                } finally {
                    if (pull.direction != 0) pull.release(scope, released && !committed && !reduced)
                }
            }
        }
}
