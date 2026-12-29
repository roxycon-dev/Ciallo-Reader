package com.example.ui.reader

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned

internal data class HitBox(val rect: Rect, val target: CommentHitTarget, val priority: Int, val visual: Rect? = null)

/** UI-thread registry. Coordinates are resolved at tap time, even while lazy rows move. */
internal class ReaderCommentBadgeHits {
    private data class Entry(
        val generation: Any, val coords: () -> LayoutCoordinates?, val clip: Rect, val hits: List<HitBox>,
    )
    private val entries = linkedMapOf<Any, Entry>()
    private var active: Any? = null
    private var pageSettled: () -> Boolean = { true }
    val interactive: Boolean get() = active != null && pageSettled()

    fun watchSettledPage(settled: () -> Boolean) {
        pageSettled = settled
        if (!settled()) pressed = null
    }
    var pressed by mutableStateOf<CommentHitTarget?>(null)
        private set

    fun activate(hitKey: Any) {
        active = hitKey
    }

    fun deactivate(hitKey: Any) {
        if (active == hitKey) {
            active = null
            pressed = null
        }
    }

    fun register(owner: Any, hitKey: Any, coords: () -> LayoutCoordinates?, clip: Rect, hits: List<HitBox>) {
        entries[owner] = Entry(hitKey, coords, clip, hits)
    }

    fun unregister(owner: Any) {
        entries.remove(owner)
    }

    fun press(windowPoint: Offset?) {
        pressed = windowPoint?.let(::hitTest)
    }

    fun hitTest(windowPoint: Offset): CommentHitTarget? {
        if (!interactive) return null
        return entries.values.asSequence().filter { it.generation == active }.flatMap { entry ->
            val coords = entry.coords()?.takeIf { it.isAttached } ?: return@flatMap emptySequence()
            val local = coords.windowToLocal(windowPoint)
            if (!entry.clip.contains(local)) emptySequence()
            else entry.hits.asSequence().filter { it.rect.contains(local) }.map { it to local }
        }.minWithOrNull(compareByDescending<Pair<HitBox, Offset>> { it.first.priority }
            .thenBy { (hit, _) -> hit.rect.width * hit.rect.height }
            .thenBy { (hit, point) -> hit.visual?.takeUnless { it.contains(point) }
                ?.let { (it.center - point).getDistanceSquared() } ?: 0f })?.first?.target
    }
}

internal fun Modifier.observeCommentPress(hits: ReaderCommentBadgeHits): Modifier = composed {
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    onGloballyPositioned { coords[0] = it }.pointerInput(hits) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            hits.press(coords[0]?.takeIf { it.isAttached }?.localToWindow(down.position))
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                } while (change.pressed && !change.isConsumed &&
                    (change.position - down.position).getDistance() <= viewConfiguration.touchSlop)
            } finally {
                hits.press(null)
            }
        }
    }
}
